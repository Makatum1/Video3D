package com.example.data

import java.util.Locale
import kotlin.math.roundToInt

/**
 * Calcula estadísticas precisas de la ruta ya limpiada y formatea valores en español.
 */
object RouteStatsCalculator {
    // Umbral de histéresis para evitar sumar micro-ruido altimétrico como desnivel real.
    private const val ELEVATION_HYSTERESIS_METERS = 3.0

    fun calculate(points: List<GpxPoint>): RouteStats {
        var distanceMeters = 0.0
        var movingTimeMillis = 0L
        var elevationGain = 0.0
        var elevationLoss = 0.0
        var maxEle = Double.NEGATIVE_INFINITY
        var minEle = Double.POSITIVE_INFINITY
        var hasElevation = false
        var hasTime = false
        var firstTime: Long? = null
        var lastTime: Long? = null

        var anchorEle: Double? = null

        for (i in points.indices) {
            val pt = points[i]
            val ele = pt.elevationMeters
            if (ele != null) {
                hasElevation = true
                if (ele > maxEle) maxEle = ele
                if (ele < minEle) minEle = ele
                if (anchorEle == null) {
                    anchorEle = ele
                } else {
                    val delta = ele - anchorEle
                    if (delta >= ELEVATION_HYSTERESIS_METERS) {
                        elevationGain += delta
                        anchorEle = ele
                    } else if (delta <= -ELEVATION_HYSTERESIS_METERS) {
                        elevationLoss += -delta
                        anchorEle = ele
                    }
                }
            }

            val time = pt.timeEpochMillis
            if (time != null) {
                hasTime = true
                if (firstTime == null || time < firstTime) firstTime = time
                if (lastTime == null || time > lastTime) lastTime = time
            }

            if (i > 0) {
                val prev = points[i - 1]
                val segDist = GpxCleaner.haversineMeters(
                    prev.latitude, prev.longitude,
                    pt.latitude, pt.longitude,
                )
                distanceMeters += segDist

                val dt = GpxCleaner.timeDeltaMillis(prev, pt)
                if (dt != null && dt > 0L) {
                    val speedKmh = (segDist / (dt / 1000.0)) * 3.6
                    val isPause = dt >= GpxCleaner.PAUSE_GAP_THRESHOLD_MILLIS ||
                        speedKmh < GpxCleaner.PAUSE_SPEED_THRESHOLD_KMH
                    if (!isPause) {
                        movingTimeMillis += dt
                    }
                }
            }
        }

        val totalTimeMillis = if (hasTime && firstTime != null && lastTime != null && lastTime > firstTime) {
            lastTime - firstTime
        } else {
            null
        }

        val effectiveMovingTime = if (hasTime && movingTimeMillis > 0L) movingTimeMillis else null
        val distanceKm = distanceMeters / 1000.0
        val avgSpeedKmh = if (effectiveMovingTime != null && distanceKm > 0.01) {
            distanceKm / (effectiveMovingTime / 3_600_000.0)
        } else {
            null
        }
        val avgPaceMinPerKm = if (effectiveMovingTime != null && distanceKm > 0.05) {
            (effectiveMovingTime / 60_000.0) / distanceKm
        } else {
            null
        }

        return RouteStats(
            distanceMeters = distanceMeters,
            elevationGainMeters = if (hasElevation) elevationGain else null,
            elevationLossMeters = if (hasElevation) elevationLoss else null,
            maxElevationMeters = if (hasElevation && maxEle.isFinite()) maxEle else null,
            minElevationMeters = if (hasElevation && minEle.isFinite()) minEle else null,
            totalTimeMillis = totalTimeMillis,
            movingTimeMillis = effectiveMovingTime,
            averageSpeedKmh = avgSpeedKmh,
            averagePaceMinPerKm = avgPaceMinPerKm,
            hasElevationData = hasElevation,
            hasTimeData = hasTime,
        )
    }

    fun formatDistance(meters: Double): String {
        val km = meters / 1000.0
        return if (km >= 100.0) {
            String.format(Locale("es", "ES"), "%.0f km", km)
        } else {
            String.format(Locale("es", "ES"), "%.2f km", km)
        }
    }

    fun formatElevation(meters: Double?): String {
        if (meters == null) return "—"
        return "${meters.roundToInt()} m"
    }

    fun formatDuration(millis: Long?): String {
        if (millis == null || millis < 0L) return "—"
        val totalSeconds = millis / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%dh %02dm", hours, minutes)
        } else {
            String.format(Locale.US, "%dm %02ds", minutes, seconds)
        }
    }

    fun formatSpeed(kmh: Double?): String {
        if (kmh == null) return "—"
        return String.format(Locale("es", "ES"), "%.1f km/h", kmh)
    }

    fun formatPace(minPerKm: Double?): String {
        if (minPerKm == null || minPerKm > 99.0) return "—"
        val totalSeconds = (minPerKm * 60.0).roundToInt()
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return String.format(Locale.US, "%d:%02d /km", minutes, seconds)
    }
}
