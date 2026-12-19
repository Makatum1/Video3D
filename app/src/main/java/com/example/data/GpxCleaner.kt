package com.example.data

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Motor de limpieza de tracks GPS.
 * Filtra coordenadas inválidas, duplicados, saltos irreales de GPS y picos bruscos de altitud.
 */
object GpxCleaner {
    private const val EARTH_RADIUS_METERS = 6_371_000.0
    private const val MIN_DUPLICATE_DISTANCE_METERS = 1.5
    private const val MAX_REASONABLE_SPEED_KMH = 150.0
    private const val MAX_SPIKE_DISTANCE_WITHOUT_TIME_METERS = 400.0
    private const val MAX_VERTICAL_SPEED_MPS = 45.0
    private const val MAX_ELE_JUMP_WITHOUT_TIME_METERS = 90.0
    const val PAUSE_SPEED_THRESHOLD_KMH = 0.6
    const val PAUSE_GAP_THRESHOLD_MILLIS = 120_000L

    data class CleanResult(
        val cleanedPoints: List<GpxPoint>,
        val report: CleaningReport,
    )

    fun clean(rawPoints: List<GpxPoint>): CleanResult {
        val rawCount = rawPoints.size
        var invalidRemoved = 0
        var duplicatesRemoved = 0
        var gpsJumpsRemoved = 0
        var elevationSpikesClamped = 0

        // 1. Eliminar coordenadas inválidas o fuera de rango (incluido glitch 0,0).
        val valid = mutableListOf<GpxPoint>()
        for (pt in rawPoints) {
            val invalid = !pt.latitude.isFinite() ||
                !pt.longitude.isFinite() ||
                pt.latitude !in -90.0..90.0 ||
                pt.longitude !in -180.0..180.0 ||
                (abs(pt.latitude) < 1e-6 && abs(pt.longitude) < 1e-6)
            if (invalid) {
                invalidRemoved++
            } else {
                val safeEle = pt.elevationMeters?.takeIf { it.isFinite() && it in -500.0..9_500.0 }
                valid.add(pt.copy(elevationMeters = safeEle))
            }
        }

        if (valid.size <= 2) {
            return CleanResult(
                cleanedPoints = valid,
                report = CleaningReport(
                    rawPointCount = rawCount,
                    keptPointCount = valid.size,
                    invalidRemoved = invalidRemoved,
                    duplicatesRemoved = 0,
                    gpsJumpsRemoved = 0,
                    elevationSpikesClamped = 0,
                    totalPauseMillis = 0L,
                ),
            )
        }

        // 2. Eliminar duplicados casi idénticos (mantiene pausas reales si hay salto de tiempo > 10s).
        val deduped = mutableListOf<GpxPoint>()
        deduped.add(valid.first())
        for (i in 1 until valid.size) {
            val prev = deduped.last()
            val cur = valid[i]
            val dist = haversineMeters(prev.latitude, prev.longitude, cur.latitude, cur.longitude)
            val dt = timeDeltaMillis(prev, cur)
            val isDuplicate = dist < MIN_DUPLICATE_DISTANCE_METERS && (dt == null || dt < 10_000L)
            if (isDuplicate) {
                duplicatesRemoved++
            } else {
                deduped.add(cur)
            }
        }

        // 3. Eliminar saltos de GPS imposibles (velocidad anómala o rebote A -> B -> C).
        val dejumped = mutableListOf<GpxPoint>()
        for (i in deduped.indices) {
            val cur = deduped[i]
            if (dejumped.isEmpty()) {
                dejumped.add(cur)
                continue
            }
            val prev = dejumped.last()
            val distFromPrev = haversineMeters(prev.latitude, prev.longitude, cur.latitude, cur.longitude)
            val dtPrev = timeDeltaMillis(prev, cur)

            var isJump = false
            if (dtPrev != null && dtPrev > 0L) {
                val speedKmh = (distFromPrev / (dtPrev / 1000.0)) * 3.6
                if (speedKmh > MAX_REASONABLE_SPEED_KMH && distFromPrev > 30.0) {
                    isJump = true
                }
            } else if (distFromPrev > MAX_SPIKE_DISTANCE_WITHOUT_TIME_METERS && i + 1 < deduped.size) {
                val next = deduped[i + 1]
                val distPrevToNext = haversineMeters(prev.latitude, prev.longitude, next.latitude, next.longitude)
                if (distPrevToNext < distFromPrev * 0.45) {
                    isJump = true
                }
            }

            if (isJump) {
                gpsJumpsRemoved++
            } else {
                dejumped.add(cur)
            }
        }

        // 4. Recortar picos bruscos de altitud y suavizar ruido con media móvil ponderada.
        val eleSanitized = dejumped.toMutableList()
        var lastValidEle: Double? = null
        var lastValidElePoint: GpxPoint? = null
        for (i in eleSanitized.indices) {
            val pt = eleSanitized[i]
            val ele = pt.elevationMeters ?: continue
            val prevEle = lastValidEle
            val prevPt = lastValidElePoint
            if (prevEle != null && prevPt != null) {
                val dt = timeDeltaMillis(prevPt, pt)
                val diff = abs(ele - prevEle)
                val isSpike = if (dt != null && dt > 0L) {
                    (diff / (dt / 1000.0)) > MAX_VERTICAL_SPEED_MPS && diff > 25.0
                } else {
                    diff > MAX_ELE_JUMP_WITHOUT_TIME_METERS
                }
                if (isSpike) {
                    eleSanitized[i] = pt.copy(elevationMeters = prevEle)
                    elevationSpikesClamped++
                    lastValidElePoint = eleSanitized[i]
                    continue
                }
            }
            lastValidEle = ele
            lastValidElePoint = pt
        }

        val smoothed = smoothElevation(eleSanitized)

        // 5. Estimar tiempo total de pausas detectadas (paradas o huecos largos).
        var totalPauseMillis = 0L
        for (i in 1 until smoothed.size) {
            val prev = smoothed[i - 1]
            val cur = smoothed[i]
            val dt = timeDeltaMillis(prev, cur) ?: continue
            if (dt <= 0L) continue
            val dist = haversineMeters(prev.latitude, prev.longitude, cur.latitude, cur.longitude)
            val speedKmh = (dist / (dt / 1000.0)) * 3.6
            if (dt >= PAUSE_GAP_THRESHOLD_MILLIS || speedKmh < PAUSE_SPEED_THRESHOLD_KMH) {
                totalPauseMillis += dt
            }
        }

        return CleanResult(
            cleanedPoints = smoothed,
            report = CleaningReport(
                rawPointCount = rawCount,
                keptPointCount = smoothed.size,
                invalidRemoved = invalidRemoved,
                duplicatesRemoved = duplicatesRemoved,
                gpsJumpsRemoved = gpsJumpsRemoved,
                elevationSpikesClamped = elevationSpikesClamped,
                totalPauseMillis = totalPauseMillis,
            ),
        )
    }

    /**
     * Reduce la densidad únicamente para el renderizado WebGL, manteniendo inicio, fin y picos relevantes.
     */
    fun simplifyForMap(points: List<GpxPoint>, maxPoints: Int): List<GpxPoint> {
        if (points.size <= maxPoints || maxPoints < 2) return points
        val result = ArrayList<GpxPoint>(maxPoints)
        val step = (points.size - 1).toDouble() / (maxPoints - 1).toDouble()
        for (i in 0 until maxPoints - 1) {
            val index = (i * step).toInt().coerceIn(0, points.lastIndex)
            result.add(points[index])
        }
        result.add(points.last())
        return result
    }

    private fun smoothElevation(points: List<GpxPoint>): List<GpxPoint> {
        if (points.size < 5) return points
        val weights = doubleArrayOf(1.0, 2.0, 3.0, 2.0, 1.0)
        return points.mapIndexed { idx, pt ->
            if (pt.elevationMeters == null) return@mapIndexed pt
            var weightedSum = 0.0
            var totalWeight = 0.0
            for (offset in -2..2) {
                val neighborIdx = idx + offset
                if (neighborIdx in points.indices) {
                    val ele = points[neighborIdx].elevationMeters
                    if (ele != null) {
                        val w = weights[offset + 2]
                        weightedSum += ele * w
                        totalWeight += w
                    }
                }
            }
            if (totalWeight > 0.0) pt.copy(elevationMeters = weightedSum / totalWeight) else pt
        }
    }

    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val sinLat = sin(dLat / 2.0)
        val sinLon = sin(dLon / 2.0)
        val a = (sinLat * sinLat + cos(rLat1) * cos(rLat2) * sinLon * sinLon).coerceIn(0.0, 1.0)
        val c = 2.0 * atan2(sqrt(a), sqrt(max(0.0, 1.0 - a)))
        return EARTH_RADIUS_METERS * c
    }

    fun timeDeltaMillis(from: GpxPoint, to: GpxPoint): Long? {
        val t1 = from.timeEpochMillis ?: return null
        val t2 = to.timeEpochMillis ?: return null
        return t2 - t1
    }
}
