package com.example.data

import android.content.Context
import com.example.R
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ln
import kotlin.math.tan

/**
 * Malla real de elevaciones (AWS Terrarium DEM) de Puig Campana para proyectar
 * la ortofoto de satélite en relieve 3D auténtico sin depender de WebView ni tokens.
 */
class PuigDemGrid(
    val cols: Int,
    val rows: Int,
    val minElevationMeters: Float,
    val maxElevationMeters: Float,
    val heightsMeters: FloatArray,
) {
    val elevationSpanMeters: Float = (maxElevationMeters - minElevationMeters).coerceAtLeast(1f)

    fun heightAtVertex(gx: Int, gy: Int): Float {
        val x = gx.coerceIn(0, cols)
        val y = gy.coerceIn(0, rows)
        return heightsMeters[y * (cols + 1) + x]
    }

    fun sampleElevationMeters(lat: Double, lon: Double): Float {
        val u = ((lon - SamplePuigCampana.MAP_MIN_LON) /
            (SamplePuigCampana.MAP_MAX_LON - SamplePuigCampana.MAP_MIN_LON)).coerceIn(0.0, 1.0)
        val mercTop = SamplePuigCampana.latToMercatorY(SamplePuigCampana.MAP_MAX_LAT)
        val mercBottom = SamplePuigCampana.latToMercatorY(SamplePuigCampana.MAP_MIN_LAT)
        val v = ((mercTop - SamplePuigCampana.latToMercatorY(lat)) / (mercTop - mercBottom)).coerceIn(0.0, 1.0)
        val fxAll = u * cols
        val fyAll = v * rows
        val ix = fxAll.toInt().coerceIn(0, cols - 1)
        val iy = fyAll.toInt().coerceIn(0, rows - 1)
        val fx = (fxAll - ix).toFloat()
        val fy = (fyAll - iy).toFloat()
        val e00 = heightAtVertex(ix, iy)
        val e10 = heightAtVertex(ix + 1, iy)
        val e01 = heightAtVertex(ix, iy + 1)
        val e11 = heightAtVertex(ix + 1, iy + 1)
        return (e00 * (1f - fx) + e10 * fx) * (1f - fy) + (e01 * (1f - fx) + e11 * fx) * fy
    }
}

/**
 * Datos de ejemplo basados en los hitos reales públicos del Puig Campana (Finestrat, Alicante):
 * Font del Molí -> Coll del Pouet -> Bancal del Moro -> Cumbre Puig Campana (1408 m) -> Font del Molí.
 * Nota: No sustituye al archivo .gpx exacto de Wikiloc; el usuario puede importarlo en cualquier momento.
 */
object SamplePuigCampana {
    const val ACTIVITY_ID = "sample-puig-campana"
    const val ROUTE_NAME = "Puig Campana (ejemplo)"
    const val FILE_NAME = "puig_campana_ejemplo.gpx"

    // Límites georreferenciados exactos de res/drawable/map_puig_campana_{normal,relieve,satelite}.jpg (z=14).
    const val MAP_MIN_LAT = 38.56534784488545
    const val MAP_MAX_LAT = 38.616870463929736
    const val MAP_MIN_LON = -0.24169921875
    const val MAP_MAX_LON = -0.15380859375

    fun latToMercatorY(latDeg: Double): Double {
        val rad = Math.toRadians(latDeg.coerceIn(-85.0511, 85.0511))
        return ln(tan(Math.PI / 4.0 + rad / 2.0))
    }

    fun containsRoute(route: ImportedRoute): Boolean {
        val midLat = (route.minLat + route.maxLat) * 0.5
        val midLon = (route.minLon + route.maxLon) * 0.5
        return midLat in MAP_MIN_LAT..MAP_MAX_LAT && midLon in MAP_MIN_LON..MAP_MAX_LON
    }

    fun loadDemGrid(context: Context): PuigDemGrid? {
        return runCatching {
            val bytes = context.resources.openRawResource(R.raw.puig_campana_dem).use { it.readBytes() }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val cols = buf.short.toInt()
            val rows = buf.short.toInt()
            val minE = buf.short.toFloat()
            val maxE = buf.short.toFloat()
            val count = (cols + 1) * (rows + 1)
            val heights = FloatArray(count) { buf.short.toFloat() }
            PuigDemGrid(cols, rows, minE, maxE, heights)
        }.getOrNull()
    }

    fun buildSampleRoute(qualityPreset: QualityPreset = QualityPreset.MEDIUM): ImportedRoute {
        val baseTime = 1_748_000_000_000L
        val anchors = listOf(
            Triple(38.57725, -0.20853, 365.0),  // Font del Molí (Finestrat)
            Triple(38.58180, -0.21160, 460.0),
            Triple(38.58760, -0.21340, 580.0),
            Triple(38.59340, -0.21210, 690.0),
            Triple(38.59880, -0.20720, 770.0),
            Triple(38.60310, -0.20060, 825.0),
            Triple(38.60542, -0.19258, 880.0),  // Coll del Pouet
            Triple(38.60260, -0.19040, 980.0),
            Triple(38.59940, -0.18920, 1110.0),
            Triple(38.59680, -0.18980, 1210.0),
            Triple(38.59500, -0.19100, 1280.0), // Bancal del Moro
            Triple(38.59610, -0.19340, 1345.0),
            Triple(38.59722, -0.19583, 1408.0), // Cumbre Puig Campana
            Triple(38.59540, -0.19390, 1310.0),
            Triple(38.59420, -0.19250, 1210.0),
            Triple(38.59120, -0.19650, 980.0),
            Triple(38.58740, -0.20140, 760.0),
            Triple(38.58290, -0.20490, 560.0),
            Triple(38.57920, -0.20720, 440.0),
            Triple(38.57725, -0.20853, 365.0),  // Font del Molí
        )

        val dense = ArrayList<GpxPoint>(anchors.size * 6)
        var stepIdx = 0
        for (i in 0 until anchors.lastIndex) {
            val a = anchors[i]
            val b = anchors[i + 1]
            val subSteps = 6
            for (s in 0 until subSteps) {
                val t = s.toDouble() / subSteps.toDouble()
                dense.add(
                    GpxPoint(
                        latitude = a.first + (b.first - a.first) * t,
                        longitude = a.second + (b.second - a.second) * t,
                        elevationMeters = a.third + (b.third - a.third) * t,
                        timeEpochMillis = baseTime + stepIdx * 125_000L,
                    ),
                )
                stepIdx++
            }
        }
        val last = anchors.last()
        dense.add(GpxPoint(last.first, last.second, last.third, baseTime + stepIdx * 125_000L))

        val cleaned = GpxCleaner.clean(dense)
        val pts = cleaned.cleanedPoints
        val stats = RouteStatsCalculator.calculate(pts)
        val mapPts = GpxCleaner.simplifyForMap(pts, qualityPreset.maxMapPoints)

        return ImportedRoute(
            activityId = ACTIVITY_ID,
            name = ROUTE_NAME,
            fileName = FILE_NAME,
            cleanedPoints = pts,
            mapPoints = mapPts,
            stats = stats,
            cleaningReport = cleaned.report,
            minLat = pts.minOf { it.latitude },
            maxLat = pts.maxOf { it.latitude },
            minLon = pts.minOf { it.longitude },
            maxLon = pts.maxOf { it.longitude },
            originalGpxPath = null,
        )
    }
}
