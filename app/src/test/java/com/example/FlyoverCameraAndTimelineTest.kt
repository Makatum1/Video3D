package com.example

import com.example.data.CleaningReport
import com.example.data.FlyoverTimeline
import com.example.data.GpxPoint
import com.example.data.ImportedRoute
import com.example.data.MapStylePreset
import com.example.data.RouteStatsCalculator
import com.example.ui.components.formatPaceFromMinPerKm
import com.example.ui.components.formatPaceMinPerKm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlyoverCameraAndTimelineTest {

    @Test
    fun lookAheadBearingSmoothsSharpSwitchbacks() {
        // Ruta en Z cerrada: Norte -> Este -> Norte
        val points = listOf(
            GpxPoint(40.0000, -3.7000, 700.0, 1_000_000L),
            GpxPoint(40.0020, -3.7000, 720.0, 1_060_000L),
            GpxPoint(40.0020, -3.6990, 730.0, 1_090_000L),
            GpxPoint(40.0050, -3.6990, 760.0, 1_180_000L),
        )
        val route = ImportedRoute(
            activityId = "z-route",
            name = "Curva en Z",
            fileName = "z.gpx",
            cleanedPoints = points,
            mapPoints = points,
            stats = RouteStatsCalculator.calculate(points),
            cleaningReport = CleaningReport(4, 4, 0, 0, 0, 0, 0L),
            minLat = 40.0,
            maxLat = 40.005,
            minLon = -3.7,
            maxLon = -3.699,
        )
        val timeline = FlyoverTimeline.build(route)
        val sampleWithLookAhead = timeline.sampleAt(0.25f, lookAheadMeters = 350.0)
        // Con look-ahead de 350 m, el rumbo apunta hacia el norte/noreste (< 45°) sin dar bandazo de 90°
        assertTrue(sampleWithLookAhead.smoothedBearingDeg < 45.0 || sampleWithLookAhead.smoothedBearingDeg > 315.0)
    }

    @Test
    fun timelineHandlesMinimalPointsWithoutElevationOrTimestamps() {
        val points = listOf(
            GpxPoint(40.0, -3.7, null, null),
            GpxPoint(40.001, -3.7, null, null),
        )
        val route = ImportedRoute(
            activityId = "min-route",
            name = "Sin datos",
            fileName = "min.gpx",
            cleanedPoints = points,
            mapPoints = points,
            stats = RouteStatsCalculator.calculate(points),
            cleaningReport = CleaningReport(2, 2, 0, 0, 0, 0, 0L),
            minLat = 40.0,
            maxLat = 40.001,
            minLon = -3.7,
            maxLon = -3.7,
        )
        val timeline = FlyoverTimeline.build(route)
        val sample = timeline.sampleAt(0.5f)
        assertNull(sample.elevationMeters)
        assertNull(sample.elapsedTimeMillis)
        assertNull(sample.gradePercent)
        assertTrue(sample.distanceMeters > 0.0)
    }

    @Test
    fun paceFormattingAndMapStylePresetsAreValid() {
        assertEquals("5:00 /km", formatPaceFromMinPerKm(5.0))
        assertEquals("4:30 /km", formatPaceMinPerKm(instantSpeedKmh = 13.3333, fallbackAvgPaceMinPerKm = null))
        assertEquals("--:-- /km", formatPaceFromMinPerKm(null))
        assertTrue(MapStylePreset.entries.contains(MapStylePreset.PNOA_FLYOVER))
        assertTrue(MapStylePreset.entries.contains(MapStylePreset.SATELLITE))
        assertTrue(MapStylePreset.entries.contains(MapStylePreset.NORMAL))
    }
}
