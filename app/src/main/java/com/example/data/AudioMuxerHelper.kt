package com.example.data

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Decodifica MP3/WAV/M4A a PCM 16-bit, aplica trim, offset, loop, fade in/out y volumen,
 * lo recodifica a AAC y lo muxea junto con el vídeo MP4.
 */
object AudioMuxerHelper {
    private const val AAC_MIME = "audio/mp4a-latm"
    private const val TARGET_SAMPLE_RATE = 44_100
    private const val TARGET_CHANNELS = 2
    private const val AAC_BITRATE = 128_000
    private const val TIMEOUT_USEC = 10_000L

    /**
     * Crea un archivo MP4 temporal con la pista de vídeo ya generada + la pista AAC procesada.
     * Devuelve true si se integró el audio correctamente.
     */
    fun muxAudioIntoMp4(
        videoOnlyFile: File,
        audioTrack: AudioTrack,
        videoDurationMs: Long,
        outputFile: File,
    ): Boolean {
        val pcmSamples = decodeTrimmedPcm(audioTrack) ?: return false
        if (pcmSamples.isEmpty()) return false

        val totalTargetFrames = ((videoDurationMs * TARGET_SAMPLE_RATE) / 1000L).toInt().coerceAtLeast(1024)
        val mixedPcm = mixTimelinePcm(
            srcPcm = pcmSamples,
            totalTargetFrames = totalTargetFrames,
            track = audioTrack,
            videoDurationMs = videoDurationMs,
        )

        // Codificar PCM mezclado a AAC en un archivo temporal M4A
        val tempAacFile = File(outputFile.parentFile, "tmp_audio_${System.currentTimeMillis()}.m4a")
        return try {
            val encoded = encodePcmToM4a(mixedPcm, tempAacFile)
            if (!encoded) return false
            combineVideoAndAudio(videoOnlyFile, tempAacFile, outputFile)
        } finally {
            runCatching { tempAacFile.delete() }
        }
    }

    private fun decodeTrimmedPcm(track: AudioTrack): ShortArray? {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        val outBytes = ByteArrayOutputStream()
        try {
            extractor.setDataSource(track.filePath)
            val audioIdx = (0 until extractor.trackCount).firstOrNull { i ->
                extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            extractor.selectTrack(audioIdx)
            val format = extractor.getTrackFormat(audioIdx)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            val srcRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
            val srcChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)

            val trimStartUs = track.trimStartMs.coerceAtLeast(0L) * 1000L
            val trimEndUs = track.trimEndMs.coerceAtLeast(track.trimStartMs + 500L) * 1000L
            extractor.seekTo(trimStartUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

            decoder = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }

            val info = MediaCodec.BufferInfo()
            var inEos = false
            var outEos = false

            while (!outEos) {
                if (!inEos) {
                    val inIdx = decoder.dequeueInputBuffer(TIMEOUT_USEC)
                    if (inIdx >= 0) {
                        val buf = decoder.getInputBuffer(inIdx)
                        if (buf != null) {
                            val size = extractor.readSampleData(buf, 0)
                            val pts = extractor.sampleTime
                            if (size < 0 || pts > trimEndUs) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inEos = true
                            } else {
                                decoder.queueInputBuffer(inIdx, 0, size, pts, 0)
                                extractor.advance()
                            }
                        }
                    }
                }
                val outIdx = decoder.dequeueOutputBuffer(info, TIMEOUT_USEC)
                if (outIdx >= 0) {
                    val outBuf = decoder.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0 && info.presentationTimeUs >= trimStartUs - 50_000L) {
                        val chunk = ByteArray(info.size)
                        outBuf.position(info.offset)
                        outBuf.get(chunk, 0, info.size)
                        outBytes.write(chunk)
                    }
                    decoder.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outEos = true
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && inEos) {
                    break
                }
            }

            val rawBytes = outBytes.toByteArray()
            if (rawBytes.size < 4) return null
            val rawShort = ShortArray(rawBytes.size / 2)
            ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(rawShort)

            // Convertir a estéreo 44.1 kHz mediante remuestreo lineal sencillo
            val srcFrames = rawShort.size / srcChannels
            if (srcFrames < 2) return null
            val dstFrames = ((srcFrames.toLong() * TARGET_SAMPLE_RATE) / srcRate).toInt().coerceAtLeast(1)
            val result = ShortArray(dstFrames * TARGET_CHANNELS)
            for (i in 0 until dstFrames) {
                val srcPos = (i.toDouble() * srcRate) / TARGET_SAMPLE_RATE
                val sIdx = srcPos.toInt().coerceIn(0, srcFrames - 1)
                val base = sIdx * srcChannels
                val left = rawShort[base]
                val right = if (srcChannels >= 2) rawShort[base + 1] else left
                result[i * 2] = left
                result[i * 2 + 1] = right
            }
            return result
        } catch (_: Exception) {
            return null
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun mixTimelinePcm(
        srcPcm: ShortArray,
        totalTargetFrames: Int,
        track: AudioTrack,
        videoDurationMs: Long,
    ): ShortArray {
        val srcFrames = (srcPcm.size / TARGET_CHANNELS).coerceAtLeast(1)
        val offsetFrames = ((track.offsetMs.coerceAtLeast(0L) * TARGET_SAMPLE_RATE) / 1000L).toInt()
        val mixed = ShortArray(totalTargetFrames * TARGET_CHANNELS)

        for (i in 0 until totalTargetFrames) {
            if (i < offsetFrames) continue
            val clipFrame = i - offsetFrames
            val srcIdx = when {
                clipFrame < srcFrames -> clipFrame
                track.loopToFit -> clipFrame % srcFrames
                else -> continue
            }
            val timeMs = (i.toLong() * 1000L) / TARGET_SAMPLE_RATE
            val gain = AudioTrackManager.computeGainAt(track, timeMs, videoDurationMs)
            val l = (srcPcm[srcIdx * 2] * gain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            val r = (srcPcm[srcIdx * 2 + 1] * gain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            mixed[i * 2] = l.toShort()
            mixed[i * 2 + 1] = r.toShort()
        }
        return mixed
    }

    private fun encodePcmToM4a(pcmStereo: ShortArray, outFile: File): Boolean {
        val format = MediaFormat.createAudioFormat(AAC_MIME, TARGET_SAMPLE_RATE, TARGET_CHANNELS).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, AAC_BITRATE)
        }
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var started = false
        var trackIdx = -1
        return try {
            encoder = MediaCodec.createEncoderByType(AAC_MIME).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val info = MediaCodec.BufferInfo()
            val pcmBytes = ByteArray(pcmStereo.size * 2)
            ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcmStereo)

            var offset = 0
            val bytesPerFrame = TARGET_CHANNELS * 2
            var inputDone = false
            var outputDone = false

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = encoder.dequeueInputBuffer(TIMEOUT_USEC)
                    if (inIdx >= 0) {
                        val buf = encoder.getInputBuffer(inIdx)
                        if (buf != null) {
                            buf.clear()
                            if (offset >= pcmBytes.size) {
                                encoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                val toCopy = minOf(buf.remaining(), pcmBytes.size - offset)
                                buf.put(pcmBytes, offset, toCopy)
                                val ptsUs = ((offset.toLong() / bytesPerFrame) * 1_000_000L) / TARGET_SAMPLE_RATE
                                encoder.queueInputBuffer(inIdx, 0, toCopy, ptsUs, 0)
                                offset += toCopy
                            }
                        }
                    }
                }
                val outIdx = encoder.dequeueOutputBuffer(info, TIMEOUT_USEC)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!started) {
                            trackIdx = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            started = true
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = encoder.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0 && started && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            muxer.writeSampleData(trackIdx, outBuf, info)
                        }
                        encoder.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                    }
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && inputDone -> break
                }
            }
            started && outFile.length() > 0L
        } catch (_: Exception) {
            false
        } finally {
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching {
                if (started) muxer?.stop()
                muxer?.release()
            }
        }
    }

    private fun combineVideoAndAudio(videoFile: File, audioFile: File, outFile: File): Boolean {
        val vExt = MediaExtractor()
        val aExt = MediaExtractor()
        var muxer: MediaMuxer? = null
        var started = false
        return try {
            vExt.setDataSource(videoFile.absolutePath)
            val vTrack = (0 until vExt.trackCount).firstOrNull {
                vExt.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: return false
            vExt.selectTrack(vTrack)

            aExt.setDataSource(audioFile.absolutePath)
            val aTrack = (0 until aExt.trackCount).firstOrNull {
                aExt.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return false
            aExt.selectTrack(aTrack)

            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outV = muxer.addTrack(vExt.getTrackFormat(vTrack))
            val outA = muxer.addTrack(aExt.getTrackFormat(aTrack))
            muxer.start()
            started = true

            val buf = ByteBuffer.allocate(512 * 1024)
            val info = MediaCodec.BufferInfo()

            while (true) {
                val sz = vExt.readSampleData(buf, 0)
                if (sz < 0) break
                info.offset = 0
                info.size = sz
                info.presentationTimeUs = vExt.sampleTime
                info.flags = if ((vExt.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                muxer.writeSampleData(outV, buf, info)
                vExt.advance()
            }
            while (true) {
                val sz = aExt.readSampleData(buf, 0)
                if (sz < 0) break
                info.offset = 0
                info.size = sz
                info.presentationTimeUs = aExt.sampleTime
                info.flags = if ((aExt.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                muxer.writeSampleData(outA, buf, info)
                aExt.advance()
            }
            outFile.length() > 0L
        } catch (_: Exception) {
            false
        } finally {
            runCatching { vExt.release() }
            runCatching { aExt.release() }
            runCatching {
                if (started) muxer?.stop()
                muxer?.release()
            }
        }
    }
}
