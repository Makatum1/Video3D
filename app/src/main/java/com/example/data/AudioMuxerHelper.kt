package com.example.data

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Decodifica MP3/WAV/M4A a PCM 16-bit, aplica trim, offset, loop, fade in/out y volumen,
 * lo recodifica a AAC y lo muxea junto con el vídeo MP4.
 */
object AudioMuxerHelper {
    private const val TAG = "AudioMuxerHelper"
    private const val AAC_MIME = "audio/mp4a-latm"
    private const val TARGET_SAMPLE_RATE = 44_100
    private const val TARGET_CHANNELS = 2
    private const val AAC_BITRATE = 128_000
    private const val TIMEOUT_USEC = 10_000L
    private const val MAX_EOS_RETRIES = 200
    private const val ENCODING_PCM_FLOAT = 4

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
        if (audioTrack.offsetMs >= videoDurationMs) {
            Log.w(TAG, "El offset del audio (${audioTrack.offsetMs}ms) supera la duración del vídeo (${videoDurationMs}ms).")
            return false
        }
        val decoded = decodeTrimmedPcm(audioTrack, videoDurationMs) ?: run {
            Log.w(TAG, "No se pudo decodificar PCM del audio: ${audioTrack.filePath}")
            return false
        }
        if (decoded.frameCount < 2) {
            Log.w(TAG, "PCM decodificado insuficiente (${decoded.frameCount} frames)")
            return false
        }

        val totalTargetFrames = ((videoDurationMs * TARGET_SAMPLE_RATE) / 1000L).toInt().coerceAtLeast(1024)
        val mixedPcm = mixTimelinePcm(
            srcPcm = decoded.samples,
            srcFrames = decoded.frameCount,
            totalTargetFrames = totalTargetFrames,
            track = audioTrack,
            videoDurationMs = videoDurationMs,
        )

        // Codificar PCM mezclado a AAC en un archivo temporal M4A
        val tempAacFile = File(outputFile.parentFile, "tmp_audio_${System.currentTimeMillis()}.m4a")
        return try {
            val encoded = encodePcmToM4a(mixedPcm, tempAacFile)
            if (!encoded) {
                Log.w(TAG, "Fallo al codificar AAC en $tempAacFile")
                return false
            }
            combineVideoAndAudio(videoOnlyFile, tempAacFile, outputFile)
        } finally {
            runCatching { tempAacFile.delete() }
        }
    }

    private class PcmBuffer(
        val samples: ShortArray,
        val frameCount: Int,
    )

    private fun decodeTrimmedPcm(track: AudioTrack, videoDurationMs: Long): PcmBuffer? {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(track.filePath)
            val audioIdx = (0 until extractor.trackCount).firstOrNull { i ->
                extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            extractor.selectTrack(audioIdx)
            val format = extractor.getTrackFormat(audioIdx)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            var srcRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
            var srcChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            var isFloatPcm = format.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                format.getInteger(MediaFormat.KEY_PCM_ENCODING) == ENCODING_PCM_FLOAT

            val trimStartUs = track.trimStartMs.coerceAtLeast(0L) * 1000L
            val trimDurationMs = (track.trimEndMs - track.trimStartMs).coerceAtLeast(500L)
            val neededForVideoMs = (videoDurationMs - track.offsetMs.coerceAtLeast(0L)).coerceAtLeast(500L)
            val maxDecodeMs = minOf(trimDurationMs, neededForVideoMs)
            val trimEndUs = trimStartUs + maxDecodeMs * 1000L
            val maxDstFrames = ((maxDecodeMs * TARGET_SAMPLE_RATE) / 1000L).toInt().coerceAtLeast(1)

            // Único ShortArray estéreo 44.1 kHz acotado a la duración realmente necesaria del vídeo.
            val dstPcm = ShortArray(maxDstFrames * TARGET_CHANNELS)
            var step = srcRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
            var srcPos = 0.0
            var totalInputFrames = 0L
            var dstFramesWritten = 0
            var prevLeft = 0f
            var prevRight = 0f
            var hasPrev = false

            if (trimStartUs > 0L) {
                extractor.seekTo(trimStartUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            }

            decoder = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }

            val info = MediaCodec.BufferInfo()
            var inEos = false
            var outEos = false
            var eosRetries = 0
            var sawNonZeroFrame = false

            while (!outEos && dstFramesWritten < maxDstFrames) {
                if (!inEos) {
                    val inIdx = decoder.dequeueInputBuffer(TIMEOUT_USEC)
                    if (inIdx >= 0) {
                        val buf = decoder.getInputBuffer(inIdx)
                        if (buf != null) {
                            val size = extractor.readSampleData(buf, 0)
                            val pts = extractor.sampleTime
                            if (size < 0 || (sawNonZeroFrame && pts > trimEndUs + 150_000L)) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inEos = true
                            } else {
                                if (pts > 0L) sawNonZeroFrame = true
                                decoder.queueInputBuffer(inIdx, 0, size, pts.coerceAtLeast(0L), 0)
                                extractor.advance()
                            }
                        }
                    }
                }
                val outIdx = decoder.dequeueOutputBuffer(info, TIMEOUT_USEC)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val outFmt = decoder.outputFormat
                    if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        srcRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
                        step = srcRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
                    }
                    if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        srcChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                    }
                    isFloatPcm = outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING) == ENCODING_PCM_FLOAT
                } else if (outIdx >= 0) {
                    eosRetries = 0
                    val outBuf = decoder.getOutputBuffer(outIdx)
                    val bytesPerSample = if (isFloatPcm) 4 else 2
                    if (outBuf != null && info.size >= srcChannels * bytesPerSample && info.presentationTimeUs >= trimStartUs - 50_000L) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        outBuf.order(ByteOrder.LITTLE_ENDIAN)
                        val chunkFrames: Int
                        val readSample: (Int) -> Float
                        if (isFloatPcm) {
                            val floatBuf = outBuf.asFloatBuffer()
                            chunkFrames = floatBuf.remaining() / srcChannels
                            readSample = { idx -> (floatBuf.get(idx).coerceIn(-1f, 1f)) * 32767f }
                        } else {
                            val shortBuf = outBuf.asShortBuffer()
                            chunkFrames = shortBuf.remaining() / srcChannels
                            readSample = { idx -> shortBuf.get(idx).toFloat() }
                        }
                        if (chunkFrames > 0) {
                            val chunkStart = totalInputFrames
                            val chunkLastGlobal = chunkStart + chunkFrames - 1
                            while (srcPos <= chunkLastGlobal && dstFramesWritten < maxDstFrames) {
                                val outL: Float
                                val outR: Float
                                if (srcPos < chunkStart && hasPrev) {
                                    val frac = (srcPos - (chunkStart - 1)).toFloat().coerceIn(0f, 1f)
                                    val nextL = readSample(0)
                                    val nextR = if (srcChannels >= 2) readSample(1) else nextL
                                    outL = prevLeft + (nextL - prevLeft) * frac
                                    outR = prevRight + (nextR - prevRight) * frac
                                } else {
                                    val local = (srcPos - chunkStart).coerceAtLeast(0.0)
                                    val i0 = local.toInt().coerceIn(0, chunkFrames - 1)
                                    val i1 = (i0 + 1).coerceAtMost(chunkFrames - 1)
                                    val frac = (local - i0).toFloat().coerceIn(0f, 1f)
                                    val base0 = i0 * srcChannels
                                    val base1 = i1 * srcChannels
                                    val l0 = readSample(base0)
                                    val r0 = if (srcChannels >= 2) readSample(base0 + 1) else l0
                                    val l1 = readSample(base1)
                                    val r1 = if (srcChannels >= 2) readSample(base1 + 1) else l1
                                    outL = l0 + (l1 - l0) * frac
                                    outR = r0 + (r1 - r0) * frac
                                }
                                dstPcm[dstFramesWritten * 2] = outL.toInt()
                                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                                dstPcm[dstFramesWritten * 2 + 1] = outR.toInt()
                                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                                dstFramesWritten++
                                srcPos += step
                            }
                            val lastBase = (chunkFrames - 1) * srcChannels
                            prevLeft = readSample(lastBase)
                            prevRight = if (srcChannels >= 2) readSample(lastBase + 1) else prevLeft
                            hasPrev = true
                            totalInputFrames += chunkFrames
                        }
                    }
                    decoder.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outEos = true
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && inEos) {
                    eosRetries++
                    if (eosRetries > MAX_EOS_RETRIES) break
                }
            }

            if (dstFramesWritten < 2) return null
            return PcmBuffer(samples = dstPcm, frameCount = dstFramesWritten)
        } catch (err: Exception) {
            Log.e(TAG, "Error decodificando PCM: ${err.message}")
            return null
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun mixTimelinePcm(
        srcPcm: ShortArray,
        srcFrames: Int,
        totalTargetFrames: Int,
        track: AudioTrack,
        videoDurationMs: Long,
    ): ShortArray {
        val safeSrcFrames = srcFrames.coerceAtLeast(1)
        val offsetFrames = ((track.offsetMs.coerceAtLeast(0L) * TARGET_SAMPLE_RATE) / 1000L).toInt()
        val mixed = ShortArray(totalTargetFrames * TARGET_CHANNELS)

        for (i in 0 until totalTargetFrames) {
            if (i < offsetFrames) continue
            val clipFrame = i - offsetFrames
            val srcIdx = when {
                clipFrame < safeSrcFrames -> clipFrame
                track.loopToFit -> clipFrame % safeSrcFrames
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
        var muxerStopped = false
        return try {
            encoder = MediaCodec.createEncoderByType(AAC_MIME).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val info = MediaCodec.BufferInfo()

            var shortOffset = 0
            val bytesPerFrame = TARGET_CHANNELS * 2
            var inputDone = false
            var outputDone = false
            var eosRetries = 0

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = encoder.dequeueInputBuffer(TIMEOUT_USEC)
                    if (inIdx >= 0) {
                        val buf = encoder.getInputBuffer(inIdx)
                        if (buf != null) {
                            buf.clear()
                            if (shortOffset >= pcmStereo.size) {
                                encoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                val maxBytes = (buf.remaining() / bytesPerFrame) * bytesPerFrame
                                val shortsToCopy = minOf(maxBytes / 2, pcmStereo.size - shortOffset)
                                val alignedShorts = (shortsToCopy / TARGET_CHANNELS) * TARGET_CHANNELS
                                if (alignedShorts <= 0) {
                                    encoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputDone = true
                                } else {
                                    buf.order(ByteOrder.LITTLE_ENDIAN)
                                    buf.asShortBuffer().put(pcmStereo, shortOffset, alignedShorts)
                                    val bytesCopied = alignedShorts * 2
                                    val ptsUs = ((shortOffset.toLong() / TARGET_CHANNELS) * 1_000_000L) / TARGET_SAMPLE_RATE
                                    encoder.queueInputBuffer(inIdx, 0, bytesCopied, ptsUs, 0)
                                    shortOffset += alignedShorts
                                }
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
                        eosRetries = 0
                        val outBuf = encoder.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0 && started && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            muxer.writeSampleData(trackIdx, outBuf, info)
                        }
                        encoder.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                    }
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && inputDone -> {
                        eosRetries++
                        if (eosRetries > MAX_EOS_RETRIES) break
                    }
                }
            }
            if (started) {
                muxer.stop()
                muxerStopped = true
            }
            started && muxerStopped && outFile.length() > 0L
        } catch (err: Exception) {
            Log.e(TAG, "Error codificando AAC: ${err.message}")
            false
        } finally {
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching {
                if (started && !muxerStopped) muxer?.stop()
                muxer?.release()
            }
        }
    }

    private fun combineVideoAndAudio(videoFile: File, audioFile: File, outFile: File): Boolean {
        val vExt = MediaExtractor()
        val aExt = MediaExtractor()
        var muxer: MediaMuxer? = null
        var started = false
        var stopped = false
        return try {
            vExt.setDataSource(videoFile.absolutePath)
            val vTrack = (0 until vExt.trackCount).firstOrNull {
                vExt.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: return false
            val vFormat = vExt.getTrackFormat(vTrack)
            vExt.selectTrack(vTrack)

            aExt.setDataSource(audioFile.absolutePath)
            val aTrack = (0 until aExt.trackCount).firstOrNull {
                aExt.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return false
            val aFormat = aExt.getTrackFormat(aTrack)
            aExt.selectTrack(aTrack)

            val vMaxInput = if (vFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                vFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
            } else 0
            val aMaxInput = if (aFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                aFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
            } else 0
            val bufferSize = maxOf(4 * 1024 * 1024, vMaxInput, aMaxInput)
            val buf = ByteBuffer.allocate(bufferSize)
            val info = MediaCodec.BufferInfo()

            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outV = muxer.addTrack(vFormat)
            val outA = muxer.addTrack(aFormat)
            muxer.start()
            started = true

            var vDone = vExt.sampleTime < 0L
            var aDone = aExt.sampleTime < 0L

            // Escribir muestras intercaladas por timestamp (PTS).
            while (!vDone || !aDone) {
                val writeVideo = !vDone && (aDone || vExt.sampleTime <= aExt.sampleTime)
                buf.clear()
                if (writeVideo) {
                    val sz = vExt.readSampleData(buf, 0)
                    if (sz < 0) {
                        vDone = true
                    } else {
                        info.offset = 0
                        info.size = sz
                        info.presentationTimeUs = vExt.sampleTime.coerceAtLeast(0L)
                        info.flags = if ((vExt.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                            MediaCodec.BUFFER_FLAG_KEY_FRAME
                        } else 0
                        muxer.writeSampleData(outV, buf, info)
                        vDone = !vExt.advance()
                    }
                } else {
                    val sz = aExt.readSampleData(buf, 0)
                    if (sz < 0) {
                        aDone = true
                    } else {
                        info.offset = 0
                        info.size = sz
                        info.presentationTimeUs = aExt.sampleTime.coerceAtLeast(0L)
                        info.flags = if ((aExt.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                            MediaCodec.BUFFER_FLAG_KEY_FRAME
                        } else 0
                        muxer.writeSampleData(outA, buf, info)
                        aDone = !aExt.advance()
                    }
                }
            }

            muxer.stop()
            stopped = true
            outFile.length() > 0L
        } catch (err: Exception) {
            Log.e(TAG, "Error combinando vídeo y audio: ${err.message}")
            false
        } finally {
            runCatching { vExt.release() }
            runCatching { aExt.release() }
            if (started && !stopped) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
        }
    }
}
