package com.example.data.db

import android.content.Context
import com.example.data.CleaningReport
import com.example.data.GpxCleaner
import com.example.data.GpxPoint
import com.example.data.ImportedRoute
import com.example.data.MapStylePreset
import com.example.data.PhotoSource
import com.example.data.QualityPreset
import com.example.data.RouteColorTheme
import com.example.data.RoutePhoto
import com.example.data.RouteStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlin.math.abs

data class BackupImportResult(
    val importedCount: Int,
    val skippedDuplicates: Int,
)

/**
 * Repositorio local sobre Room + archivos privados en disco (GPX original intacto + JSON depurado + fotos).
 */
class Video3DRepository(context: Context) {
    private val appContext = context.applicationContext
    private val dao = AppDatabase.getInstance(appContext).activityDao()
    private val prefs = appContext.getSharedPreferences("video3d_prefs", Context.MODE_PRIVATE)
    private val routesDir = File(appContext.filesDir, "routes").apply { mkdirs() }
    val rawGpxDir: File = File(appContext.filesDir, "raw_gpx").apply { mkdirs() }

    val allActivities: Flow<List<ActivityEntity>> = dao.observeAllActivities()

    fun loadQualityPreset(): QualityPreset {
        val id = prefs.getString("quality_preset", QualityPreset.MEDIUM.id)
        return QualityPreset.entries.firstOrNull { it.id == id } ?: QualityPreset.MEDIUM
    }

    fun saveQualityPreset(preset: QualityPreset) {
        prefs.edit().putString("quality_preset", preset.id).apply()
    }

    fun loadMapStyle(): MapStylePreset {
        val id = prefs.getString("map_style", MapStylePreset.SATELLITE.id)
        return MapStylePreset.entries.firstOrNull { it.id == id } ?: MapStylePreset.SATELLITE
    }

    fun saveMapStyle(style: MapStylePreset) {
        prefs.edit().putString("map_style", style.id).apply()
    }

    fun loadRouteColorTheme(): RouteColorTheme {
        val id = prefs.getString("route_color", RouteColorTheme.NEON.id)
        return RouteColorTheme.entries.firstOrNull { it.id == id } ?: RouteColorTheme.NEON
    }

    fun saveRouteColorTheme(theme: RouteColorTheme) {
        prefs.edit().putString("route_color", theme.id).apply()
    }

    fun loadSavedGalleryNames(): Set<String> {
        return prefs.getStringSet("saved_gallery_videos", emptySet())?.toSet() ?: emptySet()
    }

    fun markSavedToGallery(fileName: String) {
        val updated = loadSavedGalleryNames().toMutableSet().apply { add(fileName) }
        prefs.edit().putStringSet("saved_gallery_videos", updated).apply()
    }

    fun isSampleVideoSeeded(): Boolean {
        return prefs.getBoolean("sample_video_seeded_puig_sat3d_v4", false)
    }

    fun markSampleVideoSeeded() {
        prefs.edit().putBoolean("sample_video_seeded_puig_sat3d_v4", true).apply()
    }

    suspend fun saveActivity(route: ImportedRoute) = withContext(Dispatchers.IO) {
        val pointsFile = File(routesDir, "${route.activityId}.json")
        pointsFile.writeText(serializePoints(route.cleanedPoints))

        val entity = ActivityEntity(
            id = route.activityId,
            name = route.name,
            fileName = route.fileName,
            createdAt = System.currentTimeMillis(),
            distanceMeters = route.stats.distanceMeters,
            elevationGainMeters = route.stats.elevationGainMeters,
            elevationLossMeters = route.stats.elevationLossMeters,
            maxElevationMeters = route.stats.maxElevationMeters,
            minElevationMeters = route.stats.minElevationMeters,
            totalTimeMillis = route.stats.totalTimeMillis,
            movingTimeMillis = route.stats.movingTimeMillis,
            averageSpeedKmh = route.stats.averageSpeedKmh,
            averagePaceMinPerKm = route.stats.averagePaceMinPerKm,
            hasElevationData = route.stats.hasElevationData,
            hasTimeData = route.stats.hasTimeData,
            rawPointCount = route.cleaningReport.rawPointCount,
            keptPointCount = route.cleaningReport.keptPointCount,
            invalidRemoved = route.cleaningReport.invalidRemoved,
            duplicatesRemoved = route.cleaningReport.duplicatesRemoved,
            gpsJumpsRemoved = route.cleaningReport.gpsJumpsRemoved,
            elevationSpikesClamped = route.cleaningReport.elevationSpikesClamped,
            totalPauseMillis = route.cleaningReport.totalPauseMillis,
            minLat = route.minLat,
            maxLat = route.maxLat,
            minLon = route.minLon,
            maxLon = route.maxLon,
            pointsJsonPath = pointsFile.absolutePath,
            photoCount = 0,
            originalGpxPath = route.originalGpxPath,
        )
        dao.insertActivity(entity)
    }

    suspend fun loadActivity(
        activityId: String,
        qualityPreset: QualityPreset,
    ): Pair<ImportedRoute, List<RoutePhoto>>? = withContext(Dispatchers.IO) {
        val entity = dao.getActivityById(activityId) ?: return@withContext null
        val pointsFile = File(entity.pointsJsonPath)
        if (!pointsFile.exists()) return@withContext null

        val points = deserializePoints(pointsFile.readText())
        if (points.size < 2) return@withContext null

        val route = ImportedRoute(
            activityId = entity.id,
            name = entity.name,
            fileName = entity.fileName,
            cleanedPoints = points,
            mapPoints = GpxCleaner.simplifyForMap(points, qualityPreset.maxMapPoints),
            stats = RouteStats(
                distanceMeters = entity.distanceMeters,
                elevationGainMeters = entity.elevationGainMeters,
                elevationLossMeters = entity.elevationLossMeters,
                maxElevationMeters = entity.maxElevationMeters,
                minElevationMeters = entity.minElevationMeters,
                totalTimeMillis = entity.totalTimeMillis,
                movingTimeMillis = entity.movingTimeMillis,
                averageSpeedKmh = entity.averageSpeedKmh,
                averagePaceMinPerKm = entity.averagePaceMinPerKm,
                hasElevationData = entity.hasElevationData,
                hasTimeData = entity.hasTimeData,
            ),
            cleaningReport = CleaningReport(
                rawPointCount = entity.rawPointCount,
                keptPointCount = entity.keptPointCount,
                invalidRemoved = entity.invalidRemoved,
                duplicatesRemoved = entity.duplicatesRemoved,
                gpsJumpsRemoved = entity.gpsJumpsRemoved,
                elevationSpikesClamped = entity.elevationSpikesClamped,
                totalPauseMillis = entity.totalPauseMillis,
            ),
            minLat = entity.minLat,
            maxLat = entity.maxLat,
            minLon = entity.minLon,
            maxLon = entity.maxLon,
            originalGpxPath = entity.originalGpxPath,
        )

        val photos = dao.getPhotosForActivityOnce(activityId)
            .filter { File(it.filePath).exists() }
            .map { it.toDomain() }

        route to photos
    }

    suspend fun deleteActivity(activityId: String) = withContext(Dispatchers.IO) {
        val entity = dao.getActivityById(activityId)
        dao.deleteActivityById(activityId)
        if (entity != null) {
            runCatching { File(entity.pointsJsonPath).delete() }
            entity.originalGpxPath?.let { runCatching { File(it).delete() } }
        }
        runCatching { File(appContext.filesDir, "photos/$activityId").deleteRecursively() }
        runCatching { File(appContext.filesDir, "audio/$activityId").deleteRecursively() }
    }

    suspend fun savePhotos(activityId: String, photos: List<RoutePhoto>) = withContext(Dispatchers.IO) {
        dao.insertPhotos(photos.map { it.toEntity() })
        val count = dao.getPhotosForActivityOnce(activityId).size
        dao.updatePhotoCount(activityId, count)
    }

    suspend fun updatePhotoPlacement(
        photoId: String,
        progress: Float?,
        source: PhotoSource,
        manualOverride: Boolean,
        isOutsideRoute: Boolean = false,
    ) = withContext(Dispatchers.IO) {
        dao.updatePhotoPlacement(
            photoId = photoId,
            progress = progress?.coerceIn(0f, 1f),
            source = source.id,
            manualOverride = manualOverride,
            isOutsideRoute = isOutsideRoute,
        )
    }

    suspend fun deletePhoto(activityId: String, photo: RoutePhoto) = withContext(Dispatchers.IO) {
        dao.deletePhotoById(photo.id)
        runCatching { File(photo.filePath).delete() }
        val count = dao.getPhotosForActivityOnce(activityId).size
        dao.updatePhotoCount(activityId, count)
    }

    suspend fun exportBackupJson(output: OutputStream): Int = withContext(Dispatchers.IO) {
        val entities = dao.getAllActivitiesOnce()
        val arr = JSONArray()
        for (entity in entities) {
            val ptsFile = File(entity.pointsJsonPath)
            val pointsStr = if (ptsFile.exists()) ptsFile.readText() else "[]"
            val obj = JSONObject().apply {
                put("name", entity.name)
                put("fileName", entity.fileName)
                put("createdAt", entity.createdAt)
                put("distanceMeters", entity.distanceMeters)
                put("elevationGainMeters", entity.elevationGainMeters ?: JSONObject.NULL)
                put("elevationLossMeters", entity.elevationLossMeters ?: JSONObject.NULL)
                put("maxElevationMeters", entity.maxElevationMeters ?: JSONObject.NULL)
                put("minElevationMeters", entity.minElevationMeters ?: JSONObject.NULL)
                put("totalTimeMillis", entity.totalTimeMillis ?: JSONObject.NULL)
                put("movingTimeMillis", entity.movingTimeMillis ?: JSONObject.NULL)
                put("averageSpeedKmh", entity.averageSpeedKmh ?: JSONObject.NULL)
                put("averagePaceMinPerKm", entity.averagePaceMinPerKm ?: JSONObject.NULL)
                put("hasElevationData", entity.hasElevationData)
                put("hasTimeData", entity.hasTimeData)
                put("rawPointCount", entity.rawPointCount)
                put("keptPointCount", entity.keptPointCount)
                put("invalidRemoved", entity.invalidRemoved)
                put("duplicatesRemoved", entity.duplicatesRemoved)
                put("gpsJumpsRemoved", entity.gpsJumpsRemoved)
                put("elevationSpikesClamped", entity.elevationSpikesClamped)
                put("totalPauseMillis", entity.totalPauseMillis)
                put("minLat", entity.minLat)
                put("maxLat", entity.maxLat)
                put("minLon", entity.minLon)
                put("maxLon", entity.maxLon)
                put("points", JSONArray(pointsStr))
            }
            arr.put(obj)
        }
        val root = JSONObject().apply {
            put("app", "Video3D")
            put("version", 2)
            put("exportedAt", System.currentTimeMillis())
            put("activities", arr)
        }
        output.bufferedWriter().use { it.write(root.toString()) }
        entities.size
    }

    suspend fun importBackupJson(input: InputStream): BackupImportResult = withContext(Dispatchers.IO) {
        val text = input.bufferedReader().use { it.readText() }
        val root = JSONObject(text)
        val appName = root.optString("app", "")
        val version = if (root.has("version") && !root.isNull("version")) root.optInt("version", -1) else -1
        if (appName != "Video3D" || version !in 1..2) {
            error("El archivo de copia no tiene una versión válida de Video3D (se esperaba versión 1 o 2).")
        }
        val arr = root.optJSONArray("activities") ?: error("El archivo no es una copia válida de Video3D.")

        data class ActivityKey(val name: String, val distanceMeters: Double, val createdAt: Long)

        val existingKeys = dao.getAllActivitiesOnce()
            .map { ActivityKey(it.name, it.distanceMeters, it.createdAt) }
            .toMutableList()

        var importedCount = 0
        var skippedDuplicates = 0

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val ptsArr = obj.optJSONArray("points") ?: continue
            val points = deserializePoints(ptsArr.toString())
            if (points.size < 2) continue

            val name = obj.optString("name", "Ruta restaurada")
            val createdAt = obj.optLong("createdAt", System.currentTimeMillis())
            val distanceMeters = obj.optDouble("distanceMeters", 0.0)
            val isDuplicate = existingKeys.any {
                it.name == name && it.createdAt == createdAt && abs(it.distanceMeters - distanceMeters) < 0.01
            }
            if (isDuplicate) {
                skippedDuplicates++
                continue
            }

            val newId = UUID.randomUUID().toString()
            val pointsFile = File(routesDir, "$newId.json")
            pointsFile.writeText(serializePoints(points))

            val entity = ActivityEntity(
                id = newId,
                name = name,
                fileName = obj.optString("fileName", "ruta.gpx"),
                createdAt = createdAt,
                distanceMeters = distanceMeters,
                elevationGainMeters = obj.optNullableDouble("elevationGainMeters"),
                elevationLossMeters = obj.optNullableDouble("elevationLossMeters"),
                maxElevationMeters = obj.optNullableDouble("maxElevationMeters"),
                minElevationMeters = obj.optNullableDouble("minElevationMeters"),
                totalTimeMillis = obj.optNullableLong("totalTimeMillis"),
                movingTimeMillis = obj.optNullableLong("movingTimeMillis"),
                averageSpeedKmh = obj.optNullableDouble("averageSpeedKmh"),
                averagePaceMinPerKm = obj.optNullableDouble("averagePaceMinPerKm"),
                hasElevationData = obj.optBoolean("hasElevationData", false),
                hasTimeData = obj.optBoolean("hasTimeData", false),
                rawPointCount = obj.optInt("rawPointCount", points.size),
                keptPointCount = obj.optInt("keptPointCount", points.size),
                invalidRemoved = obj.optInt("invalidRemoved", 0),
                duplicatesRemoved = obj.optInt("duplicatesRemoved", 0),
                gpsJumpsRemoved = obj.optInt("gpsJumpsRemoved", 0),
                elevationSpikesClamped = obj.optInt("elevationSpikesClamped", 0),
                totalPauseMillis = obj.optLong("totalPauseMillis", 0L),
                minLat = obj.optDouble("minLat", points.minOf { it.latitude }),
                maxLat = obj.optDouble("maxLat", points.maxOf { it.latitude }),
                minLon = obj.optDouble("minLon", points.minOf { it.longitude }),
                maxLon = obj.optDouble("maxLon", points.maxOf { it.longitude }),
                pointsJsonPath = pointsFile.absolutePath,
                photoCount = 0,
                originalGpxPath = null,
            )
            dao.insertActivity(entity)
            existingKeys.add(ActivityKey(name, distanceMeters, createdAt))
            importedCount++
        }
        BackupImportResult(importedCount = importedCount, skippedDuplicates = skippedDuplicates)
    }

    private fun serializePoints(points: List<GpxPoint>): String {
        val arr = JSONArray()
        for (pt in points) {
            val item = JSONArray()
            item.put(pt.latitude)
            item.put(pt.longitude)
            item.put(pt.elevationMeters ?: JSONObject.NULL)
            item.put(pt.timeEpochMillis ?: JSONObject.NULL)
            arr.put(item)
        }
        return arr.toString()
    }

    private fun deserializePoints(json: String): List<GpxPoint> {
        val arr = JSONArray(json)
        val result = ArrayList<GpxPoint>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONArray(i) ?: continue
            if (item.length() < 2) continue
            val lat = item.optDouble(0)
            val lon = item.optDouble(1)
            val ele = if (item.length() > 2 && !item.isNull(2)) item.optDouble(2) else null
            val time = if (item.length() > 3 && !item.isNull(3)) item.optLong(3) else null
            if (lat.isFinite() && lon.isFinite()) {
                result.add(GpxPoint(lat, lon, ele, time))
            }
        }
        return result
    }

    private fun PhotoEntity.toDomain(): RoutePhoto = RoutePhoto(
        id = id,
        activityId = activityId,
        filePath = filePath,
        label = label,
        latitude = latitude,
        longitude = longitude,
        takenAtMillis = takenAtMillis,
        routeProgress = routeProgress,
        source = PhotoSource.entries.firstOrNull { it.id == source } ?: PhotoSource.PENDING_MANUAL,
        manualOverride = manualOverride,
        distanceFromRouteMeters = distanceFromRouteMeters,
        isOutsideRoute = isOutsideRoute,
    )

    private fun RoutePhoto.toEntity(): PhotoEntity = PhotoEntity(
        id = id,
        activityId = activityId,
        filePath = filePath,
        label = label,
        latitude = latitude,
        longitude = longitude,
        takenAtMillis = takenAtMillis,
        routeProgress = routeProgress,
        source = source.id,
        manualOverride = manualOverride,
        distanceFromRouteMeters = distanceFromRouteMeters,
        isOutsideRoute = isOutsideRoute,
    )

    private fun JSONObject.optNullableDouble(key: String): Double? =
        if (has(key) && !isNull(key)) optDouble(key).takeIf { it.isFinite() } else null

    private fun JSONObject.optNullableLong(key: String): Long? =
        if (has(key) && !isNull(key)) optLong(key) else null
}
