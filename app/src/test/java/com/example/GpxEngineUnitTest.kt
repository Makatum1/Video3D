package com.example

import com.example.data.AudioTrack
import com.example.data.AudioTrackManager
import com.example.data.ExportAspectRatio
import com.example.data.ExportDuration
import com.example.data.ExportOptions
import com.example.data.ExportResolution
import com.example.data.FlyoverTimeline
import com.example.data.GpxCleaner
import com.example.data.GpxParser
import com.example.data.GpxPoint
import com.example.data.ImportedRoute
import com.example.data.PhotoExifManager
import com.example.data.PhotoSource
import com.example.data.RouteStatsCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
class GpxEngineUnitTest {

    @Test
    fun parseTrackAndCleanJumpAndPause() {
        val gpx = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1" creator="Test">
              <trk>
                <name>Ruta de prueba</name>
                <trkseg>
                  <trkpt lat="40.4168" lon="-3.7038"><ele>650</ele><time>2026-05-10T08:00:00Z</time></trkpt>
                  <trkpt lat="40.4168" lon="-3.7038"><ele>650</ele><time>2026-05-10T08:00:05Z</time></trkpt>
                  <trkpt lat="40.4178" lon="-3.7038"><ele>660</ele><time>2026-05-10T08:00:45Z</time></trkpt>
                  <trkpt lat="40.9000" lon="-3.7038"><ele>670</ele><time>2026-05-10T08:00:50Z</time></trkpt>
                  <trkpt lat="40.4188" lon="-3.7038"><ele>672</ele><time>2026-05-10T08:01:30Z</time></trkpt>
                  <trkpt lat="40.4188" lon="-3.7038"><ele>672</ele><time>2026-05-10T08:06:30Z</time></trkpt>
                  <trkpt lat="40.4198" lon="-3.7038"><ele>685</ele><time>2026-05-10T08:07:10Z</time></trkpt>
                </trkseg>
              </trk>
            </gpx>
        """.trimIndent()

        val raw = GpxParser.parse(ByteArrayInputStream(gpx.toByteArray()))
        assertEquals("Ruta de prueba", raw.name)
        assertEquals(7, raw.points.size)

        val cleaned = GpxCleaner.clean(raw.points)
        assertEquals(1, cleaned.report.duplicatesRemoved)
        assertEquals(1, cleaned.report.gpsJumpsRemoved)
        assertTrue(cleaned.report.totalPauseMillis >= 290_000L)

        val stats = RouteStatsCalculator.calculate(cleaned.cleanedPoints)
        assertTrue(stats.distanceMeters in 300.0..380.0)
        assertNotNull(stats.totalTimeMillis)
        assertNotNull(stats.movingTimeMillis)
        assertTrue(stats.movingTimeMillis!! < stats.totalTimeMillis!!)
        assertTrue(stats.hasElevationData)
        assertTrue(stats.hasTimeData)
        assertTrue((stats.elevationGainMeters ?: 0.0) > 20.0)
    }

    @Test
    fun parseRoutePointsWithoutTimeOrElevation() {
        val gpx = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1">
              <rte>
                <name>Sendero</name>
                <rtept lat="40.0000" lon="-3.0000" />
                <rtept lat="40.0050" lon="-3.0000" />
                <rtept lat="40.0100" lon="-3.0000" />
              </rte>
            </gpx>
        """.trimIndent()

        val raw = GpxParser.parse(ByteArrayInputStream(gpx.toByteArray()))
        assertEquals(3, raw.points.size)

        val cleaned = GpxCleaner.clean(raw.points)
        val stats = RouteStatsCalculator.calculate(cleaned.cleanedPoints)
        assertFalse(stats.hasElevationData)
        assertFalse(stats.hasTimeData)
        assertNull(stats.totalTimeMillis)
        assertNull(stats.averageSpeedKmh)
        assertTrue(stats.distanceMeters in 1000.0..1200.0)
    }

    @Test
    fun clampElevationSpike() {
        val points = listOf(
            GpxPoint(40.000, -3.000, 1000.0, 0L),
            GpxPoint(40.001, -3.000, 1005.0, 10_000L),
            GpxPoint(40.002, -3.000, 2900.0, 20_000L),
            GpxPoint(40.003, -3.000, 1010.0, 30_000L),
        )
        val cleaned = GpxCleaner.clean(points)
        assertEquals(1, cleaned.report.elevationSpikesClamped)
        val stats = RouteStatsCalculator.calculate(cleaned.cleanedPoints)
        assertTrue((stats.maxElevationMeters ?: 9999.0) < 1050.0)
    }

    @Test
    fun flyoverTimelineAndPhotoPlacementRules() {
        val points = listOf(
            GpxPoint(40.000, -3.000, 500.0, 0L),
            GpxPoint(40.005, -3.000, 550.0, 100_000L),
            GpxPoint(40.010, -3.000, 600.0, 200_000L),
        )
        val stats = RouteStatsCalculator.calculate(points)
        val route = ImportedRoute(
            activityId = "test-id",
            name = "Test",
            fileName = "test.gpx",
            cleanedPoints = points,
            mapPoints = points,
            stats = stats,
            cleaningReport = GpxCleaner.clean(points).report,
            minLat = 40.000,
            maxLat = 40.010,
            minLon = -3.000,
            maxLon = -3.000,
        )
        val timeline = FlyoverTimeline.build(route)
        val mid = timeline.sampleAt(0.5f)
        assertEquals(40.005, mid.latitude, 0.0005)
        assertEquals(550.0, mid.elevationMeters ?: 0.0, 5.0)
        assertEquals(100_000L, mid.elapsedTimeMillis ?: 0L)
        assertTrue((mid.cumulativeGainMeters ?: 0.0) >= 45.0)

        // Wraparound correcto cruzando el norte (350° -> 10° a mitad de camino = 0°)
        assertEquals(0.0, FlyoverTimeline.lerpAngleDeg(350.0, 10.0, 0.5), 0.01)

        // GPS EXIF cercano -> ubicado exactamente sin advertencia
        val gpsMatch = PhotoExifManager.matchToRoute(
            lat = 40.0051,
            lon = -3.0000,
            takenAtMillis = null,
            timeline = timeline,
        )
        assertEquals(PhotoSource.EXIF_GPS, gpsMatch.source)
        assertEquals(0.5f, gpsMatch.progress ?: -1f, 0.05f)
        assertFalse(gpsMatch.isOutsideRoute)

        // GPS EXIF fuera del recorrido (> 250 m) -> ajusta al punto más cercano con advertencia
        val outsideMatch = PhotoExifManager.matchToRoute(
            lat = 40.0050,
            lon = -3.0100,
            takenAtMillis = null,
            timeline = timeline,
        )
        assertEquals(PhotoSource.EXIF_GPS, outsideMatch.source)
        assertTrue(outsideMatch.isOutsideRoute)
        assertTrue((outsideMatch.distanceFromRouteMeters ?: 0.0) > PhotoExifManager.OUTSIDE_ROUTE_THRESHOLD_METERS)

        // Sin GPS pero con hora EXIF válida -> interpola posición por timestamp
        val timeMatch = PhotoExifManager.matchToRoute(
            lat = null,
            lon = null,
            takenAtMillis = 150_000L,
            timeline = timeline,
        )
        assertEquals(PhotoSource.EXIF_TIME, timeMatch.source)
        assertEquals(0.75f, timeMatch.progress ?: -1f, 0.05f)

        // Sin GPS ni hora -> pendiente de ubicación manual (NO inventa ubicación)
        val pendingMatch = PhotoExifManager.matchToRoute(
            lat = null,
            lon = null,
            takenAtMillis = null,
            timeline = timeline,
        )
        assertEquals(PhotoSource.PENDING_MANUAL, pendingMatch.source)
        assertNull(pendingMatch.progress)
    }

    @Test
    fun audioGainFadeAndExportOptions() {
        val track = AudioTrack(
            id = "a1",
            activityId = "act1",
            filePath = "/tmp/song.mp3",
            displayName = "Demo",
            mimeType = "audio/mpeg",
            durationMillis = 30_000L,
            fadeInMs = 1_000L,
            fadeOutMs = 2_000L,
            volume = 0.8f,
        )
        assertEquals(0f, AudioTrackManager.computeGainAt(track, 0L, 10_000L), 0.001f)
        assertEquals(0.4f, AudioTrackManager.computeGainAt(track, 500L, 10_000L), 0.01f)
        assertEquals(0.8f, AudioTrackManager.computeGainAt(track, 5_000L, 10_000L), 0.01f)
        assertEquals(0.4f, AudioTrackManager.computeGainAt(track, 9_000L, 10_000L), 0.01f)
        assertEquals(0f, AudioTrackManager.computeGainAt(track, 10_000L, 10_000L), 0.001f)

        for (ratio in ExportAspectRatio.entries) {
            for (res in ExportResolution.entries) {
                val (w, h) = ExportOptions(aspectRatio = ratio, resolution = res).outputDimensions()
                assertEquals("width % 16 == 0 for $ratio $res", 0, w % 16)
                assertEquals("height % 16 == 0 for $ratio $res", 0, h % 16)
                assertTrue(w >= 320 && h >= 320)
            }
        }
        val autoOpts = ExportOptions(duration = ExportDuration.AUTO_GPX)
        assertEquals(30, autoOpts.resolvedDurationSeconds(null))
    }
}
