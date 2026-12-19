package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.math.abs

/**
 * Lee metadatos EXIF (GPS y fecha/hora) de fotos elegidas con el selector de Android,
 * guarda una copia redimensionada en almacenamiento privado y las ubica sobre el GPX.
 *
 * Reglas:
 * 1. GPS válido -> punto más cercano del GPX (si está a > 250 m, marca advertencia de fuera del recorrido).
 * 2. Sin GPS pero con hora válida -> interpola posición por timestamp dentro del GPX.
 * 3. Sin GPS ni hora válida -> marca como PENDING_MANUAL (NO inventa ubicación sin confirmación).
 */
object PhotoExifManager {
    private const val MAX_DIMENSION_PX = 1440
    private const val JPEG_QUALITY = 84
    const val OUTSIDE_ROUTE_THRESHOLD_METERS = 250.0

    data class PhotoImportResult(
        val photos: List<RoutePhoto>,
        val matchedByGps: Int,
        val matchedByTime: Int,
        val pendingManual: Int,
        val outsideRouteWarnings: Int,
    )

    fun importPhotos(
        context: Context,
        uris: List<Uri>,
        route: ImportedRoute,
        timeline: FlyoverTimeline,
    ): PhotoImportResult {
        val photosDir = File(context.filesDir, "photos/${route.activityId}").apply { mkdirs() }
        val imported = mutableListOf<RoutePhoto>()
        var gpsCount = 0
        var timeCount = 0
        var pendingCount = 0
        var outsideCount = 0

        for (uri in uris) {
            try {
                val photoId = UUID.randomUUID().toString()
                val label = queryDisplayName(context, uri)?.substringBeforeLast('.')
                    ?.takeIf { it.isNotBlank() } ?: "Foto ${imported.size + 1}"

                var lat: Double? = null
                var lon: Double? = null
                var takenAt: Long? = null
                var orientation = ExifInterface.ORIENTATION_NORMAL

                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val exif = ExifInterface(stream)
                    val latLng = FloatArray(2)
                    if (exif.getLatLong(latLng)) {
                        lat = latLng[0].toDouble()
                        lon = latLng[1].toDouble()
                    }
                    val dateRaw = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                        ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
                    if (!dateRaw.isNullOrBlank()) {
                        takenAt = parseExifDateTime(dateRaw)
                    }
                    orientation = exif.getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL,
                    )
                }

                val placement = matchToRoute(lat, lon, takenAt, timeline)
                when (placement.source) {
                    PhotoSource.EXIF_GPS -> gpsCount++
                    PhotoSource.EXIF_TIME -> timeCount++
                    PhotoSource.PENDING_MANUAL, PhotoSource.MANUAL -> pendingCount++
                }
                if (placement.isOutsideRoute) outsideCount++

                val outFile = File(photosDir, "$photoId.jpg")
                if (!saveResizedJpeg(context, uri, outFile, orientation)) continue

                imported.add(
                    RoutePhoto(
                        id = photoId,
                        activityId = route.activityId,
                        filePath = outFile.absolutePath,
                        label = label,
                        latitude = lat,
                        longitude = lon,
                        takenAtMillis = takenAt,
                        routeProgress = placement.progress,
                        source = placement.source,
                        manualOverride = false,
                        distanceFromRouteMeters = placement.distanceFromRouteMeters,
                        isOutsideRoute = placement.isOutsideRoute,
                    ),
                )
            } catch (_: Exception) {
                // Continuamos importando el resto si una foto falla.
            }
        }

        return PhotoImportResult(
            photos = imported,
            matchedByGps = gpsCount,
            matchedByTime = timeCount,
            pendingManual = pendingCount,
            outsideRouteWarnings = outsideCount,
        )
    }

    data class PlacementMatch(
        val progress: Float?,
        val source: PhotoSource,
        val distanceFromRouteMeters: Double? = null,
        val isOutsideRoute: Boolean = false,
    )

    fun matchToRoute(
        lat: Double?,
        lon: Double?,
        takenAtMillis: Long?,
        timeline: FlyoverTimeline,
    ): PlacementMatch {
        val pts = timeline.points
        if (pts.size < 2 || timeline.totalDistanceMeters <= 0.0) {
            return PlacementMatch(progress = null, source = PhotoSource.PENDING_MANUAL)
        }

        // 1. GPS EXIF -> punto más cercano del GPX (si está fuera > 250 m, avisa)
        if (lat != null && lon != null && lat.isFinite() && lon.isFinite()) {
            var bestIdx = 0
            var bestDist = Double.MAX_VALUE
            for (i in pts.indices) {
                val d = GpxCleaner.haversineMeters(lat, lon, pts[i].latitude, pts[i].longitude)
                if (d < bestDist) {
                    bestDist = d
                    bestIdx = i
                }
            }
            val progress = (timeline.cumulativeDistancesMeters[bestIdx] / timeline.totalDistanceMeters)
                .toFloat().coerceIn(0f, 1f)
            return PlacementMatch(
                progress = progress,
                source = PhotoSource.EXIF_GPS,
                distanceFromRouteMeters = bestDist,
                isOutsideRoute = bestDist > OUTSIDE_ROUTE_THRESHOLD_METERS,
            )
        }

        // 2. Sin GPS pero con timestamp válido -> interpolar exactamente sobre el GPX
        if (takenAtMillis != null && timeline.hasTimeData) {
            val firstEpoch = pts.firstOrNull { it.timeEpochMillis != null }?.timeEpochMillis
            val lastEpoch = pts.lastOrNull { it.timeEpochMillis != null }?.timeEpochMillis
            if (firstEpoch != null && lastEpoch != null && lastEpoch > firstEpoch) {
                val margin = 2L * 3600L * 1000L // tolerancia de zona horaria
                if (takenAtMillis in (firstEpoch - margin)..(lastEpoch + margin)) {
                    // Buscar intervalo exacto para interpolar linealmente
                    val clampedTime = takenAtMillis.coerceIn(firstEpoch, lastEpoch)
                    var prevIdx = -1
                    for (i in pts.indices) {
                        val t = pts[i].timeEpochMillis ?: continue
                        if (t >= clampedTime) {
                            if (prevIdx >= 0) {
                                val t0 = pts[prevIdx].timeEpochMillis ?: t
                                val dt = (t - t0).coerceAtLeast(1L)
                                val frac = ((clampedTime - t0).toDouble() / dt.toDouble()).coerceIn(0.0, 1.0)
                                val d0 = timeline.cumulativeDistancesMeters[prevIdx]
                                val d1 = timeline.cumulativeDistancesMeters[i]
                                val dist = d0 + (d1 - d0) * frac
                                val progress = (dist / timeline.totalDistanceMeters).toFloat().coerceIn(0f, 1f)
                                return PlacementMatch(progress = progress, source = PhotoSource.EXIF_TIME)
                            } else {
                                val progress = (timeline.cumulativeDistancesMeters[i] / timeline.totalDistanceMeters)
                                    .toFloat().coerceIn(0f, 1f)
                                return PlacementMatch(progress = progress, source = PhotoSource.EXIF_TIME)
                            }
                        }
                        prevIdx = i
                    }
                    // Fallback al timestamp más cercano dentro del margen
                    var bestIdx = 0
                    var bestDiff = Long.MAX_VALUE
                    for (i in pts.indices) {
                        val t = pts[i].timeEpochMillis ?: continue
                        val diff = abs(t - clampedTime)
                        if (diff < bestDiff) {
                            bestDiff = diff
                            bestIdx = i
                        }
                    }
                    val progress = (timeline.cumulativeDistancesMeters[bestIdx] / timeline.totalDistanceMeters)
                        .toFloat().coerceIn(0f, 1f)
                    return PlacementMatch(progress = progress, source = PhotoSource.EXIF_TIME)
                }
            }
        }

        // 3. Sin GPS ni hora válida -> NO inventar ubicación; solicitar confirmación manual
        return PlacementMatch(
            progress = null,
            source = PhotoSource.PENDING_MANUAL,
        )
    }

    private fun saveResizedJpeg(
        context: Context,
        uri: Uri,
        outFile: File,
        exifOrientation: Int,
    ): Boolean {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, boundsOpts)
        } ?: return false
        val srcW = boundsOpts.outWidth
        val srcH = boundsOpts.outHeight
        if (srcW <= 0 || srcH <= 0) return false

        var sampleSize = 1
        while (srcW / sampleSize > MAX_DIMENSION_PX * 2 || srcH / sampleSize > MAX_DIMENSION_PX * 2) {
            sampleSize *= 2
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sampleSize })
        } ?: return false

        val matrix = Matrix()
        val longest = maxOf(decoded.width, decoded.height)
        if (longest > MAX_DIMENSION_PX) {
            val scale = MAX_DIMENSION_PX.toFloat() / longest.toFloat()
            matrix.postScale(scale, scale)
        }
        when (exifOrientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        }

        val transformed = try {
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        } catch (_: OutOfMemoryError) {
            decoded
        }
        if (transformed !== decoded) decoded.recycle()

        return FileOutputStream(outFile).use { fos ->
            val ok = transformed.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, fos)
            transformed.recycle()
            ok
        }
    }

    private fun parseExifDateTime(raw: String): Long? {
        return try {
            val sdf = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply {
                isLenient = false
                timeZone = TimeZone.getDefault()
            }
            sdf.parse(raw.trim())?.time
        } catch (_: Exception) {
            null
        }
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
