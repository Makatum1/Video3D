package com.example.data

import androidx.compose.runtime.Immutable
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Muestra interpolada de la ruta en un instante normalizado del sobrevuelo (0f..1f).
 */
@Immutable
data class FlyoverSample(
    val progress: Float,
    val pointIndex: Int,
    val latitude: Double,
    val longitude: Double,
    val elevationMeters: Double?,
    val distanceMeters: Double,
    val cumulativeGainMeters: Double?,
    val elapsedTimeMillis: Long?,
    val instantSpeedKmh: Double?,
    val smoothedBearingDeg: Double,
    val gradePercent: Double? = null,
)

/**
 * Precalcula distancias acumuladas, desnivel acumulado, rumbos suavizados y permite
 * interpolación O(log n) en cada fotograma para mantener fluidez en móviles de gama media.
 */
class FlyoverTimeline(
    val points: List<GpxPoint>,
    val cumulativeDistancesMeters: DoubleArray,
    val cumulativeGainMeters: DoubleArray?,
    val elapsedMillis: LongArray?,
    val smoothedBearingsDeg: DoubleArray,
    val totalDistanceMeters: Double,
    val hasElevationData: Boolean,
    val hasTimeData: Boolean,
) {
    /**
     * Devuelve los índices de vértice hasta [progress] para dibujar el tramo ya recorrido.
     */
    fun sampleAt(rawProgress: Float, lookAheadMeters: Double = 280.0): FlyoverSample {
        val progress = rawProgress.coerceIn(0f, 1f)
        if (points.isEmpty()) {
            return FlyoverSample(0f, 0, 0.0, 0.0, null, 0.0, null, null, null, 0.0)
        }
        if (points.size == 1 || totalDistanceMeters <= 0.0) {
            val p = points.first()
            return FlyoverSample(
                progress = progress,
                pointIndex = 0,
                latitude = p.latitude,
                longitude = p.longitude,
                elevationMeters = p.elevationMeters,
                distanceMeters = 0.0,
                cumulativeGainMeters = if (hasElevationData) 0.0 else null,
                elapsedTimeMillis = if (hasTimeData) 0L else null,
                instantSpeedKmh = null,
                smoothedBearingDeg = smoothedBearingsDeg.firstOrNull() ?: 0.0,
            )
        }

        val targetDist = progress.toDouble() * totalDistanceMeters
        val idx = findSegmentIndex(targetDist)
        val nextIdx = (idx + 1).coerceAtMost(points.lastIndex)

        val d0 = cumulativeDistancesMeters[idx]
        val d1 = cumulativeDistancesMeters[nextIdx]
        val segLen = (d1 - d0).coerceAtLeast(1e-6)
        val t = ((targetDist - d0) / segLen).coerceIn(0.0, 1.0)

        val p0 = points[idx]
        val p1 = points[nextIdx]

        val lat = lerp(p0.latitude, p1.latitude, t)
        val lon = lerp(p0.longitude, p1.longitude, t)
        val ele = if (p0.elevationMeters != null && p1.elevationMeters != null) {
            lerp(p0.elevationMeters, p1.elevationMeters, t)
        } else {
            p0.elevationMeters ?: p1.elevationMeters
        }
        val gain = cumulativeGainMeters?.let { lerp(it[idx], it[nextIdx], t) }
        val elapsed = elapsedMillis?.let {
            kotlin.math.round(lerp(it[idx].toDouble(), it[nextIdx].toDouble(), t)).toLong()
        }

        val instantSpeedKmh = if (elapsedMillis != null && nextIdx > idx) {
            val dtMs = elapsedMillis[nextIdx] - elapsedMillis[idx]
            if (dtMs > 500L) {
                val rawSpeed = ((d1 - d0) / (dtMs / 1000.0)) * 3.6
                rawSpeed.takeIf { it.isFinite() && it >= 0.0 && it <= 150.0 }
            } else {
                null
            }
        } else {
            null
        }

        val smoothedBase = lerpAngleDeg(
            smoothedBearingsDeg[idx],
            smoothedBearingsDeg[nextIdx],
            t,
        )
        val bearing = if (lookAheadMeters > 0.0 && totalDistanceMeters > 25.0) {
            bearingLookAhead(targetDist, lat, lon, lookAheadMeters, smoothedBase)
        } else {
            smoothedBase
        }

        val gradePercent = if (hasElevationData && nextIdx > idx && segLen > 2.0) {
            val e0 = p0.elevationMeters
            val e1 = p1.elevationMeters
            if (e0 != null && e1 != null) {
                (((e1 - e0) / segLen) * 100.0).coerceIn(-45.0, 45.0)
            } else {
                null
            }
        } else {
            null
        }

        return FlyoverSample(
            progress = progress,
            pointIndex = idx,
            latitude = lat,
            longitude = lon,
            elevationMeters = ele,
            distanceMeters = targetDist,
            cumulativeGainMeters = gain,
            elapsedTimeMillis = elapsed,
            instantSpeedKmh = instantSpeedKmh,
            smoothedBearingDeg = bearing,
            gradePercent = gradePercent,
        )
    }

    /**
     * Calcula el rumbo mirando [lookAheadMeters] por delante de [currentDist] para evitar
     * bandazos bruscos en curvas en Z, con transición suave hacia el tramo final.
     */
    fun bearingLookAhead(
        currentDist: Double,
        curLat: Double,
        curLon: Double,
        lookAheadMeters: Double = 280.0,
        fallbackBearing: Double = 0.0,
    ): Double {
        if (points.size < 2 || totalDistanceMeters <= 0.0) return fallbackBearing
        val remaining = (totalDistanceMeters - currentDist).coerceAtLeast(0.0)
        if (remaining < 15.0) return fallbackBearing
        val aheadDist = (currentDist + lookAheadMeters).coerceAtMost(totalDistanceMeters)
        val aheadIdx = findSegmentIndex(aheadDist)
        val aheadNext = (aheadIdx + 1).coerceAtMost(points.lastIndex)
        val d0 = cumulativeDistancesMeters[aheadIdx]
        val d1 = cumulativeDistancesMeters[aheadNext]
        val segLen = (d1 - d0).coerceAtLeast(1e-6)
        val t = ((aheadDist - d0) / segLen).coerceIn(0.0, 1.0)
        val aheadLat = lerp(points[aheadIdx].latitude, points[aheadNext].latitude, t)
        val aheadLon = lerp(points[aheadIdx].longitude, points[aheadNext].longitude, t)
        val raw = bearingDeg(curLat, curLon, aheadLat, aheadLon)
        val blend = (remaining / 80.0).coerceIn(0.0, 1.0)
        return lerpAngleDeg(fallbackBearing, raw, blend)
    }

    private fun findSegmentIndex(targetDist: Double): Int {
        var low = 0
        var high = cumulativeDistancesMeters.lastIndex
        while (low < high - 1) {
            val mid = (low + high) ushr 1
            if (cumulativeDistancesMeters[mid] <= targetDist) {
                low = mid
            } else {
                high = mid
            }
        }
        return low
    }

    companion object {
        private const val GAIN_HYSTERESIS_METERS = 3.0

        fun build(route: ImportedRoute): FlyoverTimeline {
            val pts = route.mapPoints
            val n = pts.size
            if (n == 0) {
                return FlyoverTimeline(
                    points = emptyList(),
                    cumulativeDistancesMeters = DoubleArray(0),
                    cumulativeGainMeters = null,
                    elapsedMillis = null,
                    smoothedBearingsDeg = DoubleArray(0),
                    totalDistanceMeters = 0.0,
                    hasElevationData = false,
                    hasTimeData = false,
                )
            }

            val cumDist = DoubleArray(n)
            var totalDist = 0.0
            for (i in 1 until n) {
                totalDist += GpxCleaner.haversineMeters(
                    pts[i - 1].latitude, pts[i - 1].longitude,
                    pts[i].latitude, pts[i].longitude,
                )
                cumDist[i] = totalDist
            }

            val hasEle = route.stats.hasElevationData && pts.any { it.elevationMeters != null }
            val cumGain = if (hasEle) DoubleArray(n) else null
            if (cumGain != null) {
                var gainAcc = 0.0
                var anchorEle: Double? = null
                for (i in 0 until n) {
                    val ele = pts[i].elevationMeters
                    if (ele != null) {
                        if (anchorEle == null) {
                            anchorEle = ele
                        } else {
                            val delta = ele - anchorEle
                            if (delta >= GAIN_HYSTERESIS_METERS) {
                                gainAcc += delta
                                anchorEle = ele
                            } else if (delta <= -GAIN_HYSTERESIS_METERS) {
                                anchorEle = ele
                            }
                        }
                    }
                    cumGain[i] = gainAcc
                }
                val targetGain = route.stats.elevationGainMeters
                if (targetGain != null && targetGain > 0.0 && gainAcc > 0.0) {
                    val scale = targetGain / gainAcc
                    for (i in 0 until n) {
                        cumGain[i] *= scale
                    }
                }
            }

            val firstTime = pts.firstOrNull { it.timeEpochMillis != null }?.timeEpochMillis
            val hasTime = route.stats.hasTimeData && firstTime != null
            val elapsed = if (hasTime && firstTime != null) {
                LongArray(n) { idx ->
                    val t = pts[idx].timeEpochMillis
                    if (t != null && t >= firstTime) t - firstTime else 0L
                }.also { arr ->
                    // Rellenar huecos sin timestamp de forma monótona para evitar saltos en pantalla.
                    for (i in 1 until n) {
                        if (arr[i] < arr[i - 1]) arr[i] = arr[i - 1]
                    }
                }
            } else {
                null
            }

            // Calcular rumbos por tramo y suavizarlos en doble pasada para evitar giros bruscos.
            val rawBearings = DoubleArray(n)
            val lookAhead = 3
            for (i in 0 until n) {
                val a = pts[i]
                val bIdx = (i + lookAhead).coerceAtMost(n - 1)
                val b = if (bIdx > i) pts[bIdx] else pts[(i - lookAhead).coerceAtLeast(0)]
                rawBearings[i] = if (bIdx > i) {
                    bearingDeg(a.latitude, a.longitude, b.latitude, b.longitude)
                } else {
                    bearingDeg(b.latitude, b.longitude, a.latitude, a.longitude)
                }
            }

            val smoothedBearings = smoothAngles(rawBearings, window = 6)

            return FlyoverTimeline(
                points = pts,
                cumulativeDistancesMeters = cumDist,
                cumulativeGainMeters = cumGain,
                elapsedMillis = elapsed,
                smoothedBearingsDeg = smoothedBearings,
                totalDistanceMeters = totalDist,
                hasElevationData = hasEle,
                hasTimeData = hasTime,
            )
        }

        private fun smoothAngles(angles: DoubleArray, window: Int): DoubleArray {
            if (angles.size < 3) return angles.copyOf()
            val pass1 = DoubleArray(angles.size)
            for (i in angles.indices) {
                var sumSin = 0.0
                var sumCos = 0.0
                val start = (i - window).coerceAtLeast(0)
                val end = (i + window).coerceAtMost(angles.lastIndex)
                for (j in start..end) {
                    val rad = Math.toRadians(angles[j])
                    sumSin += sin(rad)
                    sumCos += cos(rad)
                }
                pass1[i] = normalizeDeg(Math.toDegrees(atan2(sumSin, sumCos)))
            }
            return pass1
        }

        fun bearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val rLat1 = Math.toRadians(lat1)
            val rLat2 = Math.toRadians(lat2)
            val dLon = Math.toRadians(lon2 - lon1)
            val y = sin(dLon) * cos(rLat2)
            val x = cos(rLat1) * sin(rLat2) - sin(rLat1) * cos(rLat2) * cos(dLon)
            return normalizeDeg(Math.toDegrees(atan2(y, x)))
        }

        fun normalizeDeg(deg: Double): Double {
            var r = deg % 360.0
            if (r < 0.0) r += 360.0
            return r
        }

        fun lerpAngleDeg(from: Double, to: Double, t: Double): Double {
            val diff = ((to - from + 540.0) % 360.0) - 180.0
            return normalizeDeg(from + diff * t)
        }

        private fun lerp(a: Double, b: Double, t: Double): Double = a + (b - a) * t
    }
}
