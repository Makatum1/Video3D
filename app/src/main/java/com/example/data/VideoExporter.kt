package com.example.data

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.example.ui.components.PuigCampanaMapAssets
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import androidx.core.content.FileProvider
import com.example.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Exportador real de vídeo MP4 (H.264 / AVC + AAC opcional) usando MediaCodec + Surface + MediaMuxer.
 * Incluye recorrido 3D, cámara con zoom opcional hacia fotos, billboards anti-solapamiento
 * con pin y línea visual al trackpoint exacto, animación de aparición y mezcla de canción.
 */
object VideoExporter {
    private const val TAG = "VideoExporter"
    private const val MIME_TYPE = "video/avc"
    private const val FPS = 30
    private const val I_FRAME_INTERVAL_SEC = 1
    private const val TIMEOUT_USEC = 10_000L
    private const val EOS_MAX_EMPTY_TRIES = 250 // Hasta ~2.5 s para evitar truncar la cola en 4K
    private const val PHOTO_WINDOW = 0.055f
    private const val DURATION_TOLERANCE_MS = 100L
    private const val EGL_RECORDABLE_ANDROID = 0x3142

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
        playbackSpeed: FlyoverSpeed = FlyoverSpeed.X1,
        mapStyle: MapStylePreset = MapStylePreset.SATELLITE,
        onProgress: (Float, String) -> Unit,
    ): ExportResult = withContext(Dispatchers.Default) {
        val (width, height) = options.outputDimensions()
        val resolvedSeconds = options.resolvedDurationSeconds(route, playbackSpeed)
        val totalFrames = (resolvedSeconds * FPS).coerceAtLeast(30)
        val durationMs = resolvedSeconds * 1000L

        val exportsDir = File(context.cacheDir, "exports").apply { mkdirs() }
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
        var inputSurface: Surface? = null
        var eglRenderer: EglBitmapRenderer? = null
        var frameBitmap: Bitmap? = null
        var muxerStarted = false
        var muxerStopped = false
        var trackIndex = -1
        var rendererTerrainCleanup: (() -> Unit)? = null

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

            eglRenderer = EglBitmapRenderer(inputSurface, width, height)
            frameBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val frameCanvas = Canvas(frameBitmap)

            muxer = MediaMuxer(videoTargetFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val bufferInfo = MediaCodec.BufferInfo()

            val puigAssets = if (SamplePuigCampana.containsRoute(route)) {
                val dem = SamplePuigCampana.loadDemGrid(context)
                PuigCampanaMapAssets.load(context, mapStyle, dem)
            } else {
                null
            }
            val terrainBufW = if (puigAssets != null && mapStyle != MapStylePreset.NORMAL) {
                if (width >= height) 560 else 420
            } else 0
            val terrainBufH = if (terrainBufW > 0) {
                ((terrainBufW.toFloat() * height.toFloat()) / width.toFloat()).toInt().coerceIn(240, 800)
            } else 0
            val terrainBmp = if (terrainBufW > 0) {
                Bitmap.createBitmap(terrainBufW, terrainBufH, Bitmap.Config.ARGB_8888)
            } else null
            rendererTerrainCleanup = {
                runCatching { terrainBmp?.recycle() }
                runCatching { puigAssets?.bitmap?.recycle() }
            }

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
                puigAssets = puigAssets,
                terrainBmp = terrainBmp,
                mapStyle = mapStyle,
            )

            val videoWeight = if (shouldMuxAudio) 0.84f else 0.92f
            for (frameIdx in 0 until totalFrames) {
                coroutineContext.ensureActive()

                val progress = frameIdx.toFloat() / (totalFrames - 1).coerceAtLeast(1)
                renderer.drawFrame(frameCanvas, progress)

                val ptsNs = (frameIdx.toLong() * 1_000_000_000L) / FPS.toLong()
                eglRenderer.drawBitmap(frameBitmap, ptsNs)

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

            // Cerrar muxer de forma explícita para que un fallo en stop() sea un error real de exportación.
            muxer.stop()
            muxerStopped = true
        } catch (err: Throwable) {
            runCatching { videoTargetFile.delete() }
            runCatching { finalOutFile.delete() }
            throw err
        } finally {
            photoBitmaps.values.forEach { runCatching { it.recycle() } }
            runCatching { rendererTerrainCleanup?.invoke() }
            runCatching { frameBitmap?.recycle() }
            runCatching { eglRenderer?.release() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { inputSurface?.release() }
            if (muxerStarted && !muxerStopped) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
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

        verifyMp4Duration(finalOutFile, durationMs)

        onProgress(1f, if (audioIncluded) "Vídeo MP4 con música listo" else "Vídeo MP4 listo")
        ExportResult(file = finalOutFile, includedAudio = audioIncluded)
    }

    private fun verifyMp4Duration(file: File, expectedDurationMs: Long) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val actualMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            if (actualMs == null) {
                Log.w(TAG, "No se pudo leer la duración real del MP4: ${file.name}")
                return
            }
            val diffMs = actualMs - expectedDurationMs
            val ok = abs(diffMs) <= DURATION_TOLERANCE_MS
            val msg = "Duración MP4: real=${actualMs}ms, esperada=${expectedDurationMs}ms, diff=${diffMs}ms (ok=$ok)"
            if (ok) Log.d(TAG, msg) else Log.w(TAG, msg)
        } catch (err: Exception) {
            Log.w(TAG, "Error verificando duración del MP4: ${err.message}")
        } finally {
            runCatching { retriever.release() }
        }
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
                    if (triesWithoutOutput > EOS_MAX_EMPTY_TRIES) break
                }
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!started) {
                        curTrack = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        started = true
                    }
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
     * Guarda el MP4 en la galería (Movies/Video3D) usando MediaStore (Android 10+ / API 29+).
     * Si la escritura o actualización falla, elimina la fila pendiente creada en MediaStore.
     */
    suspend fun saveToGallery(context: Context, videoFile: File): Boolean = withContext(Dispatchers.IO) {
        if (!videoFile.exists()) return@withContext false
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, videoFile.name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Video3D")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext false
        return@withContext try {
            val outStream = resolver.openOutputStream(uri)
                ?: error("No se pudo abrir el flujo de salida en MediaStore.")
            outStream.use { out ->
                FileInputStream(videoFile).use { input -> input.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            val updated = resolver.update(uri, values, null, null)
            if (updated <= 0) {
                runCatching { resolver.delete(uri, null, null) }
                false
            } else {
                true
            }
        } catch (_: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            false
        }
    }

    /**
     * Limpia archivos temporales y conserva solo los [keepLast] MP4 exportados más recientes
     * en cacheDir/exports (además de borrar exports heredados en filesDir/exports).
     */
    fun pruneOldExports(context: Context, keepLast: Int = 3) {
        val cacheExports = File(context.cacheDir, "exports")
        if (cacheExports.exists()) {
            val files = cacheExports.listFiles().orEmpty()
            files.filter { it.isFile && it.name.startsWith("tmp_") }
                .forEach { runCatching { it.delete() } }

            val mp4Files = files
                .filter { it.isFile && !it.name.startsWith("tmp_") && it.extension.equals("mp4", ignoreCase = true) }
                .sortedByDescending { it.lastModified() }
            mp4Files.drop(keepLast.coerceAtLeast(0))
                .forEach { runCatching { it.delete() } }
        }

        val legacyExports = File(context.filesDir, "exports")
        if (legacyExports.exists()) {
            runCatching { legacyExports.deleteRecursively() }
        }
    }

    /**
     * Copia una única vez el vídeo MP4 de prueba incluido en res/raw a cacheDir/exports
     * para poder probar el reproductor, el guardado en galería, compartir y borrado.
     */
    fun seedSampleVideo(context: Context): File? {
        return runCatching {
            val exportsDir = File(context.cacheDir, "exports").apply { mkdirs() }
            LEGACY_SAMPLE_VIDEO_FILE_NAMES.forEach { legacyName ->
                val legacySample = File(exportsDir, legacyName)
                if (legacySample.exists()) {
                    runCatching { legacySample.delete() }
                }
            }
            val outFile = File(exportsDir, SAMPLE_VIDEO_FILE_NAME)
            if (!outFile.exists() || outFile.length() == 0L) {
                context.resources.openRawResource(R.raw.sample_video3d).use { input ->
                    FileOutputStream(outFile).use { output ->
                        input.copyTo(output)
                    }
                }
            }
            outFile
        }.getOrNull()
    }

    private val LEGACY_SAMPLE_VIDEO_FILE_NAMES = listOf(
        "video3d_Ruta_de_prueba_1700000000000.mp4",
        "video3d_Puig_Campana_ejemplo_1700000000001.mp4",
        "video3d_Puig_Campana_Satelite_3D_1700000000002.mp4",
    )
    private const val SAMPLE_VIDEO_FILE_NAME = "video3d_Puig_Campana_Satelite_3D_1700000000003.mp4"

    /**
     * Lista los vídeos MP4 creados en cacheDir/exports ordenados del más reciente al más antiguo.
     */
    suspend fun listExportedVideos(
        context: Context,
        savedFileNames: Set<String> = emptySet(),
    ): List<ExportedVideoItem> = withContext(Dispatchers.IO) {
        val exportsDir = File(context.cacheDir, "exports")
        if (!exportsDir.exists()) return@withContext emptyList()
        val files = exportsDir.listFiles()
            ?.filter { it.isFile && !it.name.startsWith("tmp_") && it.extension.equals("mp4", ignoreCase = true) && it.length() > 0L }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()

        files.map { file ->
            val retriever = MediaMetadataRetriever()
            var durationMs: Long? = null
            var w: Int? = null
            var h: Int? = null
            try {
                retriever.setDataSource(file.absolutePath)
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
                h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            } catch (_: Exception) {
                // Conservamos el archivo aunque falten metadatos de vídeo.
            } finally {
                runCatching { retriever.release() }
            }
            ExportedVideoItem(
                filePath = file.absolutePath,
                fileName = file.name,
                sizeBytes = file.length(),
                lastModifiedMillis = file.lastModified(),
                durationMillis = durationMs,
                width = w,
                height = h,
                savedToGallery = savedFileNames.contains(file.name),
            )
        }
    }

    suspend fun loadVideoThumbnail(file: File, maxEdge: Int = 240): Bitmap? = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext null
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val raw = retriever.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return@withContext null
            val longest = max(raw.width, raw.height).coerceAtLeast(1)
            if (longest <= maxEdge) {
                raw
            } else {
                val scale = maxEdge.toFloat() / longest.toFloat()
                val scaledW = (raw.width * scale).toInt().coerceAtLeast(1)
                val scaledH = (raw.height * scale).toInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(raw, scaledW, scaledH, true)
                if (scaled !== raw) raw.recycle()
                scaled
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun deleteExportedVideo(file: File): Boolean = runCatching {
        !file.exists() || file.delete()
    }.getOrDefault(false)

    fun shareVideo(context: Context, videoFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            videoFile,
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(context.contentResolver, "Vídeo 3D", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "Compartir vídeo 3D").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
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

    /**
     * Renderizador EGL / OpenGL ES 2.0 que sube un Bitmap como textura y lo dibuja en la
     * superficie de entrada de MediaCodec fijando el timestamp de presentación (PTS) exacto.
     */
    private class EglBitmapRenderer(
        inputSurface: Surface,
        private val width: Int,
        private val height: Int,
    ) {
        private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        private var programId: Int = 0
        private var textureId: Int = 0
        private var textureUploaded: Boolean = false
        private var aPosLoc: Int = -1
        private var aTexLoc: Int = -1

        private val vertexBuffer: FloatBuffer = ByteBuffer.allocateDirect(QUAD_VERTICES.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(QUAD_VERTICES); position(0) }

        private val texCoordBuffer: FloatBuffer = ByteBuffer.allocateDirect(QUAD_TEX_COORDS.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(QUAD_TEX_COORDS); position(0) }

        init {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            check(eglDisplay != EGL14.EGL_NO_DISPLAY) { "No se pudo obtener EGLDisplay." }

            val versions = IntArray(2)
            check(EGL14.eglInitialize(eglDisplay, versions, 0, versions, 1)) { "No se pudo inicializar EGL14." }

            val configAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL_RECORDABLE_ANDROID, 1,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            check(EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, configs.size, numConfigs, 0) && numConfigs[0] > 0) {
                "No se encontró configuración EGL compatible con MediaCodec."
            }
            val eglConfig = configs[0] ?: error("EGLConfig nula.")

            val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
            check(eglContext != EGL14.EGL_NO_CONTEXT) { "No se pudo crear contexto OpenGL ES 2." }

            val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, inputSurface, surfaceAttribs, 0)
            check(eglSurface != EGL14.EGL_NO_SURFACE) { "No se pudo crear EGLSurface para el codificador." }

            check(EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) { "eglMakeCurrent falló." }

            programId = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
            aPosLoc = GLES20.glGetAttribLocation(programId, "aPosition")
            aTexLoc = GLES20.glGetAttribLocation(programId, "aTexCoord")

            val textures = IntArray(1)
            GLES20.glGenTextures(1, textures, 0)
            textureId = textures[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }

        fun drawBitmap(bitmap: Bitmap, presentationTimeNs: Long) {
            GLES20.glViewport(0, 0, width, height)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glUseProgram(programId)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
            if (!textureUploaded) {
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
                textureUploaded = true
            } else {
                GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bitmap)
            }

            vertexBuffer.position(0)
            GLES20.glEnableVertexAttribArray(aPosLoc)
            GLES20.glVertexAttribPointer(aPosLoc, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)

            texCoordBuffer.position(0)
            GLES20.glEnableVertexAttribArray(aTexLoc)
            GLES20.glVertexAttribPointer(aTexLoc, 2, GLES20.GL_FLOAT, false, 0, texCoordBuffer)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            GLES20.glDisableVertexAttribArray(aPosLoc)
            GLES20.glDisableVertexAttribArray(aTexLoc)

            EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, presentationTimeNs)
            check(EGL14.eglSwapBuffers(eglDisplay, eglSurface)) { "eglSwapBuffers falló." }
        }

        fun release() {
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (textureId != 0) {
                    GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
                    textureId = 0
                }
                if (programId != 0) {
                    GLES20.glDeleteProgram(programId)
                    programId = 0
                }
                if (eglSurface != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglDestroySurface(eglDisplay, eglSurface)
                    eglSurface = EGL14.EGL_NO_SURFACE
                }
                if (eglContext != EGL14.EGL_NO_CONTEXT) {
                    EGL14.eglDestroyContext(eglDisplay, eglContext)
                    eglContext = EGL14.EGL_NO_CONTEXT
                }
                EGL14.eglReleaseThread()
                EGL14.eglTerminate(eglDisplay)
                eglDisplay = EGL14.EGL_NO_DISPLAY
            }
        }

        private fun loadShader(type: Int, source: String): Int {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)
            val compiled = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
            if (compiled[0] == 0) {
                val info = GLES20.glGetShaderInfoLog(shader)
                GLES20.glDeleteShader(shader)
                error("Error compilando shader GL: $info")
            }
            return shader
        }

        private fun createProgram(vertexSource: String, fragmentSource: String): Int {
            val vs = loadShader(GLES20.GL_VERTEX_SHADER, vertexSource)
            val fs = loadShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
            val program = GLES20.glCreateProgram()
            GLES20.glAttachShader(program, vs)
            GLES20.glAttachShader(program, fs)
            GLES20.glLinkProgram(program)
            val linked = IntArray(1)
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0)
            GLES20.glDeleteShader(vs)
            GLES20.glDeleteShader(fs)
            if (linked[0] == 0) {
                val info = GLES20.glGetProgramInfoLog(program)
                GLES20.glDeleteProgram(program)
                error("Error enlazando programa GL: $info")
            }
            return program
        }

        companion object {
            private val QUAD_VERTICES = floatArrayOf(
                -1f, -1f,
                 1f, -1f,
                -1f,  1f,
                 1f,  1f,
            )
            // Coordenada V invertida porque Bitmap tiene el origen arriba y OpenGL abajo.
            private val QUAD_TEX_COORDS = floatArrayOf(
                0f, 1f,
                1f, 1f,
                0f, 0f,
                1f, 0f,
            )
            private const val VERTEX_SHADER = """
                attribute vec4 aPosition;
                attribute vec2 aTexCoord;
                varying vec2 vTexCoord;
                void main() {
                    gl_Position = aPosition;
                    vTexCoord = aTexCoord;
                }
            """
            private const val FRAGMENT_SHADER = """
                precision mediump float;
                varying vec2 vTexCoord;
                uniform sampler2D uTexture;
                void main() {
                    gl_FragColor = texture2D(uTexture, vTexCoord);
                }
            """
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
        colorTheme: RouteColorTheme,
        private val zExaggeration: Float,
        private val showStats: Boolean,
        private val focusCameraOnPhotos: Boolean,
        private val backgroundSnapshot: Bitmap?,
        private val puigAssets: PuigCampanaMapAssets? = null,
        private val terrainBmp: Bitmap? = null,
        private val mapStyle: MapStylePreset = MapStylePreset.SATELLITE,
    ) {
        private val w = width.toFloat()
        private val h = height.toFloat()
        private val unit = min(w, h) / 720f
        private val pad = 34f * unit
        private val boxH = if (route.stats.hasElevationData) 216f * unit else 148f * unit
        private val statsRect = RectF(pad, h - boxH - pad, w - pad, h - pad)
        private val barY = statsRect.bottom - 30f * unit
        private val barLeft = statsRect.left + 20f * unit
        private val barRight = statsRect.right - 20f * unit
        private val profileTop = statsRect.top + 108f * unit
        private val profileBottom = statsRect.bottom - 26f * unit
        private val profileLeft = barLeft
        private val profileRight = barRight
        private val profileMinEle = route.stats.minElevationMeters ?: 0.0
        private val profileMaxEle = route.stats.maxElevationMeters ?: profileMinEle
        private val profileEleSpan = (profileMaxEle - profileMinEle).coerceAtLeast(1.0)
        private val profileSamples: DoubleArray = if (route.stats.hasElevationData) {
            val count = 120
            DoubleArray(count) { i ->
                timeline.sampleAt(i.toFloat() / (count - 1)).elevationMeters ?: profileMinEle
            }
        } else {
            DoubleArray(0)
        }
        private val smoothHeadings: FloatArray = computeSmoothHeadings(geoPoints)

        // Objetos reutilizables entre fotogramas para evitar presión de GC.
        private val shadowPath = Path()
        private val remPath = Path()
        private val donePath = Path()
        private val profileFullPath = Path()
        private val profileDonePath = Path()
        private val profileFillPath = Path()
        private val clipPath = Path()
        private val destRect = RectF()
        private val cardRect = RectF()
        private val imgRect = RectF()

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
        private val pinDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorTheme.midColorArgb.toInt()
        }
        private val pinRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
        }
        private val markerPinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorTheme.startColorArgb.toInt()
            alpha = 155
            strokeWidth = 2.6f * unit
        }
        private val markerGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorTheme.startColorArgb.toInt()
            alpha = 95
        }
        private val markerOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
        }
        private val markerInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorTheme.endColorArgb.toInt()
        }
        private val photoDotRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
        }
        private val photoDotCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorTheme.startColorArgb.toInt()
        }
        private val photoImgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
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
        private val barBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#23416B")
            strokeWidth = 7f * unit
            strokeCap = Paint.Cap.ROUND
        }
        private val barFgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                barLeft, barY, barRight, barY,
                colorTheme.startColorArgb.toInt(),
                colorTheme.endColorArgb.toInt(),
                Shader.TileMode.CLAMP,
            )
            strokeWidth = 7f * unit
            strokeCap = Paint.Cap.ROUND
        }
        private val profileLineBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(145, 148, 163, 184)
            style = Paint.Style.STROKE
            strokeWidth = 2.6f * unit
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val profileLineDonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                profileLeft, profileTop, profileRight, profileTop,
                colorTheme.startColorArgb.toInt(),
                colorTheme.endColorArgb.toInt(),
                Shader.TileMode.CLAMP,
            )
            style = Paint.Style.STROKE
            strokeWidth = 3.8f * unit
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val profileFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                profileLeft, profileTop, profileLeft, profileBottom,
                Color.argb(
                    118,
                    Color.red(colorTheme.startColorArgb.toInt()),
                    Color.green(colorTheme.startColorArgb.toInt()),
                    Color.blue(colorTheme.startColorArgb.toInt()),
                ),
                Color.argb(
                    12,
                    Color.red(colorTheme.startColorArgb.toInt()),
                    Color.green(colorTheme.startColorArgb.toInt()),
                    Color.blue(colorTheme.startColorArgb.toInt()),
                ),
                Shader.TileMode.CLAMP,
            )
            style = Paint.Style.FILL
        }
        private val profileGridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(42, 255, 255, 255)
            strokeWidth = 1.2f * unit
        }
        private val profileSmallLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 12f * unit
        }
        private val statLabels = arrayOf("DISTANCIA", "ALTITUD", "DESNIVEL +", "TIEMPO")
        private val routeTitle = route.name.take(28)
        private val routeSubtitle = "VIDEO3D · ${RouteStatsCalculator.formatDistance(route.stats.distanceMeters)}"
        private val terrainFrameBuf = terrainBmp?.let { IntArray(it.width * it.height) }
        private val terrainYBuf = terrainBmp?.let { IntArray(it.width) }
        private val terrainFilterPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val terrainMatrix = Matrix()
        private val puigRoutePts: List<Triple<Float, Float, Float>> = puigAssets?.let { assets ->
            route.mapPoints.map { pt ->
                Triple(
                    assets.toMapX(pt.longitude),
                    assets.toMapY(pt.latitude),
                    assets.sampleElevationMeters(pt.latitude, pt.longitude),
                )
            }
        } ?: emptyList()
        private val puigSmoothHeadings: FloatArray = puigAssets?.let {
            if (puigRoutePts.size < 2) FloatArray(puigRoutePts.size)
            else {
                val raw = FloatArray(puigRoutePts.size) { i ->
                    val i0 = (i - 3).coerceAtLeast(0)
                    val i1 = (i + 7).coerceAtMost(puigRoutePts.lastIndex)
                    val dx = puigRoutePts[i1].first - puigRoutePts[i0].first
                    val dy = puigRoutePts[i1].second - puigRoutePts[i0].second
                    if (hypot(dx, dy) < 1e-3f) (-Math.PI / 2.0).toFloat() else atan2(dy, dx)
                }
                val win = max(4, puigRoutePts.size / 22)
                var lastValid = (-Math.PI / 2.0).toFloat()
                FloatArray(puigRoutePts.size) { i ->
                    var sx = 0f
                    var sy = 0f
                    val a = (i - win).coerceAtLeast(0)
                    val b = (i + win).coerceAtMost(puigRoutePts.lastIndex)
                    for (j in a..b) {
                        sx += cos(raw[j])
                        sy += sin(raw[j])
                    }
                    if (hypot(sx, sy) > 0.35f) lastValid = atan2(sy, sx)
                    lastValid
                }
            }
        } ?: FloatArray(0)

        private fun computeSmoothHeadings(pts: List<NormPoint>): FloatArray {
            if (pts.size < 2) return FloatArray(pts.size)
            val raw = FloatArray(pts.size)
            for (i in pts.indices) {
                val i0 = (i - 3).coerceAtLeast(0)
                val i1 = (i + 7).coerceAtMost(pts.lastIndex)
                val dx = pts[i1].x - pts[i0].x
                val dy = pts[i1].y - pts[i0].y
                raw[i] = if (hypot(dx, dy) < 1e-4f && i > 0) {
                    raw[i - 1]
                } else {
                    atan2(-dx, -dy)
                }
            }
            val smooth = FloatArray(pts.size)
            val win = max(4, pts.size / 22)
            var lastValid = 0f
            for (i in pts.indices) {
                var sx = 0f
                var sy = 0f
                val start = (i - win).coerceAtLeast(0)
                val end = (i + win).coerceAtMost(pts.lastIndex)
                for (j in start..end) {
                    sx += cos(raw[j])
                    sy += sin(raw[j])
                }
                if (hypot(sx, sy) > 0.35f) {
                    lastValid = atan2(sy, sx)
                }
                smooth[i] = lastValid
            }
            return smooth
        }

        private fun lerpAngle(a: Float, b: Float, t: Float): Float {
            var diff = b - a
            while (diff > Math.PI) diff -= (2.0 * Math.PI).toFloat()
            while (diff < -Math.PI) diff += (2.0 * Math.PI).toFloat()
            return a + diff * t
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
            val sample = timeline.sampleAt(progress)
            val markerPt = pointAtProgress(progress)

            // Fotos activas alrededor del progreso actual (máximo 3 para evitar solapamientos).
            val activePhotos = scheduledPhotos
                .map { sp -> sp to (1f - (abs(sp.triggerProgress - progress) / PHOTO_WINDOW)).coerceIn(0f, 1f) }
                .filter { it.second > 0f }
                .sortedBy { it.first.triggerProgress }
                .take(3)

            val maxPhotoIntensity = if (focusCameraOnPhotos) activePhotos.maxOfOrNull { it.second } ?: 0f else 0f
            val focusZoom = 1.28f + maxPhotoIntensity * 0.24f

            val assets = puigAssets
            val tBmp = terrainBmp
            val fBuf = terrainFrameBuf
            val yBuf = terrainYBuf
            var projectAnchor: ((Float) -> Pair<Float, Float>?)? = null
            if (assets != null && !assets.bitmap.isRecycled && puigRoutePts.size >= 2 && timeline.cumulativeDistancesMeters.isNotEmpty()) {
                val isNormal = mapStyle == MapStylePreset.NORMAL
                val exactIdx = sample.pointIndex.coerceIn(0, puigRoutePts.lastIndex)
                val nextIdx = (exactIdx + 1).coerceAtMost(puigRoutePts.lastIndex)
                val d0 = if (timeline.cumulativeDistancesMeters.isNotEmpty()) {
                    timeline.cumulativeDistancesMeters[exactIdx.coerceIn(0, timeline.cumulativeDistancesMeters.lastIndex)]
                } else 0.0
                val d1 = if (timeline.cumulativeDistancesMeters.isNotEmpty()) {
                    timeline.cumulativeDistancesMeters[nextIdx.coerceIn(0, timeline.cumulativeDistancesMeters.lastIndex)]
                } else 0.0
                val frac = if (d1 - d0 > 1e-6) ((sample.distanceMeters - d0) / (d1 - d0)).toFloat().coerceIn(0f, 1f) else 0f
                val heading = if (isNormal) {
                    (-Math.PI / 2.0).toFloat()
                } else {
                    lerpAngle(
                        puigSmoothHeadings.getOrElse(exactIdx) { (-Math.PI / 2.0).toFloat() },
                        puigSmoothHeadings.getOrElse(nextIdx) { (-Math.PI / 2.0).toFloat() },
                        frac,
                    )
                }
                val markerX = assets.toMapX(sample.longitude)
                val markerY = assets.toMapY(sample.latitude)
                val markerEle = assets.sampleElevationMeters(sample.latitude, sample.longitude)
                val splitIdx = sample.pointIndex.coerceIn(0, puigRoutePts.lastIndex)

                if (isNormal) {
                    val scale = (min(w, h) / 620f) * (1.75f + maxPhotoIntensity * 0.45f)
                    val cx = w * 0.5f
                    val cy = if (showStats) h * 0.40f else h * 0.48f
                    val tsX = assets.worldToTexScaleX()
                    val tsY = assets.worldToTexScaleY()
                    terrainMatrix.reset()
                    terrainMatrix.postTranslate(-markerX * tsX, -markerY * tsY)
                    terrainMatrix.postScale(scale / tsX, scale / tsY)
                    terrainMatrix.postTranslate(cx, cy)
                    canvas.drawColor(Color.parseColor("#E5ECF2"))
                    canvas.drawBitmap(assets.bitmap, terrainMatrix, terrainFilterPaint)

                    canvas.save()
                    if (showStats) canvas.clipRect(0f, 0f, w, statsRect.top - 4f)
                    shadowPath.rewind(); remPath.rewind(); donePath.rewind()
                    puigRoutePts.forEachIndexed { idx, (mx, my, _) ->
                        val sx = cx + (mx - markerX) * scale
                        val sy = cy + (my - markerY) * scale
                        if (idx == 0) { shadowPath.moveTo(sx, sy); remPath.moveTo(sx, sy); donePath.moveTo(sx, sy) }
                        else {
                            shadowPath.lineTo(sx, sy); remPath.lineTo(sx, sy)
                            if (idx <= splitIdx) donePath.lineTo(sx, sy)
                        }
                    }
                    donePath.lineTo(cx, cy)
                    canvas.drawPath(shadowPath, shadowPaint)
                    canvas.drawPath(remPath, remainingPaint)
                    canvas.drawPath(donePath, doneGlowPaint)
                    canvas.drawPath(donePath, doneLinePaint)
                    scheduledPhotos.forEach { sp ->
                        val ps = timeline.sampleAt(sp.anchorProgress)
                        val px = cx + (assets.toMapX(ps.longitude) - markerX) * scale
                        val py = cy + (assets.toMapY(ps.latitude) - markerY) * scale
                        canvas.drawCircle(px, py, 6.5f * unit, pinRingPaint)
                        canvas.drawCircle(px, py, 4f * unit, pinDotPaint)
                    }
                    canvas.drawCircle(cx, cy, 26f * unit, markerGlowPaint)
                    canvas.drawCircle(cx, cy, 12f * unit, markerOuterPaint)
                    canvas.drawCircle(cx, cy, 7.5f * unit, markerInnerPaint)
                    canvas.restore()
                    projectAnchor = { anchorProgress ->
                        val ps = timeline.sampleAt(anchorProgress)
                        (cx + (assets.toMapX(ps.longitude) - markerX) * scale) to
                            (cy + (assets.toMapY(ps.latitude) - markerY) * scale)
                    }
                } else if (tBmp != null && fBuf != null && yBuf != null) {
                    val zScale = 0.14f * (zExaggeration / 1.35f).coerceIn(0.85f, 1.25f)
                    val followDist = 350f - maxPhotoIntensity * 80f
                    val horizonRatio = 0.08f
                    val fovScaleRatio = 1.04f
                    val camX = markerX - cos(heading) * followDist
                    val camY = markerY - sin(heading) * followDist
                    val camGround = assets.sampleElevationAtMapXY(camX, camY)
                    val camZ = max(markerEle * zScale + followDist * 0.585f, camGround * zScale + 65f)
                    assets.renderTerrainFrame(
                        outBitmap = tBmp,
                        frameBuf = fBuf,
                        yBuffer = yBuf,
                        camX = camX,
                        camY = camY,
                        camZ = camZ,
                        headingRad = heading,
                        horizonRatio = horizonRatio,
                        fovScale = tBmp.width * fovScaleRatio,
                        zScale = zScale,
                    )
                    destRect.set(0f, 0f, w, h)
                    canvas.drawBitmap(tBmp, null, destRect, terrainFilterPaint)

                    canvas.save()
                    if (showStats) canvas.clipRect(0f, 0f, w, statsRect.top - 4f)
                    shadowPath.rewind(); remPath.rewind(); donePath.rewind()
                    var startedAll = false
                    var startedDone = false
                    puigRoutePts.forEachIndexed { idx, (mx, my, ele) ->
                        val p = assets.projectToScreen(
                            mx = mx, my = my, eleM = ele + 2f,
                            camX = camX, camY = camY, camZ = camZ,
                            headingRad = heading, horizonRatio = horizonRatio,
                            fovScaleRatio = fovScaleRatio, zScale = zScale,
                            bufW = tBmp.width, bufH = tBmp.height,
                            screenW = w, screenH = h,
                        )
                        if (p == null) { startedAll = false; startedDone = false }
                        else {
                            if (!startedAll) { shadowPath.moveTo(p.first, p.second); remPath.moveTo(p.first, p.second); startedAll = true }
                            else { shadowPath.lineTo(p.first, p.second); remPath.lineTo(p.first, p.second) }
                            if (idx <= splitIdx) {
                                if (!startedDone) { donePath.moveTo(p.first, p.second); startedDone = true }
                                else { donePath.lineTo(p.first, p.second) }
                            }
                        }
                    }
                    val mp = assets.projectToScreen(
                        mx = markerX, my = markerY, eleM = markerEle + 2f,
                        camX = camX, camY = camY, camZ = camZ,
                        headingRad = heading, horizonRatio = horizonRatio,
                        fovScaleRatio = fovScaleRatio, zScale = zScale,
                        bufW = tBmp.width, bufH = tBmp.height,
                        screenW = w, screenH = h,
                    )
                    if (mp != null && startedDone) donePath.lineTo(mp.first, mp.second)

                    canvas.drawPath(shadowPath, shadowPaint)
                    canvas.drawPath(remPath, remainingPaint)
                    canvas.drawPath(donePath, doneGlowPaint)
                    canvas.drawPath(donePath, doneLinePaint)

                    scheduledPhotos.forEach { sp ->
                        val ps = timeline.sampleAt(sp.anchorProgress)
                        val anchor = assets.projectToScreen(
                            mx = assets.toMapX(ps.longitude),
                            my = assets.toMapY(ps.latitude),
                            eleM = assets.sampleElevationMeters(ps.latitude, ps.longitude) + 2f,
                            camX = camX, camY = camY, camZ = camZ,
                            headingRad = heading, horizonRatio = horizonRatio,
                            fovScaleRatio = fovScaleRatio, zScale = zScale,
                            bufW = tBmp.width, bufH = tBmp.height,
                            screenW = w, screenH = h,
                        ) ?: return@forEach
                        canvas.drawCircle(anchor.first, anchor.second, 6.5f * unit, pinRingPaint)
                        canvas.drawCircle(anchor.first, anchor.second, 4f * unit, pinDotPaint)
                    }

                    if (mp != null) {
                        canvas.drawCircle(mp.first, mp.second, 26f * unit, markerGlowPaint)
                        canvas.drawCircle(mp.first, mp.second, 12f * unit, markerOuterPaint)
                        canvas.drawCircle(mp.first, mp.second, 7.5f * unit, markerInnerPaint)
                    }
                    canvas.restore()
                    projectAnchor = { anchorProgress ->
                        val ps = timeline.sampleAt(anchorProgress)
                        assets.projectToScreen(
                            mx = assets.toMapX(ps.longitude),
                            my = assets.toMapY(ps.latitude),
                            eleM = assets.sampleElevationMeters(ps.latitude, ps.longitude) + 2f,
                            camX = camX, camY = camY, camZ = camZ,
                            headingRad = heading, horizonRatio = horizonRatio,
                            fovScaleRatio = fovScaleRatio, zScale = zScale,
                            bufW = tBmp.width, bufH = tBmp.height,
                            screenW = w, screenH = h,
                        )
                    }
                }
            } else {
                if (backgroundSnapshot != null && !backgroundSnapshot.isRecycled) {
                    val srcRatio = backgroundSnapshot.width.toFloat() / backgroundSnapshot.height.coerceAtLeast(1)
                    val dstRatio = w / h
                    if (srcRatio > dstRatio) {
                        val drawW = h * srcRatio
                        destRect.set((w - drawW) * 0.5f, 0f, (w + drawW) * 0.5f, h)
                    } else {
                        val drawH = w / srcRatio
                        destRect.set(0f, (h - drawH) * 0.5f, w, (h + drawH) * 0.5f)
                    }
                    canvas.drawBitmap(backgroundSnapshot, null, destRect, terrainFilterPaint)
                    canvas.drawRect(0f, 0f, w, h, snapshotDimPaint)
                } else {
                    canvas.drawRect(0f, 0f, w, h, bgPaint)
                }

                // Vista siempre arriba (heading-up): el mapa gira y se mueve bajo el punto activo.
                val exactIdx = (sample.pointIndex).coerceIn(0, (smoothHeadings.size - 1).coerceAtLeast(0))
                val nextIdx = (exactIdx + 1).coerceAtMost((smoothHeadings.size - 1).coerceAtLeast(0))
                val d0 = if (timeline.cumulativeDistancesMeters.isNotEmpty()) {
                    timeline.cumulativeDistancesMeters[exactIdx.coerceIn(0, timeline.cumulativeDistancesMeters.lastIndex)]
                } else 0.0
                val d1 = if (timeline.cumulativeDistancesMeters.isNotEmpty()) {
                    timeline.cumulativeDistancesMeters[nextIdx.coerceIn(0, timeline.cumulativeDistancesMeters.lastIndex)]
                } else 0.0
                val frac = if (d1 - d0 > 1e-6) ((sample.distanceMeters - d0) / (d1 - d0)).toFloat().coerceIn(0f, 1f) else 0f
                val yaw = if (smoothHeadings.isNotEmpty()) {
                    lerpAngle(smoothHeadings[exactIdx], smoothHeadings[nextIdx], frac)
                } else {
                    0f
                }
                val pitch = 0.72f
                val focusX = markerPt.x
                val focusY = markerPt.y
                val focusZ = markerPt.z * 0.45f
                val cx = w * 0.5f
                val cy = if (showStats) h * 0.40f else h * 0.50f
                val scale = min(w, h) * 0.88f * focusZoom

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

                canvas.save()
                if (showStats) canvas.clipRect(0f, 0f, w, statsRect.top - 4f)
                // Rejilla topográfica
                for (i in 0..8) {
                    val t = -0.68f + (1.36f * i / 8f)
                    val (ax, ay) = proj(t, -0.68f, 0f); val (bx, by) = proj(t, 0.68f, 0f)
                    canvas.drawLine(ax, ay, bx, by, gridPaint)
                    val (cx0, cy0) = proj(-0.68f, t, 0f); val (dx, dy) = proj(0.68f, t, 0f)
                    canvas.drawLine(cx0, cy0, dx, dy, gridPaint)
                }

                if (geoPoints.size >= 2) {
                    shadowPath.rewind()
                    remPath.rewind()
                    donePath.rewind()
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
                    scheduledPhotos.forEach { sp ->
                        val pt = pointAtProgress(sp.anchorProgress)
                        val (px, py) = proj(pt.x, pt.y, pt.z)
                        canvas.drawCircle(px, py, 6.5f * unit, pinRingPaint)
                        canvas.drawCircle(px, py, 4f * unit, pinDotPaint)
                    }

                    // Marcador principal con halo
                    canvas.drawLine(mgx, mgy, mx, my, markerPinPaint)
                    canvas.drawCircle(mx, my, 26f * unit, markerGlowPaint)
                    canvas.drawCircle(mx, my, 12f * unit, markerOuterPaint)
                    canvas.drawCircle(mx, my, 7.5f * unit, markerInnerPaint)
                }
                canvas.restore()
                projectAnchor = { anchorProgress ->
                    val anchorPt = pointAtProgress(anchorProgress)
                    proj(anchorPt.x, anchorPt.y, anchorPt.z)
                }
            }

            // Tarjeta de cabecera
            canvas.drawText(routeTitle, pad, pad + 32f * unit, titlePaint)
            canvas.drawText(routeSubtitle, pad, pad + 60f * unit, subtitlePaint)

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

                    val eased = 1f - (1f - intensity) * (1f - intensity)
                    val animScale = 0.82f + eased * 0.18f
                    val alphaInt = (eased * 255f).toInt().coerceIn(0, 255)

                    val ratio = bmp.height.toFloat() / bmp.width.coerceAtLeast(1)
                    val baseH = (slotMaxW * ratio).coerceIn(112f * unit, 210f * unit) + 28f * unit
                    val cardW = slotMaxW * animScale
                    val cardH = baseH * animScale
                    val centerX = rowStartX + idx * (slotMaxW + gap) + slotMaxW * 0.5f
                    val centerY = cardTopBase + baseH * 0.5f
                    cardRect.set(centerX - cardW * 0.5f, centerY - cardH * 0.5f, centerX + cardW * 0.5f, centerY + cardH * 0.5f)

                    val anchorScreen = projectAnchor?.invoke(sp.anchorProgress)
                    if (anchorScreen != null) {
                        val (ax, ay) = anchorScreen
                        tetherPaint.alpha = (alphaInt * 0.85f).toInt()
                        canvas.drawLine(ax, ay, cardRect.centerX(), cardRect.bottom, tetherPaint)
                        photoDotRingPaint.alpha = alphaInt
                        photoDotCorePaint.alpha = alphaInt
                        canvas.drawCircle(ax, ay, 8f * unit, photoDotRingPaint)
                        canvas.drawCircle(ax, ay, 4.8f * unit, photoDotCorePaint)
                    }

                    cardBgPaint.alpha = (alphaInt * 0.9f).toInt()
                    cardBorderPaint.alpha = alphaInt
                    canvas.drawRoundRect(cardRect, 18f * unit, 18f * unit, cardBgPaint)

                    val imgPad = 6f * unit
                    imgRect.set(cardRect.left + imgPad, cardRect.top + imgPad, cardRect.right - imgPad, cardRect.bottom - 26f * unit)
                    photoImgPaint.alpha = alphaInt
                    canvas.save()
                    clipPath.rewind()
                    clipPath.addRoundRect(imgRect, 12f * unit, 12f * unit, Path.Direction.CW)
                    canvas.clipPath(clipPath)
                    canvas.drawBitmap(bmp, null, imgRect, photoImgPaint)
                    canvas.restore()

                    canvas.drawRoundRect(cardRect, 18f * unit, 18f * unit, cardBorderPaint)
                    captionPaint.alpha = alphaInt
                    canvas.drawText(sp.photo.label.take(18), cardRect.left + 10f * unit, cardRect.bottom - 8f * unit, captionPaint)
                }
                cardBgPaint.alpha = 225
                cardBorderPaint.alpha = 215
            }

            // Panel inferior de estadísticas en vivo
            if (showStats) {
                canvas.drawRoundRect(statsRect, 24f * unit, 24f * unit, cardBgPaint)
                canvas.drawRoundRect(statsRect, 24f * unit, 24f * unit, cardBorderPaint)

                val cols = 4
                val colW = statsRect.width() / cols
                val vals = arrayOf(
                    RouteStatsCalculator.formatDistance(sample.distanceMeters),
                    RouteStatsCalculator.formatElevation(sample.elevationMeters),
                    RouteStatsCalculator.formatElevation(sample.cumulativeGainMeters),
                    RouteStatsCalculator.formatDuration(sample.elapsedTimeMillis),
                )
                for (i in 0 until cols) {
                    val tx = statsRect.left + 20f * unit + i * colW
                    canvas.drawText(statLabels[i], tx, statsRect.top + 42f * unit, labelPaint)
                    canvas.drawText(vals[i], tx, statsRect.top + 78f * unit, valuePaint)
                }

                if (profileSamples.size >= 2) {
                    val pw = profileRight - profileLeft
                    val ph = profileBottom - profileTop
                    canvas.drawLine(profileLeft, profileTop, profileRight, profileTop, profileGridPaint)
                    canvas.drawLine(profileLeft, profileBottom, profileRight, profileBottom, profileGridPaint)

                    val clampedProgress = progress.coerceIn(0f, 1f)
                    val lastDoneIdx = (clampedProgress * (profileSamples.size - 1)).toInt()
                    profileFullPath.rewind()
                    profileDonePath.rewind()
                    profileFillPath.rewind()
                    profileFillPath.moveTo(profileLeft, profileBottom)

                    for (i in profileSamples.indices) {
                        val px = profileLeft + pw * (i.toFloat() / (profileSamples.size - 1))
                        val py = profileBottom - (((profileSamples[i] - profileMinEle) / profileEleSpan).toFloat().coerceIn(0f, 1f)) * ph
                        if (i == 0) {
                            profileFullPath.moveTo(px, py)
                            profileDonePath.moveTo(px, py)
                        } else {
                            profileFullPath.lineTo(px, py)
                            if (i <= lastDoneIdx) profileDonePath.lineTo(px, py)
                        }
                        if (i <= lastDoneIdx) profileFillPath.lineTo(px, py)
                    }
                    val curEle = sample.elevationMeters ?: profileMinEle
                    val curPx = profileLeft + pw * clampedProgress
                    val curPy = profileBottom - (((curEle - profileMinEle) / profileEleSpan).toFloat().coerceIn(0f, 1f)) * ph
                    profileDonePath.lineTo(curPx, curPy)
                    profileFillPath.lineTo(curPx, curPy)
                    profileFillPath.lineTo(curPx, profileBottom)
                    profileFillPath.close()

                    canvas.drawPath(profileFillPath, profileFillPaint)
                    canvas.drawPath(profileFullPath, profileLineBgPaint)
                    canvas.drawPath(profileDonePath, profileLineDonePaint)
                    canvas.drawCircle(curPx, curPy, 10f * unit, markerGlowPaint)
                    canvas.drawCircle(curPx, curPy, 5.5f * unit, markerOuterPaint)
                    canvas.drawText("${profileMaxEle.toInt()} m", profileLeft, profileTop - 5f * unit, profileSmallLabelPaint)
                    canvas.drawText("${profileMinEle.toInt()} m", profileLeft, profileBottom + 15f * unit, profileSmallLabelPaint)
                } else {
                    canvas.drawLine(barLeft, barY, barRight, barY, barBgPaint)
                    canvas.drawLine(barLeft, barY, barLeft + (barRight - barLeft) * progress.coerceIn(0f, 1f), barY, barFgPaint)
                }
            }
        }
    }
}
