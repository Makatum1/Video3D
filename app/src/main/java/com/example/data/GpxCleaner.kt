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
    private const val ELE_MEDIAN_WINDOW_SIZE = 9
    private const val RESET_CONSECUTIVE_POINTS = 5
    private const val INITIAL_LOOKAHEAD_POINTS = 20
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

        if (valid.size <= 1) {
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

        // 3. Eliminar saltos de GPS imposibles con detección de outliers iniciales y reinicio tras K=5 puntos coherentes.
        val dejumped = mutableListOf<GpxPoint>()
        var startIdx = 0
        while (startIdx < deduped.size) {
            val candidate = deduped[startIdx]
            if (isLeadingGpsOutlier(deduped, startIdx)) {
                gpsJumpsRemoved++
                startIdx++
            } else {
                dejumped.add(candidate)
                startIdx++
                break
            }
        }

        val pendingGpsJumps = mutableListOf<GpxPoint>()
        for (i in startIdx until deduped.size) {
            val cur = deduped[i]
            val prev = dejumped.last()
            val next = if (i + 1 < deduped.size) deduped[i + 1] else null
            val isJump = isGpsJump(prev, cur, next)

            if (isJump) {
                if (pendingGpsJumps.isEmpty()) {
                    pendingGpsJumps.add(cur)
                } else {
                    val lastPending = pendingGpsJumps.last()
                    if (!isGpsJump(lastPending, cur, next)) {
                        pendingGpsJumps.add(cur)
                        if (pendingGpsJumps.size >= RESET_CONSECUTIVE_POINTS) {
                            // K puntos consecutivos coherentes entre sí: aceptar el nuevo tramo como real.
                            dejumped.addAll(pendingGpsJumps)
                            pendingGpsJumps.clear()
                        }
                    } else {
                        gpsJumpsRemoved += pendingGpsJumps.size
                        pendingGpsJumps.clear()
                        pendingGpsJumps.add(cur)
                    }
                }
            } else {
                if (pendingGpsJumps.isNotEmpty()) {
                    gpsJumpsRemoved += pendingGpsJumps.size
                    pendingGpsJumps.clear()
                }
                dejumped.add(cur)
            }
        }
        if (pendingGpsJumps.isNotEmpty()) {
            gpsJumpsRemoved += pendingGpsJumps.size
            pendingGpsJumps.clear()
        }

        // 4. Recortar picos bruscos de altitud usando mediana móvil robusta, ignorando outliers iniciales
        //    y reiniciando el nivel tras K=5 puntos consecutivos coherentes entre sí.
        val eleSanitized = dejumped.toMutableList()
        val eleIndices = eleSanitized.indices.filter { eleSanitized[it].elevationMeters != null }
        val acceptedEleWindow = ArrayDeque<Double>()
        var lastAcceptedElePoint: GpxPoint? = null
        val pendingEle = mutableListOf<Pair<Int, GpxPoint>>()

        for (pos in eleIndices.indices) {
            val idx = eleIndices[pos]
            val pt = eleSanitized[idx]
            val ele = pt.elevationMeters ?: continue

            if (acceptedEleWindow.isEmpty()) {
                val lookaheadEnd = minOf(eleIndices.size, pos + 1 + INITIAL_LOOKAHEAD_POINTS)
                val lookaheadValues = (pos + 1 until lookaheadEnd).mapNotNull { eleSanitized[eleIndices[it]].elevationMeters }
                val nextPt = if (pos + 1 < eleIndices.size) eleSanitized[eleIndices[pos + 1]] else null
                if (isLeadingElevationOutlier(pt, ele, nextPt, lookaheadValues)) {
                    val refMedian = median(lookaheadValues)
                    eleSanitized[idx] = pt.copy(elevationMeters = refMedian)
                    elevationSpikesClamped++
                    // No añadimos el outlier inicial a la referencia ni actualizamos lastAcceptedElePoint.
                    continue
                }
                acceptedEleWindow.addLast(ele)
                lastAcceptedElePoint = pt
                continue
            }

            val refEle = median(acceptedEleWindow.toList())
            val isSpike = isElevationSpike(refEle, lastAcceptedElePoint, pt, ele)

            if (isSpike) {
                if (pendingEle.isEmpty()) {
                    pendingEle.add(idx to pt)
                } else {
                    val (_, lastPendingPt) = pendingEle.last()
                    val lastPendingEle = lastPendingPt.elevationMeters ?: ele
                    val coherentWithPending = !isElevationSpike(lastPendingEle, lastPendingPt, pt, ele)
                    if (coherentWithPending) {
                        pendingEle.add(idx to pt)
                        if (pendingEle.size >= RESET_CONSECUTIVE_POINTS) {
                            // K puntos consecutivos coherentes en un nivel nuevo: aceptar como cambio real.
                            acceptedEleWindow.clear()
                            pendingEle.forEach { (_, acceptedPt) ->
                                acceptedPt.elevationMeters?.let { acceptedEleWindow.addLast(it) }
                                while (acceptedEleWindow.size > ELE_MEDIAN_WINDOW_SIZE) {
                                    acceptedEleWindow.removeFirst()
                                }
                            }
                            lastAcceptedElePoint = pendingEle.last().second
                            pendingEle.clear()
                        }
                    } else {
                        // El nuevo salto no es coherente con los anteriores: recortar los previos y reempezar buffer.
                        for ((pIdx, pPt) in pendingEle) {
                            eleSanitized[pIdx] = pPt.copy(elevationMeters = refEle)
                            elevationSpikesClamped++
                        }
                        pendingEle.clear()
                        pendingEle.add(idx to pt)
                    }
                }
            } else {
                if (pendingEle.isNotEmpty()) {
                    for ((pIdx, pPt) in pendingEle) {
                        eleSanitized[pIdx] = pPt.copy(elevationMeters = refEle)
                        elevationSpikesClamped++
                    }
                    pendingEle.clear()
                }
                acceptedEleWindow.addLast(ele)
                while (acceptedEleWindow.size > ELE_MEDIAN_WINDOW_SIZE) {
                    acceptedEleWindow.removeFirst()
                }
                lastAcceptedElePoint = pt
            }
        }
        if (pendingEle.isNotEmpty()) {
            val refEle = median(acceptedEleWindow.toList())
            for ((pIdx, pPt) in pendingEle) {
                eleSanitized[pIdx] = pPt.copy(elevationMeters = refEle)
                elevationSpikesClamped++
            }
            pendingEle.clear()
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
     * Reduce la densidad únicamente para el renderizado WebGL usando Ramer–Douglas–Peucker,
     * conservando inicio, fin y los extremos de altitud (mínimo y máximo).
     */
    fun simplifyForMap(rawPoints: List<GpxPoint>, maxPoints: Int): List<GpxPoint> {
        if (rawPoints.size <= maxPoints || maxPoints < 2) return rawPoints
        if (maxPoints == 2) return listOf(rawPoints.first(), rawPoints.last())

        // Pre-muestreo seguro O(n) para GPX gigantes (>35.000 pts) sin bloquear el dispositivo.
        val rdpInputLimit = 35_000
        val points = if (rawPoints.size > rdpInputLimit) {
            val step = rawPoints.size.toDouble() / rdpInputLimit.toDouble()
            val mandatoryIdx = sortedSetOf(0, rawPoints.lastIndex)
            var minEleIdx = 0
            var maxEleIdx = 0
            var minEle = Double.POSITIVE_INFINITY
            var maxEle = Double.NEGATIVE_INFINITY
            for (i in rawPoints.indices) {
                val ele = rawPoints[i].elevationMeters ?: continue
                if (ele < minEle) { minEle = ele; minEleIdx = i }
                if (ele > maxEle) { maxEle = ele; maxEleIdx = i }
            }
            mandatoryIdx.add(minEleIdx)
            mandatoryIdx.add(maxEleIdx)
            var cursor = 0.0
            while (cursor < rawPoints.lastIndex) {
                mandatoryIdx.add(cursor.toInt())
                cursor += step
            }
            mandatoryIdx.map { rawPoints[it] }
        } else {
            rawPoints
        }

        val n = points.size
        val mandatory = sortedSetOf(0, n - 1)
        var minEleIdx = -1
        var maxEleIdx = -1
        var minEle = Double.POSITIVE_INFINITY
        var maxEle = Double.NEGATIVE_INFINITY
        for (i in 0 until n) {
            val ele = points[i].elevationMeters ?: continue
            if (ele < minEle) {
                minEle = ele
                minEleIdx = i
            }
            if (ele > maxEle) {
                maxEle = ele
                maxEleIdx = i
            }
        }
        if (maxEleIdx in 1 until n - 1 && mandatory.size < maxPoints) {
            mandatory.add(maxEleIdx)
        }
        if (minEleIdx in 1 until n - 1 && mandatory.size < maxPoints) {
            mandatory.add(minEleIdx)
        }
        if (maxPoints <= mandatory.size) {
            return mandatory.take(maxPoints).map { points[it] }
        }

        // Proyección equirectangular local en metros para medir distancia perpendicular real.
        val refLat = points.sumOf { it.latitude } / n
        val refLon = points.first().longitude
        val cosLat = cos(Math.toRadians(refLat))
        val xs = DoubleArray(n) { i ->
            val lonDiff = ((points[i].longitude - refLon + 540.0) % 360.0) - 180.0
            Math.toRadians(lonDiff) * EARTH_RADIUS_METERS * cosLat
        }
        val ys = DoubleArray(n) { i -> Math.toRadians(points[i].latitude - refLat) * EARTH_RADIUS_METERS }

        val mandatoryList = mandatory.toList()
        var maxPerpDist = 0.0
        for (s in 0 until mandatoryList.lastIndex) {
            val a = mandatoryList[s]
            val b = mandatoryList[s + 1]
            for (i in a + 1 until b) {
                val d = perpendicularDistanceMeters(xs[i], ys[i], xs[a], ys[a], xs[b], ys[b])
                if (d > maxPerpDist) maxPerpDist = d
            }
        }

        fun runRdp(epsilon: Double): BooleanArray {
            val keep = BooleanArray(n)
            for (idx in mandatoryList) keep[idx] = true
            val stack = ArrayDeque<Pair<Int, Int>>()
            for (s in 0 until mandatoryList.lastIndex) {
                val a = mandatoryList[s]
                val b = mandatoryList[s + 1]
                if (b - a > 1) stack.addLast(a to b)
            }
            while (stack.isNotEmpty()) {
                val (start, end) = stack.removeLast()
                var maxDist = -1.0
                var maxIdx = -1
                for (i in start + 1 until end) {
                    val d = perpendicularDistanceMeters(xs[i], ys[i], xs[start], ys[start], xs[end], ys[end])
                    if (d > maxDist) {
                        maxDist = d
                        maxIdx = i
                    }
                }
                if (maxIdx > start && maxDist > epsilon) {
                    keep[maxIdx] = true
                    if (maxIdx - start > 1) stack.addLast(start to maxIdx)
                    if (end - maxIdx > 1) stack.addLast(maxIdx to end)
                }
            }
            return keep
        }

        var bestKeep = runRdp(1e-6)
        if (bestKeep.count { it } > maxPoints) {
            var low = 0.0
            var high = max(1.0, maxPerpDist)
            bestKeep = runRdp(high)
            repeat(24) {
                val mid = (low + high) / 2.0
                val candidate = runRdp(mid)
                if (candidate.count { it } <= maxPoints) {
                    bestKeep = candidate
                    high = mid
                } else {
                    low = mid
                }
            }
        }

        val result = ArrayList<GpxPoint>(minOf(maxPoints, n))
        for (i in 0 until n) {
            if (bestKeep[i]) result.add(points[i])
        }
        return result
    }

    private fun perpendicularDistanceMeters(
        px: Double,
        py: Double,
        ax: Double,
        ay: Double,
        bx: Double,
        by: Double,
    ): Double {
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-12) {
            return sqrt((px - ax) * (px - ax) + (py - ay) * (py - ay))
        }
        val t = (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0.0, 1.0)
        val projX = ax + t * dx
        val projY = ay + t * dy
        return sqrt((px - projX) * (px - projX) + (py - projY) * (py - projY))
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

    private fun isGpsJump(prev: GpxPoint, cur: GpxPoint, next: GpxPoint?): Boolean {
        val distFromPrev = haversineMeters(prev.latitude, prev.longitude, cur.latitude, cur.longitude)
        val dtPrev = timeDeltaMillis(prev, cur)
        if (dtPrev != null && dtPrev > 0L) {
            val speedKmh = (distFromPrev / (dtPrev / 1000.0)) * 3.6
            return speedKmh > MAX_REASONABLE_SPEED_KMH && distFromPrev > 30.0
        }
        if (distFromPrev > MAX_SPIKE_DISTANCE_WITHOUT_TIME_METERS && next != null) {
            val distPrevToNext = haversineMeters(prev.latitude, prev.longitude, next.latitude, next.longitude)
            return distPrevToNext < distFromPrev * 0.45
        }
        return false
    }

    private fun isLeadingGpsOutlier(points: List<GpxPoint>, idx: Int): Boolean {
        val remaining = points.size - idx
        if (remaining < 3) return false
        val candidate = points[idx]
        val next = points[idx + 1]
        val end = minOf(points.size, idx + 1 + INITIAL_LOOKAHEAD_POINTS)
        val lookahead = points.subList(idx + 1, end)
        val refLat = median(lookahead.map { it.latitude })
        val refLon = median(lookahead.map { it.longitude })
        val distToRef = haversineMeters(candidate.latitude, candidate.longitude, refLat, refLon)
        val spread = median(lookahead.map { haversineMeters(it.latitude, it.longitude, refLat, refLon) })
        val farFromCluster = distToRef > max(MAX_SPIKE_DISTANCE_WITHOUT_TIME_METERS, spread * 3.0)
        if (!farFromCluster) return false

        val distToNext = haversineMeters(candidate.latitude, candidate.longitude, next.latitude, next.longitude)
        val dtToNext = timeDeltaMillis(candidate, next)
        if (dtToNext != null && dtToNext > 0L) {
            val speedKmh = (distToNext / (dtToNext / 1000.0)) * 3.6
            return speedKmh > MAX_REASONABLE_SPEED_KMH && distToNext > 30.0
        }

        // Sin marcas de hora: comparar contra el paso típico del tramo siguiente para no descartar waypoints espaciados.
        val steps = (0 until lookahead.lastIndex).map { j ->
            haversineMeters(lookahead[j].latitude, lookahead[j].longitude, lookahead[j + 1].latitude, lookahead[j + 1].longitude)
        }
        val medianStep = median(steps)
        return distToNext > max(MAX_SPIKE_DISTANCE_WITHOUT_TIME_METERS, medianStep * 4.0)
    }

    private fun isElevationSpike(refEle: Double, refPt: GpxPoint?, curPt: GpxPoint, curEle: Double): Boolean {
        val dt = if (refPt != null) timeDeltaMillis(refPt, curPt) else null
        val diff = abs(curEle - refEle)
        return if (dt != null && dt > 0L) {
            (diff / (dt / 1000.0)) > MAX_VERTICAL_SPEED_MPS && diff > 25.0
        } else {
            diff > MAX_ELE_JUMP_WITHOUT_TIME_METERS
        }
    }

    private fun isLeadingElevationOutlier(
        candidate: GpxPoint,
        candidateEle: Double,
        nextPt: GpxPoint?,
        lookaheadValues: List<Double>,
    ): Boolean {
        if (lookaheadValues.size < 2) return false
        val lookaheadMedian = median(lookaheadValues)
        val diffFromMedian = abs(candidateEle - lookaheadMedian)
        if (diffFromMedian <= MAX_ELE_JUMP_WITHOUT_TIME_METERS) return false

        val mad = median(lookaheadValues.map { abs(it - lookaheadMedian) })
        val nextEle = nextPt?.elevationMeters
        val badStepToNext = if (nextPt != null && nextEle != null) {
            val dt = timeDeltaMillis(candidate, nextPt)
            val diffNext = abs(candidateEle - nextEle)
            if (dt != null && dt > 0L) {
                (diffNext / (dt / 1000.0)) > MAX_VERTICAL_SPEED_MPS && diffNext > 25.0
            } else {
                diffNext > MAX_ELE_JUMP_WITHOUT_TIME_METERS
            }
        } else {
            false
        }
        return badStepToNext || diffFromMedian > max(MAX_ELE_JUMP_WITHOUT_TIME_METERS * 1.5, mad * 5.0)
    }

    private fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            (sorted[mid - 1] + sorted[mid]) / 2.0
        } else {
            sorted[mid]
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
