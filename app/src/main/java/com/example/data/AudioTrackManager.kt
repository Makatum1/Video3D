package com.example.data

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Importa canciones MP3/WAV/M4A, extrae metadatos reales, forma de onda (peaks) y
 * detección básica de beats mediante energía RMS usando MediaExtractor + MediaCodec.
 */
object AudioTrackManager {
    private const val WAVEFORM_BUCKETS = 96

    fun importAudio(
        context: Context,
        uri: Uri,
        activityId: String,
    ): AudioTrack {
        val dir = File(context.filesDir, "audio/$activityId").apply { mkdirs() }
        val displayName = queryDisplayName(context, uri) ?: "cancion.mp3"
        val ext = displayName.substringAfterLast('.', "mp3").lowercase().take(4)
        val mime = context.contentResolver.getType(uri) ?: when (ext) {
            "wav" -> "audio/wav"
            "m4a", "mp4" -> "audio/mp4"
            else -> "audio/mpeg"
        }

        val trackId = UUID.randomUUID().toString()
        val destFile = File(dir, "$trackId.$ext")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output -> input.copyTo(output) }
            } ?: error("No se pudo leer el archivo de audio.")
        } catch (err: Exception) {
            runCatching { destFile.delete() }
            throw err
        }

        if (!destFile.exists() || destFile.length() == 0L) {
            runCatching { destFile.delete() }
            error("El archivo de audio está vacío.")
        }

        val retriever = MediaMetadataRetriever()
        val durationMs = try {
            retriever.setDataSource(destFile.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
        if (durationMs <= 500L) {
            runCatching { destFile.delete() }
            error("No se pudo leer la duración del audio. Usa MP3, WAV o M4A válido.")
        }

        val analysis = analyzeWaveformAndBeats(destFile.absolutePath, durationMs)
        return AudioTrack(
            id = trackId,
            activityId = activityId,
            filePath = destFile.absolutePath,
            displayName = displayName.substringBeforeLast('.').ifBlank { "Canción" },
            mimeType = mime,
            durationMillis = durationMs,
            waveformPeaks = analysis.peaks,
            beatTimestampsMs = analysis.beatsMs,
            trimStartMs = 0L,
            trimEndMs = durationMs,
            hasRealAnalysis = analysis.hasRealAnalysis,
        )
    }

    /**
     * Calcula la ganancia instantánea (0f..1f) teniendo en cuenta offsetMs, fade in, fade out y volumen.
     */
    fun computeGainAt(track: AudioTrack, videoTimeMs: Long, videoTotalMs: Long): Float {
        val base = track.volume.coerceIn(0f, 1f)
        val musicTimeMs = videoTimeMs - track.offsetMs
        if (musicTimeMs < 0L) return 0f
        val fadeInFactor = if (track.fadeInMs > 0L && musicTimeMs < track.fadeInMs) {
            (musicTimeMs.toFloat() / track.fadeInMs.toFloat()).coerceIn(0f, 1f)
        } else 1f
        val remaining = (videoTotalMs - videoTimeMs).coerceAtLeast(0L)
        val fadeOutFactor = if (track.fadeOutMs > 0L && remaining < track.fadeOutMs) {
            (remaining.toFloat() / track.fadeOutMs.toFloat()).coerceIn(0f, 1f)
        } else 1f
        return base * fadeInFactor * fadeOutFactor
    }

    /**
     * Ajusta la posición de aparición de fotos al beat más cercano (tolerancia ±0.03 de progreso)
     * cuando la sincronización básica por beats está activada.
     */
    fun snapProgressToBeat(
        rawProgress: Float,
        track: AudioTrack?,
        videoTotalMs: Long,
    ): Float {
        if (track == null || !track.syncPhotosToBeats || track.beatTimestampsMs.isEmpty() || videoTotalMs <= 0L) {
            return rawProgress
        }
        val targetVideoMs = (rawProgress * videoTotalMs).toLong()
        val trimLen = track.effectiveDurationMs
        var bestVideoMs = targetVideoMs
        var bestDiff = 650L // Máximo ±650 ms para respetar la posición real de la foto

        for (beatSrcMs in track.beatTimestampsMs) {
            if (beatSrcMs < track.trimStartMs || beatSrcMs > track.trimEndMs) continue
            val beatInClip = beatSrcMs - track.trimStartMs
            // Mapear beats repetidos si loopToFit está activo
            var cycleStart = track.offsetMs
            var guard = 0
            while (cycleStart < videoTotalMs && guard < 20) {
                val candidate = cycleStart + beatInClip
                val diff = abs(candidate - targetVideoMs)
                if (diff < bestDiff) {
                    bestDiff = diff
                    bestVideoMs = candidate
                }
                if (!track.loopToFit) break
                cycleStart += trimLen
                guard++
            }
        }
        return (bestVideoMs.toFloat() / videoTotalMs.toFloat()).coerceIn(0f, 1f)
    }

    data class AudioAnalysis(
        val peaks: List<Float>,
        val beatsMs: List<Long>,
        val hasRealAnalysis: Boolean = true,
    )

    private fun analyzeWaveformAndBeats(filePath: String, durationMs: Long): AudioAnalysis {
        val buckets = DoubleArray(WAVEFORM_BUCKETS)
        val bucketCounts = IntArray(WAVEFORM_BUCKETS)
        val energyFrames = mutableListOf<Pair<Long, Double>>()
        val safeDuration = durationMs.coerceAtLeast(1L)

        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(filePath)
            val audioTrackIdx = (0 until extractor.trackCount).firstOrNull { idx ->
                extractor.getTrackFormat(idx).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return fallbackAnalysis()

            extractor.selectTrack(audioTrackIdx)
            val format = extractor.getTrackFormat(audioTrackIdx)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return fallbackAnalysis()
            val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)

            decoder = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }

            val info = MediaCodec.BufferInfo()
            var sawInputEos = false
            var sawOutputEos = false
            var eosRetries = 0
            var isFloatPcm = format.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                format.getInteger(MediaFormat.KEY_PCM_ENCODING) == 4 // AudioFormat.ENCODING_PCM_FLOAT

            while (!sawOutputEos) {
                if (!sawInputEos) {
                    val inIdx = decoder.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val buf = decoder.getInputBuffer(inIdx)
                        if (buf != null) {
                            val size = extractor.readSampleData(buf, 0)
                            val ptsUs = extractor.sampleTime
                            if (size < 0) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEos = true
                            } else {
                                decoder.queueInputBuffer(inIdx, 0, size, ptsUs, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = decoder.dequeueOutputBuffer(info, 10_000L)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val outFmt = decoder.outputFormat
                    isFloatPcm = outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING) == 4
                } else if (outIdx >= 0) {
                    eosRetries = 0
                    val outBuf = decoder.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        outBuf.order(ByteOrder.LITTLE_ENDIAN)
                        var sumSq = 0.0
                        var sampled = 0
                        if (isFloatPcm) {
                            val floatBuf = outBuf.asFloatBuffer()
                            val count = info.size / 4
                            val stride = (count / 256).coerceAtLeast(1)
                            var i = 0
                            while (i < count) {
                                val v = floatBuf.get(i).toDouble().coerceIn(-1.0, 1.0)
                                sumSq += v * v
                                sampled++
                                i += stride
                            }
                        } else {
                            val shortBuf = outBuf.asShortBuffer()
                            val count = info.size / 2
                            val stride = (count / 256).coerceAtLeast(1)
                            var i = 0
                            while (i < count) {
                                val v = shortBuf.get(i).toDouble() / 32768.0
                                sumSq += v * v
                                sampled++
                                i += stride
                            }
                        }
                        if (sampled > 0) {
                            val rms = sqrt(sumSq / sampled)
                            val timeMs = info.presentationTimeUs / 1000L
                            val bIdx = ((timeMs.toDouble() / safeDuration.toDouble()) * WAVEFORM_BUCKETS)
                                .toInt().coerceIn(0, WAVEFORM_BUCKETS - 1)
                            buckets[bIdx] += rms
                            bucketCounts[bIdx]++
                            energyFrames.add(timeMs to rms)
                        }
                    }
                    decoder.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) sawOutputEos = true
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && sawInputEos) {
                    eosRetries++
                    if (eosRetries > 50) break
                }
            }

            // Normalizar waveform
            val rawPeaks = List(WAVEFORM_BUCKETS) { idx ->
                if (bucketCounts[idx] > 0) (buckets[idx] / bucketCounts[idx]).toFloat() else 0f
            }
            val maxPeak = rawPeaks.maxOrNull()?.coerceAtLeast(0.01f) ?: 1f
            val peaks = rawPeaks.map { (it / maxPeak).coerceIn(0.06f, 1f) }

            // Detección básica de beats por picos de energía sobre media móvil local
            val beats = detectBeats(energyFrames, sampleRate)
            return AudioAnalysis(peaks = peaks, beatsMs = beats, hasRealAnalysis = true)
        } catch (_: Exception) {
            return fallbackAnalysis()
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun detectBeats(frames: List<Pair<Long, Double>>, @Suppress("UNUSED_PARAMETER") sampleRate: Int): List<Long> {
        if (frames.size < 12) return emptyList()
        val beats = mutableListOf<Long>()
        var lastBeatMs = -1000L
        val window = 10
        for (i in window until frames.size - 2) {
            val (tMs, energy) = frames[i]
            if (tMs - lastBeatMs < 380L) continue
            var avg = 0.0
            for (j in (i - window) until i) avg += frames[j].second
            avg /= window
            val isLocalMax = energy >= frames[i - 1].second && energy >= frames[i + 1].second
            if (isLocalMax && energy > avg * 1.42 && energy > 0.08) {
                beats.add(tMs)
                lastBeatMs = tMs
            }
        }
        return beats
    }

    private fun fallbackAnalysis(): AudioAnalysis {
        // Sin códec disponible para PCM real, no inventamos forma de onda ni beats.
        return AudioAnalysis(peaks = emptyList(), beatsMs = emptyList(), hasRealAnalysis = false)
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }
}
