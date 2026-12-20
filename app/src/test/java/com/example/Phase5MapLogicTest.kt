package com.example

import com.example.data.CleaningReport
import com.example.data.FlyoverTimeline
import com.example.data.GpxCleaner
import com.example.data.GpxPoint
import com.example.data.ImportedRoute
import com.example.data.RouteStatsCalculator
import com.example.ui.components.MAP_ASSET_DOMAIN
import com.example.ui.components.MAP_ASSET_PATH
import com.example.ui.components.decodeDataUrl
import com.example.ui.components.isAllowedMapAssetUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase5MapLogicTest {

    @Test
    fun allowedAssetUrlAcceptsOnlyHttpsAppAssetsMapPage() {
        assertTrue(isAllowedMapAssetUrl("https", MAP_ASSET_DOMAIN, MAP_ASSET_PATH))
    }

    @Test
    fun allowedAssetUrlRejectsFileHttpAndExternalDomains() {
        assertFalse(isAllowedMapAssetUrl("file", null, "/android_asset/web/map3d.html"))
        assertFalse(isAllowedMapAssetUrl("http", MAP_ASSET_DOMAIN, MAP_ASSET_PATH))
        assertFalse(isAllowedMapAssetUrl("https", "www.mapbox.com", "/about/maps/"))
        assertFalse(isAllowedMapAssetUrl("https", "www.openstreetmap.org", "/copyright"))
        assertFalse(isAllowedMapAssetUrl("javascript", null, "alert(1)"))
        assertFalse(isAllowedMapAssetUrl("https", MAP_ASSET_DOMAIN, "/assets/other.html"))
    }

    @Test
    fun flyoverTimelinePointIndexIsMonotonicAlongRoute() {
        val points = listOf(
            GpxPoint(40.000, -3.700, 700.0, 1_000_000L),
            GpxPoint(40.002, -3.700, 710.0, 1_060_000L),
            GpxPoint(40.004, -3.700, 725.0, 1_120_000L),
            GpxPoint(40.006, -3.700, 740.0, 1_180_000L),
        )
        val route = ImportedRoute(
            activityId = "test-route",
            name = "Prueba",
            fileName = "prueba.gpx",
            cleanedPoints = points,
            mapPoints = points,
            stats = RouteStatsCalculator.calculate(points),
            cleaningReport = CleaningReport(4, 4, 0, 0, 0, 0, 0L),
            minLat = 40.000,
            maxLat = 40.006,
            minLon = -3.700,
            maxLon = -3.700,
        )
        val timeline = FlyoverTimeline.build(route)

        val start = timeline.sampleAt(0f)
        val mid = timeline.sampleAt(0.5f)
        val end = timeline.sampleAt(1f)

        assertEquals(0, start.pointIndex)
        assertTrue(mid.pointIndex >= start.pointIndex)
        assertTrue(end.pointIndex >= mid.pointIndex)
        assertEquals(points.first().latitude, start.latitude, 1e-6)
        assertEquals(points.last().latitude, end.latitude, 1e-6)
    }

    @Test
    fun decodeDataUrlRejectsMalformedOrNonImagePayloads() {
        assertNull(decodeDataUrl(""))
        assertNull(decodeDataUrl("not-a-data-url"))
        assertNull(decodeDataUrl("data:text/html;base64,PHNjcmlwdD5hbGVydCgxKTwvc2NyaXB0Pg=="))
        assertNull(decodeDataUrl("data:image/jpeg;base64,invalid_base64!!!"))
    }

    @Test
    fun gpxCleanerDeduplicatesTwoPointTrackAndSimplifiesAntimeridian() {
        val twoDup = listOf(
            GpxPoint(40.0, -3.7, 100.0, 1000L),
            GpxPoint(40.0, -3.7, 100.0, 2000L),
        )
        val res = GpxCleaner.clean(twoDup)
        assertEquals(1, res.cleanedPoints.size)
        assertEquals(1, res.report.duplicatesRemoved)

        val antimeridian = listOf(
            GpxPoint(0.0, 179.99, 10.0, 1000L),
            GpxPoint(0.05, -179.99, 20.0, 2000L),
            GpxPoint(0.0, -179.98, 10.0, 3000L),
        )
        val simplified = GpxCleaner.simplifyForMap(antimeridian, maxPoints = 3)
        assertEquals(3, simplified.size)
    }
}
