package com.example

import android.app.Application
import android.net.Uri
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.CleaningReport
import com.example.data.ExportStatus
import com.example.data.FlyoverTimeline
import com.example.data.GpxCleaner
import com.example.data.GpxParser
import com.example.data.GpxPoint
import com.example.data.ImportedRoute
import com.example.data.QualityPreset
import com.example.data.RouteStatsCalculator
import com.example.data.db.AppDatabase
import com.example.data.db.Video3DRepository
import com.example.ui.Video3DViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase8MinorAndRepositoryTest {

    private fun waitUntil(timeoutMs: Long = 5_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Condición no alcanzada en ${timeoutMs}ms", condition())
    }

    @Test
    fun simplifyForMapUsesRdpAndPreservesStartEndAndElevationExtrema() {
        val points = mutableListOf<GpxPoint>()
        // Tramo recto con puntos colineales y un pico/valle extremos claros.
        for (i in 0 until 40) {
            val lat = 40.000 + i * 0.0005
            val lon = if (i == 20) -3.005 else -3.000 // desvio lateral pronunciado en i=20
            val ele = when (i) {
                10 -> 450.0  // mínimo
                25 -> 1850.0 // máximo
                else -> 1000.0
            }
            points.add(GpxPoint(lat, lon, ele, i * 10_000L))
        }

        val simplified = GpxCleaner.simplifyForMap(points, maxPoints = 8)
        assertTrue("size=${simplified.size}", simplified.size <= 8)
        assertEquals(points.first(), simplified.first())
        assertEquals(points.last(), simplified.last())
        assertTrue("Debe conservar altitud mínima", simplified.any { it.elevationMeters == 450.0 })
        assertTrue("Debe conservar altitud máxima", simplified.any { it.elevationMeters == 1850.0 })
        assertTrue("Debe conservar desvío lateral RDP", simplified.any { it.longitude == -3.005 })

        // Caso puramente colineal: debe descartar puntos intermedios redundantes.
        val collinear = List(15) { i ->
            GpxPoint(40.0 + i * 0.001, -3.0, 500.0, i * 1000L)
        }
        val simplifiedCollinear = GpxCleaner.simplifyForMap(collinear, maxPoints = 6)
        assertEquals(2, simplifiedCollinear.size)
        assertEquals(collinear.first(), simplifiedCollinear.first())
        assertEquals(collinear.last(), simplifiedCollinear.last())
    }

    @Test
    fun flyoverTimelineGainMatchesRouteStatsAfterSimplification() {
        val cleaned = listOf(
            GpxPoint(40.000, -3.000, 500.0, 0L),
            GpxPoint(40.001, -3.000, 520.0, 10_000L),
            GpxPoint(40.002, -3.000, 505.0, 20_000L),
            GpxPoint(40.003, -3.000, 560.0, 30_000L),
            GpxPoint(40.004, -3.000, 540.0, 40_000L),
            GpxPoint(40.005, -3.000, 610.0, 50_000L),
        )
        val stats = RouteStatsCalculator.calculate(cleaned)
        // Simulamos un mapPoints simplificado con menos puntos para forzar discrepancia bruta.
        val mapPoints = listOf(cleaned.first(), cleaned[3], cleaned.last())
        val route = ImportedRoute(
            activityId = "gain-align",
            name = "GainAlign",
            fileName = "gain.gpx",
            cleanedPoints = cleaned,
            mapPoints = mapPoints,
            stats = stats,
            cleaningReport = CleaningReport(cleaned.size, cleaned.size, 0, 0, 0, 0, 0L),
            minLat = 40.000,
            maxLat = 40.005,
            minLon = -3.000,
            maxLon = -3.000,
        )

        val timeline = FlyoverTimeline.build(route)
        val finalGain = timeline.sampleAt(1f).cumulativeGainMeters
        assertNotNull(finalGain)
        assertNotNull(stats.elevationGainMeters)
        assertEquals(stats.elevationGainMeters!!, finalGain!!, 0.01)
    }

    @Test
    fun gpxParserIgnoresWaypointNameAndSplitsTrackSegments() {
        val gpx = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1" creator="Test">
              <wpt lat="40.1000" lon="-3.1000">
                <name>Fuente del Waypoint</name>
              </wpt>
              <trk>
                <name>Travesía Real</name>
                <trkseg>
                  <trkpt lat="40.0000" lon="-3.0000"><ele>700</ele><time>2026-06-01T07:00:00Z</time></trkpt>
                  <trkpt lat="40.0010" lon="-3.0000"><ele>710</ele><time>2026-06-01T07:01:00.250+02:00</time></trkpt>
                </trkseg>
                <trkseg>
                  <trkpt lat="40.0500" lon="-3.0500"><ele>800</ele><time>2026-06-01T08:00:00Z</time></trkpt>
                  <trkpt lat="40.0510" lon="-3.0500"><ele>815</ele><time>2026-06-01T08:02:00Z</time></trkpt>
                </trkseg>
              </trk>
            </gpx>
        """.trimIndent()

        val raw = GpxParser.parse(ByteArrayInputStream(gpx.toByteArray()))
        assertEquals("Travesía Real", raw.name)
        assertEquals(4, raw.points.size)
        assertEquals(2, raw.segments.size)
        assertEquals(2, raw.segments[0].size)
        assertEquals(2, raw.segments[1].size)
        assertNotNull(raw.points[0].timeEpochMillis)
        assertNotNull(raw.points[1].timeEpochMillis)
        assertNotNull(raw.points[2].timeEpochMillis)
    }

    @Test
    fun appDatabaseMigration1To2PreservesDataAndAddsNewColumns() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val dbName = "migration_test_${UUID.randomUUID()}.db"
        val factory = FrameworkSQLiteOpenHelperFactory()
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE activities (
                            id TEXT NOT NULL PRIMARY KEY,
                            name TEXT NOT NULL,
                            fileName TEXT NOT NULL,
                            createdAt INTEGER NOT NULL,
                            distanceMeters REAL NOT NULL,
                            elevationGainMeters REAL,
                            elevationLossMeters REAL,
                            maxElevationMeters REAL,
                            minElevationMeters REAL,
                            totalTimeMillis INTEGER,
                            movingTimeMillis INTEGER,
                            averageSpeedKmh REAL,
                            averagePaceMinPerKm REAL,
                            hasElevationData INTEGER NOT NULL,
                            hasTimeData INTEGER NOT NULL,
                            rawPointCount INTEGER NOT NULL,
                            keptPointCount INTEGER NOT NULL,
                            invalidRemoved INTEGER NOT NULL,
                            duplicatesRemoved INTEGER NOT NULL,
                            gpsJumpsRemoved INTEGER NOT NULL,
                            elevationSpikesClamped INTEGER NOT NULL,
                            totalPauseMillis INTEGER NOT NULL,
                            minLat REAL NOT NULL,
                            maxLat REAL NOT NULL,
                            minLon REAL NOT NULL,
                            maxLon REAL NOT NULL,
                            pointsJsonPath TEXT NOT NULL,
                            photoCount INTEGER NOT NULL DEFAULT 0
                        )
                        """.trimIndent(),
                    )
                    db.execSQL(
                        """
                        CREATE TABLE activity_photos (
                            id TEXT NOT NULL PRIMARY KEY,
                            activityId TEXT NOT NULL,
                            filePath TEXT NOT NULL,
                            label TEXT NOT NULL,
                            latitude REAL,
                            longitude REAL,
                            takenAtMillis INTEGER,
                            routeProgress REAL,
                            source TEXT NOT NULL,
                            FOREIGN KEY(activityId) REFERENCES activities(id) ON UPDATE NO ACTION ON DELETE CASCADE
                        )
                        """.trimIndent(),
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

        val helper = factory.create(config)
        try {
            val db = helper.writableDatabase
            db.execSQL(
                """
                INSERT INTO activities (
                    id, name, fileName, createdAt, distanceMeters,
                    hasElevationData, hasTimeData, rawPointCount, keptPointCount,
                    invalidRemoved, duplicatesRemoved, gpsJumpsRemoved,
                    elevationSpikesClamped, totalPauseMillis,
                    minLat, maxLat, minLon, maxLon, pointsJsonPath, photoCount
                ) VALUES (
                    'act-1', 'Ruta Antigua', 'old.gpx', 1700000000000, 4200.5,
                    1, 1, 10, 10, 0, 0, 0, 0, 0,
                    40.0, 40.1, -3.1, -3.0, '/tmp/p.json', 1
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO activity_photos (
                    id, activityId, filePath, label, latitude, longitude, takenAtMillis, routeProgress, source
                ) VALUES (
                    'ph-1', 'act-1', '/tmp/p.jpg', 'Foto 1', 40.05, -3.05, 1700000005000, 0.5, 'exif_gps'
                )
                """.trimIndent(),
            )

            AppDatabase.MIGRATION_1_2.migrate(db)

            db.query("SELECT name, originalGpxPath FROM activities WHERE id = 'act-1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("Ruta Antigua", cursor.getString(0))
                assertTrue(cursor.isNull(1))
            }
            db.query(
                "SELECT label, manualOverride, distanceFromRouteMeters, isOutsideRoute FROM activity_photos WHERE id = 'ph-1'",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("Foto 1", cursor.getString(0))
                assertEquals(0, cursor.getInt(1))
                assertTrue(cursor.isNull(2))
                assertEquals(0, cursor.getInt(3))
            }
            db.query("PRAGMA index_list('activity_photos')").use { cursor ->
                val indexNames = mutableListOf<String>()
                while (cursor.moveToNext()) {
                    indexNames.add(cursor.getString(1))
                }
                assertTrue(indexNames.contains("index_activity_photos_activityId"))
            }
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun repositoryBackupRestoreRejectsInvalidVersionAndSkipsDuplicates() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repo = Video3DRepository(context)
        val createdIds = mutableListOf<String>()
        try {
            val actId = "backup-test-${UUID.randomUUID()}"
            createdIds.add(actId)
            val points = listOf(
                GpxPoint(40.000, -3.000, 500.0, 0L),
                GpxPoint(40.010, -3.000, 550.0, 120_000L),
            )
            val stats = RouteStatsCalculator.calculate(points)
            val route = ImportedRoute(
                activityId = actId,
                name = "Ruta Backup Unique $actId",
                fileName = "backup.gpx",
                cleanedPoints = points,
                mapPoints = points,
                stats = stats,
                cleaningReport = CleaningReport(2, 2, 0, 0, 0, 0, 0L),
                minLat = 40.000,
                maxLat = 40.010,
                minLon = -3.000,
                maxLon = -3.000,
            )
            repo.saveActivity(route)

            val out = ByteArrayOutputStream()
            val exported = repo.exportBackupJson(out)
            assertTrue(exported >= 1)
            val backupBytes = out.toByteArray()

            // Reimportar sin borrar debe detectar duplicado.
            val dupResult = repo.importBackupJson(ByteArrayInputStream(backupBytes))
            assertEquals(0, dupResult.importedCount)
            assertTrue(dupResult.skippedDuplicates >= 1)

            // Borrar la actividad y restaurar debe volver a importarla.
            repo.deleteActivity(actId)
            val restoredResult = repo.importBackupJson(ByteArrayInputStream(backupBytes))
            assertTrue(restoredResult.importedCount >= 1)
            val allAfter = repo.allActivities.first()
            val restored = allAfter.firstOrNull { it.name == route.name }
            assertNotNull(restored)
            restored?.let { createdIds.add(it.id) }

            val loaded = repo.loadActivity(restored!!.id, QualityPreset.MEDIUM)
            assertNotNull(loaded)
            assertEquals(2, loaded!!.first.cleanedPoints.size)

            // Versión inválida debe lanzar IllegalStateException.
            val invalidJson = """{"app":"Video3D","version":99,"activities":[]}"""
            val invalidFailed = runCatching {
                repo.importBackupJson(ByteArrayInputStream(invalidJson.toByteArray()))
            }.isFailure
            assertTrue(invalidFailed)
        } finally {
            createdIds.forEach { repo.deleteActivity(it) }
        }
    }

    @Test
    fun viewModelImportsValidGpxHandlesInvalidAndCancelsExport() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = Video3DViewModel(app)
        val repo = Video3DRepository(app)
        val tempDir = File(app.cacheDir, "vm_test_${UUID.randomUUID()}").apply { mkdirs() }
        var createdActivityId: String? = null
        try {
            // 1. GPX inválido: debe mostrar error y borrar la copia temporal en raw_gpx.
            val badFile = File(tempDir, "invalido.gpx").apply { writeText("no es un gpx") }
            val rawCountBefore = repo.rawGpxDir.listFiles()?.size ?: 0
            viewModel.importGpx(Uri.fromFile(badFile))
            waitUntil { !viewModel.uiState.value.isImporting && viewModel.uiState.value.importError != null }
            assertNull(viewModel.uiState.value.route)
            val rawCountAfter = repo.rawGpxDir.listFiles()?.size ?: 0
            assertEquals("Debe borrar raw_gpx en caso de fallo", rawCountBefore, rawCountAfter)

            // 2. GPX válido: debe cargar ruta y sample inicial en playbackState.
            val goodGpx = """
                <?xml version="1.0" encoding="UTF-8"?>
                <gpx version="1.1">
                  <trk>
                    <name>Ruta VM Test</name>
                    <trkseg>
                      <trkpt lat="40.0000" lon="-3.0000"><ele>600</ele><time>2026-06-01T08:00:00Z</time></trkpt>
                      <trkpt lat="40.0010" lon="-3.0000"><ele>610</ele><time>2026-06-01T08:00:30Z</time></trkpt>
                      <trkpt lat="40.0020" lon="-3.0000"><ele>625</ele><time>2026-06-01T08:01:00Z</time></trkpt>
                    </trkseg>
                  </trk>
                </gpx>
            """.trimIndent()
            val goodFile = File(tempDir, "valida.gpx").apply { writeText(goodGpx) }
            viewModel.importGpx(Uri.fromFile(goodFile))
            waitUntil { !viewModel.uiState.value.isImporting && viewModel.uiState.value.route != null }

            val route = viewModel.uiState.value.route
            assertNotNull(route)
            createdActivityId = route!!.activityId
            assertEquals("Ruta VM Test", route.name)
            assertNotNull(viewModel.playbackState.value.currentSample)
            assertNull(viewModel.uiState.value.importError)

            // 3. Exportación iniciada y cancelada: vuelve a ExportStatus.Idle.
            viewModel.beginExportWithOptionalSnapshot { }
            viewModel.cancelExport()
            assertFalse(viewModel.uiState.value.exportStatus is ExportStatus.Encoding)
            assertEquals(ExportStatus.Idle, viewModel.uiState.value.exportStatus)
        } finally {
            createdActivityId?.let { id -> runBlocking { repo.deleteActivity(id) } }
            tempDir.deleteRecursively()
        }
    }
}
