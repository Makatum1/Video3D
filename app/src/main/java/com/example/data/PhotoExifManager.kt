package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos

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
    private const val TAG = "PhotoExifManager"
    private const val MAX_DIMENSION_PX = 1440
    private const val JPEG_QUALITY = 84
    private const val METERS_PER_DEGREE = 111_320.0
    private const val LOOP_DISAMBIGUATION_DISTANCE_METERS = 50.0
    private const val TAG_OFFSET_TIME_ORIGINAL = "OffsetTimeOriginal"
    private const val TAG_OFFSET_TIME = "OffsetTime"
    const val OUTSIDE_ROUTE_THRESHOLD_METERS = 250.0

    data class PhotoImportResult(
        val photos: List<RoutePhoto>,
        val matchedByGps: Int,
        val matchedByTime: Int,
        val pendingManual: Int,
        val outsideRouteWarnings: Int,
        val assumedTimeZoneWarnings: Int = 0,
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
        var assumedTzCount = 0

        for (uri in uris) {
            try {
                val photoId = UUID.randomUUID().toString()
                val label = queryDisplayName(context, uri)?.substringBeforeLast('.')
                    ?.takeIf { it.isNotBlank() } ?: "Foto ${imported.size + 1}"

                var lat: Double? = null
                var lon: Double? = null
                var takenAt: Long? = null
                var assumedDeviceTimeZone = false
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
                    val offsetRaw = exif.getAttribute(TAG_OFFSET_TIME_ORIGINAL)
                        ?: exif.getAttribute(TAG_OFFSET_TIME)
                    if (!dateRaw.isNullOrBlank()) {
                        val parsed = parseExifDateTime(dateRaw, offsetRaw)
                        takenAt = parsed.epochMillis
                        assumedDeviceTimeZone = parsed.assumedDeviceTimeZone
                        if (assumedDeviceTimeZone) {
                            Log.w(TAG, "Foto sin OffsetTimeOriginal; se asume zona horaria del dispositivo: $label")
                        }
                    }
                    orientation = exif.getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL,
                    )
                }

                val outFile = File(photosDir, "$photoId.jpg")
                if (!saveResizedJpeg(context, uri, outFile, orientation)) {
                    runCatching { outFile.delete() }
                    continue
                }

                val placement = matchToRoute(
                    lat = lat,
                    lon = lon,
                    takenAtMillis = takenAt,
                    timeline = timeline,
                    cleanedPoints = route.cleanedPoints,
                )
                // Contabilizar únicamente tras guardar correctamente la imagen en disco.
                when (placement.source) {
                    PhotoSource.EXIF_GPS -> gpsCount++
                    PhotoSource.EXIF_TIME -> timeCount++
                    PhotoSource.PENDING_MANUAL, PhotoSource.MANUAL -> pendingCount++
                }
                if (placement.isOutsideRoute) outsideCount++
                if (assumedDeviceTimeZone && (placement.source == PhotoSource.EXIF_TIME || (placement.source == PhotoSource.EXIF_GPS && lat != null))) {
                    assumedTzCount++
                }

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
            assumedTimeZoneWarnings = assumedTzCount,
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
        cleanedPoints: List<GpxPoint>? = null,
    ): PlacementMatch {
        val useCleaned = cleanedPoints != null && cleanedPoints.size >= 2
        val pts = if (useCleaned) cleanedPoints else timeline.points
        if (pts.size < 2) {
            return PlacementMatch(progress = null, source = PhotoSource.PENDING_MANUAL)
        }

        val cumDist = if (useCleaned) buildCumulativeDistances(pts) else timeline.cumulativeDistancesMeters
        val totalDist = cumDist.lastOrNull() ?: 0.0
        if (totalDist <= 0.0) {
            return PlacementMatch(progress = null, source = PhotoSource.PENDING_MANUAL)
        }

        // 1. GPS EXIF -> proyección sobre el segmento más cercano de cleanedPoints
        //    (si hay timestamp y el recorrido pasa dos veces cerca, desambigua por hora).
        if (lat != null && lon != null && lat.isFinite() && lon.isFinite()) {
            data class SegmentCandidate(
                val distMeters: Double,
                val progress: Float,
                val estimatedTimeMs: Long?,
            )

            val candidates = if (takenAtMillis != null) ArrayList<SegmentCandidate>(pts.size - 1) else null
            var minDist = Double.MAX_VALUE
            var bestCandidate: SegmentCandidate? = null

            for (i in 0 until pts.lastIndex) {
                val p0 = pts[i]
                val p1 = pts[i + 1]
                val midLatRad = Math.toRadians((p0.latitude + p1.latitude) * 0.5)
                val cosLat = cos(midLatRad).coerceAtLeast(1e-6)
                val ax = (p0.longitude - lon) * METERS_PER_DEGREE * cosLat
                val ay = (p0.latitude - lat) * METERS_PER_DEGREE
                val bx = (p1.longitude - lon) * METERS_PER_DEGREE * cosLat
                val by = (p1.latitude - lat) * METERS_PER_DEGREE
                val dx = bx - ax
                val dy = by - ay
                val segLenSq = dx * dx + dy * dy
                val t = if (segLenSq > 1e-12) (-(ax * dx + ay * dy) / segLenSq).coerceIn(0.0, 1.0) else 0.0

                val projLat = p0.latitude + (p1.latitude - p0.latitude) * t
                val projLon = p0.longitude + (p1.longitude - p0.longitude) * t
                val d = GpxCleaner.haversineMeters(lat, lon, projLat, projLon)
                val projDist = cumDist[i] + t * (cumDist[i + 1] - cumDist[i])
                val progress = (projDist / totalDist).toFloat().coerceIn(0f, 1f)

                val estTime = if (p0.timeEpochMillis != null && p1.timeEpochMillis != null) {
                    (p0.timeEpochMillis + (p1.timeEpochMillis - p0.timeEpochMillis) * t).toLong()
                } else {
                    p0.timeEpochMillis ?: p1.timeEpochMillis
                }

                if (candidates != null) {
                    val candidate = SegmentCandidate(d, progress, estTime)
                    candidates.add(candidate)
                    if (d < minDist) {
                        minDist = d
                        bestCandidate = candidate
                    }
                } else if (d < minDist) {
                    minDist = d
                    bestCandidate = SegmentCandidate(d, progress, estTime)
                }
            }

            val chosen = if (takenAtMillis != null && bestCandidate != null && candidates != null) {
                val threshold = if (minDist <= OUTSIDE_ROUTE_THRESHOLD_METERS) {
                    minOf(minDist + LOOP_DISAMBIGUATION_DISTANCE_METERS, OUTSIDE_ROUTE_THRESHOLD_METERS)
                } else {
                    minDist + LOOP_DISAMBIGUATION_DISTANCE_METERS
                }
                candidates
                    .filter { it.distMeters <= threshold && it.estimatedTimeMs != null }
                    .minByOrNull { abs((it.estimatedTimeMs ?: 0L) - takenAtMillis) }
                    ?: bestCandidate
            } else {
                bestCandidate
            } ?: return PlacementMatch(progress = null, source = PhotoSource.PENDING_MANUAL)

            return PlacementMatch(
                progress = chosen.progress,
                source = PhotoSource.EXIF_GPS,
                distanceFromRouteMeters = chosen.distMeters,
                isOutsideRoute = chosen.distMeters > OUTSIDE_ROUTE_THRESHOLD_METERS,
            )
        }

        // 2. Sin GPS pero con timestamp válido -> interpolar exactamente sobre el GPX
        val hasTime = if (useCleaned) pts.any { it.timeEpochMillis != null } else timeline.hasTimeData
        if (takenAtMillis != null && hasTime) {
            val firstEpoch = pts.firstOrNull { it.timeEpochMillis != null }?.timeEpochMillis
            val lastEpoch = pts.lastOrNull { it.timeEpochMillis != null }?.timeEpochMillis
            if (firstEpoch != null && lastEpoch != null && lastEpoch > firstEpoch) {
                val margin = 2L * 3600L * 1000L // tolerancia de zona horaria
                if (takenAtMillis in (firstEpoch - margin)..(lastEpoch + margin)) {
                    val isOutsideTimeRange = takenAtMillis < firstEpoch || takenAtMillis > lastEpoch
                    val clampedTime = takenAtMillis.coerceIn(firstEpoch, lastEpoch)
                    var prevIdx = -1
                    for (i in pts.indices) {
                        val t = pts[i].timeEpochMillis ?: continue
                        if (t >= clampedTime) {
                            val progress = if (prevIdx >= 0) {
                                val t0 = pts[prevIdx].timeEpochMillis ?: t
                                val dt = (t - t0).coerceAtLeast(1L)
                                val frac = ((clampedTime - t0).toDouble() / dt.toDouble()).coerceIn(0.0, 1.0)
                                val d0 = cumDist[prevIdx]
                                val d1 = cumDist[i]
                                ((d0 + (d1 - d0) * frac) / totalDist).toFloat().coerceIn(0f, 1f)
                            } else {
                                (cumDist[i] / totalDist).toFloat().coerceIn(0f, 1f)
                            }
                            return PlacementMatch(
                                progress = progress,
                                source = PhotoSource.EXIF_TIME,
                                isOutsideRoute = isOutsideTimeRange,
                            )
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
                    val progress = (cumDist[bestIdx] / totalDist).toFloat().coerceIn(0f, 1f)
                    return PlacementMatch(
                        progress = progress,
                        source = PhotoSource.EXIF_TIME,
                        isOutsideRoute = isOutsideTimeRange,
                    )
                }
            }
        }

        // 3. Sin GPS ni hora válida -> NO inventar ubicación; solicitar confirmación manual
        return PlacementMatch(
            progress = null,
            source = PhotoSource.PENDING_MANUAL,
        )
    }

    private fun buildCumulativeDistances(points: List<GpxPoint>): DoubleArray {
        val cumDist = DoubleArray(points.size)
        var acc = 0.0
        for (i in 1 until points.size) {
            acc += GpxCleaner.haversineMeters(
                points[i - 1].latitude, points[i - 1].longitude,
                points[i].latitude, points[i].longitude,
            )
            cumDist[i] = acc
        }
        return cumDist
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
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
        }

        val transformed = try {
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        } catch (_: OutOfMemoryError) {
            decoded
        }
        if (transformed !== decoded) decoded.recycle()

        return try {
            FileOutputStream(outFile).use { fos ->
                transformed.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, fos)
            }
        } finally {
            transformed.recycle()
        }
    }

    private data class ParsedExifTime(
        val epochMillis: Long?,
        val assumedDeviceTimeZone: Boolean,
    )

    private fun parseExifDateTime(raw: String, offsetRaw: String?): ParsedExifTime {
        val parsedTz = parseExifOffsetTimeZone(offsetRaw)
        val assumedDeviceTz = parsedTz == null
        return try {
            val sdf = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply {
                isLenient = false
                timeZone = parsedTz ?: TimeZone.getDefault()
            }
            ParsedExifTime(
                epochMillis = sdf.parse(raw.trim())?.time,
                assumedDeviceTimeZone = assumedDeviceTz,
            )
        } catch (_: Exception) {
            ParsedExifTime(epochMillis = null, assumedDeviceTimeZone = false)
        }
    }

    private fun parseExifOffsetTimeZone(offsetRaw: String?): TimeZone? {
        val cleaned = offsetRaw?.trim().orEmpty()
        if (cleaned.isEmpty()) return null
        if (cleaned.equals("Z", ignoreCase = true)) return TimeZone.getTimeZone("GMT")
        val normalized = when {
            Regex("^[+-]\\d{2}:\\d{2}$").matches(cleaned) -> "GMT$cleaned"
            Regex("^[+-]\\d{4}$").matches(cleaned) -> "GMT${cleaned.substring(0, 3)}:${cleaned.substring(3, 5)}"
            else -> return null
        }
        return TimeZone.getTimeZone(normalized)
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
