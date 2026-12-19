package com.example.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Exportador real de vídeo MP4 (H.264 / AVC + AAC opcional) usando MediaCodec + Surface + MediaMuxer.
 * Incluye recorrido 3D, cámara con zoom opcional hacia fotos, billboards anti-solapamiento
 * con pin y línea visual al trackpoint exacto, animación de aparición y mezcla de canción.
 */
object VideoExporter {
    private const val MIME_TYPE = "video/avc"
    private const val FPS = 24
    private const val I_FRAME_INTERVAL_SEC = 1
    private const val TIMEOUT_USEC = 10_000L
    private const val PHOTO_WINDOW = 0.055f

    data class ExportResult(
        val file: File,
        val includedAudio: Boolean,
    )

    suspend fun exportFlyoverMp4(
        context: Context,
        route: ImportedRoute,
        timeline: FlyoverTimeline,
        photos: List<RoutePhoto>,
        audioTrack: AudioTrack?,
        focusCameraOnPhotos: Boolean,
        options: ExportOptions,
        colorTheme: RouteColorTheme,
        qualityPreset: QualityPreset,
        backgroundSnapshot: Bitmap?,
        onProgress: (Float, String) -> Unit,
    ): ExportResult = withContext(Dispatchers.Default) {
        val (width, height) = options.outputDimensions()
        val resolvedSeconds = options.resolvedDurationSeconds(route)
        val totalFrames = (resolvedSeconds * FPS).coerceAtLeast(24)
        val durationMs = resolvedSeconds * 1000L

        val exportsDir = File(context.filesDir, "exports").apply { mkdirs() }
        val safeName = route.name
            .replace(Regex("[^a-zA-Z0-9_-]"), "_")
            .take(28)
            .ifBlank { "ruta" }
        val stamp = System.currentTimeMillis()
        val finalOutFile = File(exportsDir, "video3d_${safeName}_$stamp.mp4")
        val shouldMuxAudio = options.includeAudio && audioTrack != null && File(audioTrack.filePath).exists()
        val videoTargetFile = if (shouldMuxAudio) {
            File(exportsDir, "tmp_video_${safeName}_$stamp.mp4")
        } else {
            finalOutFile
        }

        // Solo se renderizan fotos realmente ubicadas (nunca pendientes sin confirmación).
        val placedPhotos = if (options.includePhotos) {
            photos.filter { it.isPlaced }.sortedBy { it.routeProgress ?: 0f }
        } else {
            emptyList()
        }

        // Precargar miniaturas de fotos ajustadas a la resolución para evitar OOM (especialmente en 4K).
        val maxEdge = if (options.resolution == ExportResolution.UHD_4K) {
            (min(width, height) * 0.28f).toInt().coerceIn(240, 560)
        } else {
            (min(width, height) * 0.40f).toInt().coerceAtLeast(200)
        }
        val photoBitmaps = if (placedPhotos.isNotEmpty()) {
            loadScaledPhotoBitmaps(placedPhotos, maxEdge = maxEdge)
        } else {
            emptyMap()
        }

        // Precalcular posiciones de disparo (ajustadas a beats si está activado).
        val scheduledPhotos = placedPhotos.mapNotNull { photo ->
            val raw = photo.routeProgress ?: return@mapNotNull null
            val trigger = AudioTrackManager.snapProgressToBeat(raw, audioTrack, durationMs)
            ScheduledPhoto(photo = photo, anchorProgress = raw, triggerProgress = trigger)
        }

        val geoPoints = normalizeRoute(route)

        val format = MediaFormat.createVideoFormat(MIME_TYPE, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, options.resolution.bitRateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL_SEC)
        }

        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var inputSurface: android.view.Surface? = null
        var muxerStarted = false
        var trackIndex = -1

        try {
            onProgress(0.02f, "Preparando codificador H.264 (${options.resolution.label})…")
            try {
                codec = MediaCodec.createEncoderByType(MIME_TYPE)
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                inputSurface = codec.createInputSurface()
                codec.start()
            } catch (err: Throwable) {
                if (options.resolution == ExportResolution.UHD_4K) {
                    error("Este dispositivo no soporta codificación H.264 en 4K (${width}×${height}). Selecciona 1080p o 720p.")
                } else {
                    throw err
                }
            }

            muxer = MediaMuxer(videoTargetFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val bufferInfo = MediaCodec.BufferInfo()

            val renderer = FrameRenderer(
                width = width,
                height = height,
                route = route,
                timeline = timeline,
                geoPoints = geoPoints,
                scheduledPhotos = scheduledPhotos,
                photoBitmaps = photoBitmaps,
                colorTheme = colorTheme,
                zExaggeration = qualityPreset.terrainExaggeration.toFloat(),
                showStats = options.showStats,
                focusCameraOnPhotos = focusCameraOnPhotos,
                backgroundSnapshot = if (options.useMapSnapshotBackground) backgroundSnapshot else null,
            )

            val videoWeight = if (shouldMuxAudio) 0.84f else 0.92f
            for (frameIdx in 0 until totalFrames) {
                coroutineContext.ensureActive()

                val progress = frameIdx.toFloat() / (totalFrames - 1).coerceAtLeast(1)
                val canvas = inputSurface.lockCanvas(null)
                try {
                    renderer.drawFrame(canvas, progress)
                } finally {
                    inputSurface.unlockCanvasAndPost(canvas)
                }

                val drainResult = drainEncoder(codec, muxer, bufferInfo, endOfStream = false, trackIndex = trackIndex, muxerStarted = muxerStarted)
                trackIndex = drainResult.first
                muxerStarted = drainResult.second

                if (frameIdx % 3 == 0 || frameIdx == totalFrames - 1) {
                    val pct = 0.04f + progress * videoWeight
                    onProgress(pct, "Renderizando fotograma ${frameIdx + 1} / $totalFrames")
                }
            }

            onProgress(if (shouldMuxAudio) 0.89f else 0.97f, "Finalizando pista de vídeo…")
            codec.signalEndOfInputStream()
            val finalDrain = drainEncoder(codec, muxer, bufferInfo, endOfStream = true, trackIndex = trackIndex, muxerStarted = muxerStarted)
            muxerStarted = finalDrain.second

            if (!muxerStarted || videoTargetFile.length() <= 0L) {
                error("El codificador de este dispositivo no generó fotogramas válidos.")
            }
        } catch (err: Throwable) {
            runCatching { videoTargetFile.delete() }
            runCatching { finalOutFile.delete() }
            photoBitmaps.values.forEach { runCatching { it.recycle() } }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { inputSurface?.release() }
            runCatching {
                if (muxerStarted) muxer?.stop()
                muxer?.release()
            }
            throw err
        } finally {
            photoBitmaps.values.forEach { runCatching { it.recycle() } }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { inputSurface?.release() }
            runCatching {
                if (muxerStarted) muxer?.stop()
                muxer?.release()
            }
        }

        // Paso opcional: mezclar y muxear canción AAC sincronizada
        var audioIncluded = false
        if (shouldMuxAudio && audioTrack != null) {
            onProgress(0.92f, "Sincronizando y mezclando música…")
            val muxOk = runCatching {
                AudioMuxerHelper.muxAudioIntoMp4(
                    videoOnlyFile = videoTargetFile,
                    audioTrack = audioTrack,
                    videoDurationMs = durationMs,
                    outputFile = finalOutFile,
                )
            }.getOrDefault(false)

            if (muxOk && finalOutFile.exists() && finalOutFile.length() > 0L) {
                audioIncluded = true
                runCatching { videoTargetFile.delete() }
            } else {
                // Fallback seguro: conservar vídeo sin audio para no perder el render.
                runCatching { finalOutFile.delete() }
                videoTargetFile.renameTo(finalOutFile)
            }
        }

        onProgress(1f, if (audioIncluded) "Vídeo MP4 con música listo" else "Vídeo MP4 listo")
        ExportResult(file = finalOutFile, includedAudio = audioIncluded)
    }

    private fun drainEncoder(
        codec: MediaCodec,
        muxer: MediaMuxer,
        bufferInfo: MediaCodec.BufferInfo,
        endOfStream: Boolean,
        trackIndex: Int,
        muxerStarted: Boolean,
    ): Pair<Int, Boolean> {
        var curTrack = trackIndex
        var started = muxerStarted
        var triesWithoutOutput = 0

        while (true) {
            val outIdx = codec.dequeueOutputBuffer(bufferInfo, TIMEOUT_USEC)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) break
                    triesWithoutOutput++
                    if (triesWithoutOutput > 40) break
                }
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (started) break
                    curTrack = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    started = true
                }
                outIdx >= 0 -> {
                    triesWithoutOutput = 0
                    val encodedData = codec.getOutputBuffer(outIdx)
                    if (encodedData != null && bufferInfo.size > 0 && started) {
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            encodedData.position(bufferInfo.offset)
                            encodedData.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(curTrack, encodedData, bufferInfo)
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }
        }
        return curTrack to started
    }

    /**
     * Guarda el MP4 en la galería (Movies/Video3D) usando MediaStore en Android 10+.
     */
    suspend fun saveToGallery(context: Context, videoFile: File): Boolean = withContext(Dispatchers.IO) {
        if (!videoFile.exists()) return@withContext false
        return@withContext try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, videoFile.name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Video3D")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext false
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(videoFile).use { input -> input.copyTo(out) }
                } ?: return@withContext false
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                true
            } else {
                @Suppress("DEPRECATION")
                val targetDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                    "Video3D",
                ).apply { mkdirs() }
                val dest = File(targetDir, videoFile.name)
                FileInputStream(videoFile).use { input ->
                    FileOutputStream(dest).use { out -> input.copyTo(out) }
                }
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    fun shareVideo(context: Context, videoFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            videoFile,
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Compartir vídeo 3D"))
    }

    private fun loadScaledPhotoBitmaps(photos: List<RoutePhoto>, maxEdge: Int): Map<String, Bitmap> {
        val map = mutableMapOf<String, Bitmap>()
        for (photo in photos) {
            try {
                val f = File(photo.filePath)
                if (!f.exists()) continue
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.absolutePath, opts)
                var sample = 1
                while (opts.outWidth / sample > maxEdge * 2 || opts.outHeight / sample > maxEdge * 2) {
                    sample *= 2
                }
                val bmp = BitmapFactory.decodeFile(
                    f.absolutePath,
                    BitmapFactory.Options().apply { inSampleSize = sample },
                ) ?: continue
                map[photo.id] = bmp
            } catch (_: OutOfMemoryError) {
                break
            }
        }
        return map
    }

    private data class NormPoint(val x: Float, val y: Float, val z: Float)

    private data class ScheduledPhoto(
        val photo: RoutePhoto,
        val anchorProgress: Float,
        val triggerProgress: Float,
    )

    private fun normalizeRoute(route: ImportedRoute): List<NormPoint> {
        val midLat = (route.minLat + route.maxLat) / 2.0
        val midLon = (route.minLon + route.maxLon) / 2.0
        val cosLat = cos(Math.toRadians(midLat)).coerceAtLeast(0.2)
        val rawX = route.mapPoints.map { (it.longitude - midLon) * cosLat }
        val rawY = route.mapPoints.map { -(it.latitude - midLat) }
        val minX = rawX.minOrNull() ?: 0.0
        val maxX = rawX.maxOrNull() ?: 1.0
        val minY = rawY.minOrNull() ?: 0.0
        val maxY = rawY.maxOrNull() ?: 1.0
        val cx = (minX + maxX) / 2.0
        val cy = (minY + maxY) / 2.0
        val span = max(maxX - minX, maxY - minY).coerceAtLeast(1e-6)
        val minEle = route.stats.minElevationMeters ?: 0.0
        val maxEle = route.stats.maxElevationMeters ?: minEle
        val eleSpan = (maxEle - minEle).coerceAtLeast(1.0)
        val hasEle = route.stats.hasElevationData
        return route.mapPoints.mapIndexed { idx, pt ->
            NormPoint(
                x = ((rawX[idx] - cx) / span).toFloat(),
                y = ((rawY[idx] - cy) / span).toFloat(),
                z = if (hasEle && pt.elevationMeters != null) {
                    (((pt.elevationMeters - minEle) / eleSpan) * 0.34).toFloat()
                } else 0f,
            )
        }
    }

    private class FrameRenderer(
        width: Int,
        height: Int,
        private val route: ImportedRoute,
        private val timeline: FlyoverTimeline,
        private val geoPoints: List<NormPoint>,
        private val scheduledPhotos: List<ScheduledPhoto>,
        private val photoBitmaps: Map<String, Bitmap>,
        private val colorTheme: RouteColorTheme,
        private val zExaggeration: Float,
        private val showStats: Boolean,
        private val focusCameraOnPhotos: Boolean,
        private val backgroundSnapshot: Bitmap?,
    ) {
        private val w = width.toFloat()
        private val h = height.toFloat()
        private val unit = min(w, h) / 720f

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(Color.parseColor("#06101F"), Color.parseColor("#0A172A"), Color.parseColor("#112642")),
                null, Shader.TileMode.CLAMP,
            )
        }
        private val snapshotDimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(148, 7, 17, 32)
        }
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(85, 42, 78, 122)
            strokeWidth = 1.4f * unit
        }
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 0, 0, 0)
            style = Paint.Style.STROKE
            strokeWidth = 6f * unit
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val remainingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(115, 148, 163, 184)
            style = Paint.Style.STROKE
            strokeWidth = 4.5f * unit
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val doneGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 18f * unit
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            alpha = 82
            shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(colorTheme.startColorArgb.toInt(), colorTheme.midColorArgb.toInt(), colorTheme.endColorArgb.toInt()),
                null, Shader.TileMode.CLAMP,
            )
        }
        private val doneLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 7f * unit
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(colorTheme.startColorArgb.toInt(), colorTheme.midColorArgb.toInt(), colorTheme.endColorArgb.toInt()),
                null, Shader.TileMode.CLAMP,
            )
        }
        private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F1F5F9")
            textSize = 30f * unit
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorTheme.startColorArgb.toInt()
            textSize = 18f * unit
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 16f * unit
        }
        private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F1F5F9")
            textSize = 24f * unit
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        private val cardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(225, 13, 30, 52)
        }
        private val cardBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 56, 189, 248)
            style = Paint.Style.STROKE
            strokeWidth = 2.6f * unit
        }
        private val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F1F5F9")
            textSize = 14f * unit
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val tetherPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(220, 241, 245, 249)
            strokeWidth = 2.4f * unit
        }

        private fun pointAtProgress(p: Float): NormPoint {
            if (geoPoints.isEmpty()) return NormPoint(0f, 0f, 0f)
            val s = timeline.sampleAt(p)
            val idx = s.pointIndex.coerceIn(0, geoPoints.lastIndex)
            val nextIdx = (idx + 1).coerceAtMost(geoPoints.lastIndex)
            val d0 = timeline.cumulativeDistancesMeters[idx]
            val d1 = timeline.cumulativeDistancesMeters[nextIdx]
            val t = if (d1 - d0 > 1e-6) ((s.distanceMeters - d0) / (d1 - d0)).toFloat().coerceIn(0f, 1f) else 0f
            val a = geoPoints[idx]
            val b = geoPoints[nextIdx]
            return NormPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t)
        }

        fun drawFrame(canvas: Canvas, progress: Float) {
            if (backgroundSnapshot != null && !backgroundSnapshot.isRecycled) {
                val srcRatio = backgroundSnapshot.width.toFloat() / backgroundSnapshot.height.coerceAtLeast(1)
                val dstRatio = w / h
                val destRect = if (srcRatio > dstRatio) {
                    val drawW = h * srcRatio
                    RectF((w - drawW) * 0.5f, 0f, (w + drawW) * 0.5f, h)
                } else {
                    val drawH = w / srcRatio
                    RectF(0f, (h - drawH) * 0.5f, w, (h + drawH) * 0.5f)
                }
                canvas.drawBitmap(backgroundSnapshot, null, destRect, null)
                canvas.drawRect(0f, 0f, w, h, snapshotDimPaint)
            } else {
                canvas.drawRect(0f, 0f, w, h, bgPaint)
            }

            val sample = timeline.sampleAt(progress)
            val markerPt = pointAtProgress(progress)

            // Fotos activas alrededor del progreso actual (máximo 3 para evitar solapamientos).
            val activePhotos = scheduledPhotos
                .map { sp -> sp to (1f - (abs(sp.triggerProgress - progress) / PHOTO_WINDOW)).coerceIn(0f, 1f) }
                .filter { it.second > 0f }
                .sortedBy { it.first.triggerProgress }
                .take(3)

            // Zoom suave de cámara cuando se hace foco sobre una foto activa.
            val maxPhotoIntensity = if (focusCameraOnPhotos) activePhotos.maxOfOrNull { it.second } ?: 0f else 0f
            val focusZoom = 1f + maxPhotoIntensity * 0.22f

            val yaw = -0.45f + sin(progress * Math.PI * 2.2).toFloat() * 0.55f
            val pitch = 0.78f + cos(progress * Math.PI * 2.0).toFloat() * 0.08f
            val focusX = markerPt.x * (0.40f + maxPhotoIntensity * 0.16f)
            val focusY = markerPt.y * (0.40f + maxPhotoIntensity * 0.16f)
            val focusZ = markerPt.z * 0.35f
            val cx = w * 0.5f
            val cy = if (showStats) h * 0.44f else h * 0.50f
            val scale = min(w, h) * 0.76f * focusZoom

            val cosY = cos(yaw); val sinY = sin(yaw)
            val sinP = sin(pitch); val cosP = cos(pitch)

            fun proj(px: Float, py: Float, pz: Float): Pair<Float, Float> {
                val sx = px - focusX; val sy = py - focusY; val sz = pz - focusZ
                val rx = sx * cosY - sy * sinY
                val ry = sx * sinY + sy * cosY
                val depth = 2.4f + ry * cosP
                val persp = 2.15f / depth.coerceAtLeast(0.8f)
                return (cx + rx * scale * persp) to (cy + (ry * sinP - sz * zExaggeration * cosP) * scale * persp)
            }

            // Rejilla topográfica
            for (i in 0..8) {
                val t = -0.68f + (1.36f * i / 8f)
                val (ax, ay) = proj(t, -0.68f, 0f); val (bx, by) = proj(t, 0.68f, 0f)
                canvas.drawLine(ax, ay, bx, by, gridPaint)
                val (cx0, cy0) = proj(-0.68f, t, 0f); val (dx, dy) = proj(0.68f, t, 0f)
                canvas.drawLine(cx0, cy0, dx, dy, gridPaint)
            }

            if (geoPoints.size >= 2) {
                val shadowPath = Path()
                val remPath = Path()
                val donePath = Path()
                val splitIdx = sample.pointIndex.coerceIn(0, geoPoints.lastIndex)

                geoPoints.forEachIndexed { idx, pt ->
                    val (gx, gy) = proj(pt.x, pt.y, 0f)
                    val (ex, ey) = proj(pt.x, pt.y, pt.z)
                    if (idx == 0) {
                        shadowPath.moveTo(gx, gy)
                        remPath.moveTo(ex, ey)
                        donePath.moveTo(ex, ey)
                    } else {
                        shadowPath.lineTo(gx, gy)
                        remPath.lineTo(ex, ey)
                        if (idx <= splitIdx) donePath.lineTo(ex, ey)
                    }
                }
                val (mx, my) = proj(markerPt.x, markerPt.y, markerPt.z)
                val (mgx, mgy) = proj(markerPt.x, markerPt.y, 0f)
                donePath.lineTo(mx, my)

                canvas.drawPath(shadowPath, shadowPaint)
                canvas.drawPath(remPath, remainingPaint)
                canvas.drawPath(donePath, doneGlowPaint)
                canvas.drawPath(donePath, doneLinePaint)

                // Pines de fotos fijas sobre el recorrido
                val pinDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colorTheme.midColorArgb.toInt() }
                val pinRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
                scheduledPhotos.forEach { sp ->
                    val pt = pointAtProgress(sp.anchorProgress)
                    val (px, py) = proj(pt.x, pt.y, pt.z)
                    canvas.drawCircle(px, py, 6.5f * unit, pinRingPaint)
                    canvas.drawCircle(px, py, 4f * unit, pinDotPaint)
                }

                // Marcador principal con halo
                val pinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = colorTheme.startColorArgb.toInt()
                    alpha = 155
                    strokeWidth = 2.6f * unit
                }
                canvas.drawLine(mgx, mgy, mx, my, pinPaint)
                val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = colorTheme.startColorArgb.toInt()
                    alpha = 95
                }
                canvas.drawCircle(mx, my, 26f * unit, glow)
                val outer = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
                canvas.drawCircle(mx, my, 12f * unit, outer)
                val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colorTheme.endColorArgb.toInt() }
                canvas.drawCircle(mx, my, 7.5f * unit, inner)
            }

            // Tarjeta de cabecera
            val pad = 34f * unit
            canvas.drawText(route.name.take(28), pad, pad + 32f * unit, titlePaint)
            canvas.drawText("VIDEO3D · ${RouteStatsCalculator.formatDistance(route.stats.distanceMeters)}", pad, pad + 60f * unit, subtitlePaint)

            // Tarjetas/billboards anti-solapamiento con pin y línea visual al punto del recorrido
            if (activePhotos.isNotEmpty()) {
                val count = activePhotos.size
                val gap = 14f * unit
                val slotMaxW = if (count == 1) min(w * 0.44f, 320f * unit) else min((w - pad * 2f - gap * (count - 1)) / count, 230f * unit)
                val totalRowW = slotMaxW * count + gap * (count - 1)
                val rowStartX = (w - totalRowW) * 0.5f
                val cardTopBase = pad + 88f * unit

                activePhotos.forEachIndexed { idx, (sp, intensity) ->
                    val bmp = photoBitmaps[sp.photo.id] ?: return@forEachIndexed
                    if (bmp.isRecycled) return@forEachIndexed

                    // Animación suave de aparición / zoom (ease-out)
                    val eased = 1f - (1f - intensity) * (1f - intensity)
                    val animScale = 0.82f + eased * 0.18f
                    val alphaInt = (eased * 255f).toInt().coerceIn(0, 255)

                    val ratio = bmp.height.toFloat() / bmp.width.coerceAtLeast(1)
                    val baseH = (slotMaxW * ratio).coerceIn(112f * unit, 210f * unit) + 28f * unit
                    val cardW = slotMaxW * animScale
                    val cardH = baseH * animScale
                    val centerX = rowStartX + idx * (slotMaxW + gap) + slotMaxW * 0.5f
                    val centerY = cardTopBase + baseH * 0.5f
                    val rect = RectF(centerX - cardW * 0.5f, centerY - cardH * 0.5f, centerX + cardW * 0.5f, centerY + cardH * 0.5f)

                    // Línea visual (tether) desde el punto exacto del recorrido hasta la tarjeta
                    val anchorPt = pointAtProgress(sp.anchorProgress)
                    val (ax, ay) = proj(anchorPt.x, anchorPt.y, anchorPt.z)
                    tetherPaint.alpha = (alphaInt * 0.85f).toInt()
                    canvas.drawLine(ax, ay, rect.centerX(), rect.bottom, tetherPaint)
                    val dotRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(alphaInt, 255, 255, 255) }
                    val dotCore = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colorTheme.startColorArgb.toInt(); alpha = alphaInt }
                    canvas.drawCircle(ax, ay, 8f * unit, dotRing)
                    canvas.drawCircle(ax, ay, 4.8f * unit, dotCore)

                    // Tarjeta con borde, foto y leyenda
                    cardBgPaint.alpha = (alphaInt * 0.9f).toInt()
                    cardBorderPaint.alpha = alphaInt
                    canvas.drawRoundRect(rect, 18f * unit, 18f * unit, cardBgPaint)

                    val imgPad = 6f * unit
                    val imgRect = RectF(rect.left + imgPad, rect.top + imgPad, rect.right - imgPad, rect.bottom - 26f * unit)
                    val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { alpha = alphaInt }
                    canvas.save()
                    val clip = Path().apply { addRoundRect(imgRect, 12f * unit, 12f * unit, Path.Direction.CW) }
                    canvas.clipPath(clip)
                    canvas.drawBitmap(bmp, null, imgRect, imgPaint)
                    canvas.restore()

                    canvas.drawRoundRect(rect, 18f * unit, 18f * unit, cardBorderPaint)
                    captionPaint.alpha = alphaInt
                    val shortLabel = sp.photo.label.take(18)
                    canvas.drawText(shortLabel, rect.left + 10f * unit, rect.bottom - 8f * unit, captionPaint)
                }
                // Restaurar alfa de pinturas compartidas
                cardBgPaint.alpha = 225
                cardBorderPaint.alpha = 215
            }

            // Panel inferior de estadísticas en vivo
            if (showStats) {
                val boxH = 148f * unit
                val rect = RectF(pad, h - boxH - pad, w - pad, h - pad)
                canvas.drawRoundRect(rect, 24f * unit, 24f * unit, cardBgPaint)
                canvas.drawRoundRect(rect, 24f * unit, 24f * unit, cardBorderPaint)

                val cols = 4
                val colW = rect.width() / cols
                val labels = arrayOf("DISTANCIA", "ALTITUD", "DESNIVEL +", "TIEMPO")
                val vals = arrayOf(
                    RouteStatsCalculator.formatDistance(sample.distanceMeters),
                    RouteStatsCalculator.formatElevation(sample.elevationMeters),
                    RouteStatsCalculator.formatElevation(sample.cumulativeGainMeters),
                    RouteStatsCalculator.formatDuration(sample.elapsedTimeMillis),
                )
                for (i in 0 until cols) {
                    val tx = rect.left + 20f * unit + i * colW
                    canvas.drawText(labels[i], tx, rect.top + 42f * unit, labelPaint)
                    canvas.drawText(vals[i], tx, rect.top + 78f * unit, valuePaint)
                }

                val barY = rect.bottom - 30f * unit
                val barLeft = rect.left + 20f * unit
                val barRight = rect.right - 20f * unit
                val barBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#23416B")
                    strokeWidth = 7f * unit
                    strokeCap = Paint.Cap.ROUND
                }
                val barFg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(barLeft, barY, barRight, barY, colorTheme.startColorArgb.toInt(), colorTheme.endColorArgb.toInt(), Shader.TileMode.CLAMP)
                    strokeWidth = 7f * unit
                    strokeCap = Paint.Cap.ROUND
                }
                canvas.drawLine(barLeft, barY, barRight, barY, barBg)
                canvas.drawLine(barLeft, barY, barLeft + (barRight - barLeft) * progress.coerceIn(0f, 1f), barY, barFg)
            }
        }
    }
}
