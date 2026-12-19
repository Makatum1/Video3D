package com.example.ui

import android.app.Application
import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ActiveSheet
import com.example.data.AudioTrack
import com.example.data.AudioTrackManager
import com.example.data.ExportOptions
import com.example.data.ExportStatus
import com.example.data.FlyoverSpeed
import com.example.data.FlyoverTimeline
import com.example.data.GpxCleaner
import com.example.data.GpxParser
import com.example.data.ImportedRoute
import com.example.data.MapEngineStatus
import com.example.data.MapStylePreset
import com.example.data.MapboxConfig
import com.example.data.PhotoExifManager
import com.example.data.PhotoSource
import com.example.data.QualityPreset
import com.example.data.RouteColorTheme
import com.example.data.RoutePhoto
import com.example.data.RouteStatsCalculator
import com.example.data.Video3DUiState
import com.example.data.VideoExporter
import com.example.data.db.ActivityEntity
import com.example.data.db.Video3DRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.abs

/**
 * ViewModel principal de Video3D (Relive 3D):
 * conserva el GPX original intacto, ubica fotos por EXIF/hora o ubicación manual override,
 * analiza canción MP3/WAV/M4A (waveform + beats), evita solapamiento de billboards y exporta MP4 con audio.
 */
class Video3DViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = Video3DRepository(application)
    private var exportJob: Job? = null
    private var pendingExportSnapshot: Bitmap? = null
    private var waitingForSnapshot = false

    val savedActivities: StateFlow<List<ActivityEntity>> = repository.allActivities
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _uiState = MutableStateFlow(
        Video3DUiState(
            qualityPreset = repository.loadQualityPreset(),
            mapStyle = repository.loadMapStyle(),
            routeColorTheme = repository.loadRouteColorTheme(),
        ),
    )
    val uiState: StateFlow<Video3DUiState> = _uiState.asStateFlow()

    val hasValidMapboxToken: Boolean
        get() = MapboxConfig.hasValidToken()

    val mapboxToken: String
        get() = MapboxConfig.getAccessToken()

    fun importGpx(uri: Uri) {
        if (_uiState.value.isImporting) return
        val appContext = getApplication<Application>()

        _uiState.update { it.copy(isImporting = true, importError = null, isPlaying = false) }

        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = appContext.contentResolver
                    val fileName = queryFileName(resolver, uri) ?: "ruta.gpx"
                    val activityId = UUID.randomUUID().toString()

                    // Conservar copia exacta e intacta del GPX original antes de parsear/limpiar.
                    val rawGpxFile = File(repository.rawGpxDir, "$activityId.gpx")
                    resolver.openInputStream(uri)?.use { stream ->
                        FileOutputStream(rawGpxFile).use { out -> stream.copyTo(out) }
                    } ?: error("No se pudo abrir el archivo GPX.")

                    if (!rawGpxFile.exists() || rawGpxFile.length() == 0L) {
                        error("El archivo GPX está vacío.")
                    }

                    val rawGpx = FileInputStream(rawGpxFile).use { GpxParser.parse(it) }
                    if (rawGpx.points.isEmpty()) error("El archivo GPX no contiene puntos de ruta válidos.")

                    val cleaned = GpxCleaner.clean(rawGpx.points)
                    if (cleaned.cleanedPoints.size < 2) {
                        error("Después de limpiar los errores de GPS no quedan suficientes puntos válidos.")
                    }

                    val stats = RouteStatsCalculator.calculate(cleaned.cleanedPoints)
                    val preset = _uiState.value.qualityPreset
                    val mapPoints = GpxCleaner.simplifyForMap(cleaned.cleanedPoints, preset.maxMapPoints)

                    val displayName = rawGpx.name?.takeIf { it.isNotBlank() }
                        ?: fileName.removeSuffix(".gpx").removeSuffix(".GPX").ifBlank { "Ruta sin nombre" }

                    val route = ImportedRoute(
                        activityId = activityId,
                        name = displayName,
                        fileName = fileName,
                        cleanedPoints = cleaned.cleanedPoints,
                        mapPoints = mapPoints,
                        stats = stats,
                        cleaningReport = cleaned.report,
                        minLat = cleaned.cleanedPoints.minOf { it.latitude },
                        maxLat = cleaned.cleanedPoints.maxOf { it.latitude },
                        minLon = cleaned.cleanedPoints.minOf { it.longitude },
                        maxLon = cleaned.cleanedPoints.maxOf { it.longitude },
                        originalGpxPath = rawGpxFile.absolutePath,
                    )
                    repository.saveActivity(route)
                    route to FlyoverTimeline.build(route)
                }
            }

            result.onSuccess { (route, timeline) ->
                _uiState.update {
                    it.copy(
                        route = route,
                        timeline = timeline,
                        photos = emptyList(),
                        activePhotoCards = emptyList(),
                        selectedPhotoIdForManualEdit = null,
                        audioTrack = null,
                        isImporting = false,
                        importError = null,
                        mapStatus = resolveInitialMapStatus(),
                        activeSheet = ActiveSheet.NONE,
                        showCleaningDetails = false,
                        recenterNonce = it.recenterNonce + 1,
                        isPlaying = false,
                        progress = 0f,
                        followCamera = true,
                        currentSample = timeline.sampleAt(0f),
                        exportStatus = ExportStatus.Idle,
                        statusMessage = "GPX original guardado sin modificar.",
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isImporting = false, importError = err.message ?: "Error al procesar el archivo GPX.")
                }
            }
        }
    }

    fun openSavedActivity(activityId: String) {
        viewModelScope.launch {
            val loaded = repository.loadActivity(activityId, _uiState.value.qualityPreset) ?: run {
                _uiState.update { it.copy(statusMessage = "No se pudo abrir esta actividad.") }
                return@launch
            }
            val (route, photos) = loaded
            val timeline = FlyoverTimeline.build(route)
            val durationMs = _uiState.value.exportOptions.resolvedDurationSeconds(route) * 1000L
            _uiState.update {
                it.copy(
                    route = route,
                    timeline = timeline,
                    photos = photos,
                    activePhotoCards = findActivePhotos(photos, 0f, null, durationMs),
                    selectedPhotoIdForManualEdit = null,
                    audioTrack = null,
                    mapStatus = resolveInitialMapStatus(),
                    activeSheet = ActiveSheet.NONE,
                    isPlaying = false,
                    progress = 0f,
                    followCamera = true,
                    recenterNonce = it.recenterNonce + 1,
                    currentSample = timeline.sampleAt(0f),
                    exportStatus = ExportStatus.Idle,
                )
            }
        }
    }

    fun deleteSavedActivity(activityId: String) {
        viewModelScope.launch {
            repository.deleteActivity(activityId)
            _uiState.update { state ->
                if (state.route?.activityId == activityId) {
                    state.copy(
                        route = null,
                        timeline = null,
                        photos = emptyList(),
                        activePhotoCards = emptyList(),
                        selectedPhotoIdForManualEdit = null,
                        audioTrack = null,
                        isPlaying = false,
                        progress = 0f,
                        currentSample = null,
                    )
                } else {
                    state
                }
            }
        }
    }

    // --- Fotos EXIF y ubicación manual (Relive 3D) ---

    fun importPhotos(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val state = _uiState.value
        val route = state.route ?: return
        val timeline = state.timeline ?: return

        _uiState.update { it.copy(isImportingPhotos = true) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                PhotoExifManager.importPhotos(
                    context = getApplication(),
                    uris = uris,
                    route = route,
                    timeline = timeline,
                )
            }
            if (result.photos.isNotEmpty()) {
                repository.savePhotos(route.activityId, result.photos)
            }
            val summary = buildString {
                append("${result.photos.size} foto(s) · GPS: ${result.matchedByGps}, Hora: ${result.matchedByTime}")
                if (result.pendingManual > 0) append(", Pendientes: ${result.pendingManual}")
                if (result.outsideRouteWarnings > 0) append(", Fuera de ruta: ${result.outsideRouteWarnings}")
            }
            val durationMs = state.exportOptions.resolvedDurationSeconds(route) * 1000L
            _uiState.update { cur ->
                val merged = (cur.photos + result.photos).sortedWith(
                    compareBy<RoutePhoto> { it.routeProgress ?: Float.MAX_VALUE }.thenBy { it.label },
                )
                cur.copy(
                    photos = merged,
                    activePhotoCards = findActivePhotos(merged, cur.progress, cur.audioTrack, durationMs),
                    isImportingPhotos = false,
                    statusMessage = summary,
                )
            }
        }
    }

    fun selectPhotoForManualEdit(photoId: String?) {
        _uiState.update { it.copy(selectedPhotoIdForManualEdit = photoId) }
    }

    fun saveManualPhotoPlacement(photoId: String, progress: Float) {
        val clamped = progress.coerceIn(0f, 1f)
        val state = _uiState.value
        val durationMs = state.exportOptions.resolvedDurationSeconds(state.route) * 1000L
        _uiState.update { cur ->
            val updated = cur.photos.map {
                if (it.id == photoId) {
                    it.copy(
                        routeProgress = clamped,
                        source = PhotoSource.MANUAL,
                        manualOverride = true,
                        isOutsideRoute = false,
                    )
                } else {
                    it
                }
            }.sortedWith(compareBy<RoutePhoto> { it.routeProgress ?: Float.MAX_VALUE }.thenBy { it.label })
            cur.copy(
                photos = updated,
                selectedPhotoIdForManualEdit = null,
                activePhotoCards = findActivePhotos(updated, cur.progress, cur.audioTrack, durationMs),
                statusMessage = "Ubicación manual guardada (override sobre EXIF).",
            )
        }
        viewModelScope.launch {
            repository.updatePhotoPlacement(
                photoId = photoId,
                progress = clamped,
                source = PhotoSource.MANUAL,
                manualOverride = true,
                isOutsideRoute = false,
            )
        }
    }

    fun toggleFocusCameraOnPhotos(enabled: Boolean) {
        _uiState.update { it.copy(focusCameraOnPhotos = enabled) }
    }

    fun deletePhoto(photo: RoutePhoto) {
        val state = _uiState.value
        val activityId = state.route?.activityId ?: return
        val durationMs = state.exportOptions.resolvedDurationSeconds(state.route) * 1000L
        viewModelScope.launch {
            repository.deletePhoto(activityId, photo)
            _uiState.update { cur ->
                val remaining = cur.photos.filterNot { it.id == photo.id }
                cur.copy(
                    photos = remaining,
                    selectedPhotoIdForManualEdit = if (cur.selectedPhotoIdForManualEdit == photo.id) null else cur.selectedPhotoIdForManualEdit,
                    activePhotoCards = findActivePhotos(remaining, cur.progress, cur.audioTrack, durationMs),
                )
            }
        }
    }

    // --- Canción sincronizada (MP3 / WAV / M4A) ---

    fun importAudio(uri: Uri) {
        val route = _uiState.value.route ?: run {
            _uiState.update { it.copy(statusMessage = "Importa primero un archivo GPX antes de añadir música.") }
            return
        }
        _uiState.update { it.copy(isAnalyzingAudio = true) }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { AudioTrackManager.importAudio(getApplication(), uri, route.activityId) }
            }
            res.onSuccess { track ->
                // Limpiar canción anterior si existía
                _uiState.value.audioTrack?.let { old -> runCatching { File(old.filePath).delete() } }
                val durationMs = _uiState.value.exportOptions.resolvedDurationSeconds(route) * 1000L
                _uiState.update { cur ->
                    cur.copy(
                        audioTrack = track,
                        isAnalyzingAudio = false,
                        activePhotoCards = findActivePhotos(cur.photos, cur.progress, track, durationMs),
                        statusMessage = "Canción cargada (${track.beatTimestampsMs.size} beats detectados).",
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isAnalyzingAudio = false,
                        statusMessage = err.message ?: "No se pudo importar la canción.",
                    )
                }
            }
        }
    }

    fun updateAudioTrack(track: AudioTrack) {
        val durationMs = _uiState.value.exportOptions.resolvedDurationSeconds(_uiState.value.route) * 1000L
        _uiState.update { cur ->
            cur.copy(
                audioTrack = track,
                activePhotoCards = findActivePhotos(cur.photos, cur.progress, track, durationMs),
            )
        }
    }

    fun removeAudio() {
        val old = _uiState.value.audioTrack ?: return
        runCatching { File(old.filePath).delete() }
        val durationMs = _uiState.value.exportOptions.resolvedDurationSeconds(_uiState.value.route) * 1000L
        _uiState.update { cur ->
            cur.copy(
                audioTrack = null,
                activePhotoCards = findActivePhotos(cur.photos, cur.progress, null, durationMs),
                statusMessage = "Canción eliminada.",
            )
        }
    }

    // --- Exportación MP4 (1080p / 4K / 720p + audio opcional) ---

    fun updateExportOptions(options: ExportOptions) {
        _uiState.update { it.copy(exportOptions = options) }
    }

    fun beginExportWithOptionalSnapshot(onNeedMapSnapshot: () -> Unit) {
        val state = _uiState.value
        if (state.exportStatus is ExportStatus.Encoding) return
        if (state.route == null) {
            _uiState.update { it.copy(statusMessage = "Importa un GPX antes de exportar.") }
            return
        }
        val canSnapshot = hasValidMapboxToken &&
            state.mapStatus is MapEngineStatus.Ready &&
            state.exportOptions.useMapSnapshotBackground
        if (canSnapshot) {
            waitingForSnapshot = true
            _uiState.update { it.copy(exportStatus = ExportStatus.Encoding(0.01f, "Capturando mapa satélite…")) }
            onNeedMapSnapshot()
        } else {
            runExportJob(null)
        }
    }

    fun onMapSnapshotCaptured(snapshot: Bitmap?) {
        if (!waitingForSnapshot) {
            snapshot?.recycle()
            return
        }
        waitingForSnapshot = false
        pendingExportSnapshot?.recycle()
        pendingExportSnapshot = snapshot
        runExportJob(snapshot)
    }

    private fun runExportJob(snapshot: Bitmap?) {
        val state = _uiState.value
        val route = state.route ?: return
        val timeline = state.timeline ?: return

        exportJob?.cancel()
        exportJob = viewModelScope.launch {
            _uiState.update { it.copy(isPlaying = false, exportStatus = ExportStatus.Encoding(0.02f, "Iniciando codificador…")) }
            try {
                val result = VideoExporter.exportFlyoverMp4(
                    context = getApplication(),
                    route = route,
                    timeline = timeline,
                    photos = state.photos,
                    audioTrack = state.audioTrack,
                    focusCameraOnPhotos = state.focusCameraOnPhotos,
                    options = state.exportOptions,
                    colorTheme = state.routeColorTheme,
                    qualityPreset = state.qualityPreset,
                    backgroundSnapshot = snapshot,
                    onProgress = { pct, msg ->
                        _uiState.update { it.copy(exportStatus = ExportStatus.Encoding(pct, msg)) }
                    },
                )
                val note = if (state.optionsIncludesAudioButFailed(result.includedAudio)) {
                    "MP4 generado sin música (el códec de audio falló en este dispositivo)."
                } else {
                    null
                }
                _uiState.update {
                    it.copy(
                        exportStatus = ExportStatus.Success(
                            filePath = result.file.absolutePath,
                            fileName = result.file.name,
                            sizeBytes = result.file.length(),
                            includedAudio = result.includedAudio,
                        ),
                        statusMessage = note ?: it.statusMessage,
                    )
                }
            } catch (_: CancellationException) {
                _uiState.update { it.copy(exportStatus = ExportStatus.Idle, statusMessage = "Exportación cancelada.") }
            } catch (err: Throwable) {
                _uiState.update {
                    it.copy(
                        exportStatus = ExportStatus.Error(
                            "No se pudo exportar (${err.message ?: "error de codificador"}). Prueba con 1080p o 720p.",
                        ),
                    )
                }
            } finally {
                snapshot?.recycle()
                pendingExportSnapshot = null
            }
        }
    }

    private fun Video3DUiState.optionsIncludesAudioButFailed(included: Boolean): Boolean =
        exportOptions.includeAudio && audioTrack != null && !included

    fun cancelExport() {
        waitingForSnapshot = false
        exportJob?.cancel()
        exportJob = null
        _uiState.update { it.copy(exportStatus = ExportStatus.Idle) }
    }

    fun saveExportedVideoToGallery() {
        val success = _uiState.value.exportStatus as? ExportStatus.Success ?: return
        viewModelScope.launch {
            val saved = VideoExporter.saveToGallery(getApplication(), File(success.filePath))
            if (saved) {
                _uiState.update {
                    it.copy(
                        exportStatus = success.copy(savedToGallery = true),
                        statusMessage = "Vídeo guardado en Movies/Video3D.",
                    )
                }
            } else {
                _uiState.update { it.copy(statusMessage = "No se pudo guardar en la galería. Usa Compartir.") }
            }
        }
    }

    fun shareExportedVideo() {
        val success = _uiState.value.exportStatus as? ExportStatus.Success ?: return
        runCatching {
            VideoExporter.shareVideo(getApplication(), File(success.filePath))
        }.onFailure {
            _uiState.update { it.copy(statusMessage = "No se pudo abrir la hoja de compartir.") }
        }
    }

    // --- Historial, copia de seguridad y estilos ---

    fun updateHistoryQuery(query: String) {
        _uiState.update { it.copy(historyQuery = query) }
    }

    fun exportBackupToUri(uri: Uri) {
        viewModelScope.launch {
            val count = runCatching {
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    repository.exportBackupJson(out)
                } ?: 0
            }.getOrElse {
                _uiState.update { s -> s.copy(statusMessage = "Error al exportar copia: ${it.message}") }
                return@launch
            }
            _uiState.update { it.copy(statusMessage = "Copia exportada ($count rutas; sin archivos binarios).") }
        }
    }

    fun importBackupFromUri(uri: Uri) {
        viewModelScope.launch {
            val count = runCatching {
                getApplication<Application>().contentResolver.openInputStream(uri)?.use { input ->
                    repository.importBackupJson(input)
                } ?: 0
            }.getOrElse {
                _uiState.update { s -> s.copy(statusMessage = "Error al restaurar copia: ${it.message}") }
                return@launch
            }
            _uiState.update { it.copy(statusMessage = "Restauradas $count rutas desde la copia JSON.") }
        }
    }

    fun selectQuality(preset: QualityPreset) {
        repository.saveQualityPreset(preset)
        _uiState.update { state ->
            val updatedRoute = state.route?.let { current ->
                current.copy(mapPoints = GpxCleaner.simplifyForMap(current.cleanedPoints, preset.maxMapPoints))
            }
            val updatedTimeline = updatedRoute?.let { FlyoverTimeline.build(it) }
            state.copy(
                qualityPreset = preset,
                route = updatedRoute,
                timeline = updatedTimeline,
                currentSample = updatedTimeline?.sampleAt(state.progress),
            )
        }
    }

    fun selectMapStyle(style: MapStylePreset) {
        repository.saveMapStyle(style)
        _uiState.update { it.copy(mapStyle = style) }
    }

    fun selectRouteColorTheme(theme: RouteColorTheme) {
        repository.saveRouteColorTheme(theme)
        _uiState.update { it.copy(routeColorTheme = theme) }
    }

    // --- Controles de reproducción ---

    fun togglePlayPause() {
        _uiState.update { state ->
            val timeline = state.timeline ?: return@update state
            if (state.isPlaying) {
                state.copy(isPlaying = false)
            } else {
                val restartProgress = if (state.progress >= 0.999f) 0f else state.progress
                val durationMs = state.exportOptions.resolvedDurationSeconds(state.route) * 1000L
                state.copy(
                    isPlaying = true,
                    progress = restartProgress,
                    followCamera = true,
                    currentSample = timeline.sampleAt(restartProgress),
                    activePhotoCards = findActivePhotos(state.photos, restartProgress, state.audioTrack, durationMs),
                )
            }
        }
    }

    fun setPlaybackSpeed(speed: FlyoverSpeed) {
        _uiState.update { it.copy(playbackSpeed = speed) }
    }

    fun seekTo(rawProgress: Float) {
        _uiState.update { state ->
            val timeline = state.timeline ?: return@update state
            val clamped = rawProgress.coerceIn(0f, 1f)
            val durationMs = state.exportOptions.resolvedDurationSeconds(state.route) * 1000L
            state.copy(
                progress = clamped,
                currentSample = timeline.sampleAt(clamped),
                activePhotoCards = findActivePhotos(state.photos, clamped, state.audioTrack, durationMs),
            )
        }
    }

    fun jumpByFraction(delta: Float) = seekTo(_uiState.value.progress + delta)

    fun toggleFollowCamera() {
        _uiState.update { it.copy(followCamera = !it.followCamera) }
    }

    fun onUserMovedCamera() {
        _uiState.update { if (it.followCamera) it.copy(followCamera = false) else it }
    }

    fun advanceFrame(deltaSeconds: Float) {
        _uiState.update { state ->
            if (!state.isPlaying) return@update state
            val timeline = state.timeline ?: return@update state.copy(isPlaying = false)
            val safeDelta = deltaSeconds.coerceIn(0f, 0.25f)
            val durationSec = state.exportOptions.resolvedDurationSeconds(state.route).toFloat().coerceAtLeast(15f)
            val nextProgress = (state.progress + (safeDelta * state.playbackSpeed.multiplier) / durationSec)
                .coerceIn(0f, 1f)
            state.copy(
                progress = nextProgress,
                isPlaying = nextProgress < 1f,
                currentSample = timeline.sampleAt(nextProgress),
                activePhotoCards = findActivePhotos(state.photos, nextProgress, state.audioTrack, (durationSec * 1000f).toLong()),
            )
        }
    }

    fun onMapStatusChanged(status: MapEngineStatus) {
        _uiState.update { it.copy(mapStatus = status) }
    }

    fun openSheet(sheet: ActiveSheet) {
        _uiState.update {
            it.copy(
                activeSheet = sheet,
                isPlaying = if (sheet == ActiveSheet.EXPORT) false else it.isPlaying,
            )
        }
    }

    fun closeSheet() {
        _uiState.update { it.copy(activeSheet = ActiveSheet.NONE, selectedPhotoIdForManualEdit = null) }
    }

    fun toggleCleaningDetails() {
        _uiState.update { it.copy(showCleaningDetails = !it.showCleaningDetails) }
    }

    fun recenterRoute() {
        _uiState.update { it.copy(followCamera = false, recenterNonce = it.recenterNonce + 1) }
    }

    fun retryMap() {
        _uiState.update {
            it.copy(mapStatus = resolveInitialMapStatus(), mapRetryNonce = it.mapRetryNonce + 1)
        }
    }

    fun dismissError() {
        _uiState.update { it.copy(importError = null) }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    /**
     * Devuelve hasta 3 fotos ubicadas cercanas al progreso actual ordenadas cronológicamente
     * para evitar que se solapen visualmente (aplicando beat sync si está activado).
     */
    private fun findActivePhotos(
        photos: List<RoutePhoto>,
        progress: Float,
        audioTrack: AudioTrack?,
        videoDurationMs: Long,
    ): List<RoutePhoto> {
        if (photos.isEmpty()) return emptyList()
        return photos
            .filter { it.isPlaced }
            .mapNotNull { photo ->
                val raw = photo.routeProgress ?: return@mapNotNull null
                val trigger = AudioTrackManager.snapProgressToBeat(raw, audioTrack, videoDurationMs)
                if (abs(trigger - progress) <= PHOTO_TRIGGER_WINDOW) photo to trigger else null
            }
            .sortedBy { it.second }
            .take(3)
            .map { it.first }
    }

    private fun resolveInitialMapStatus(): MapEngineStatus {
        val ctx = getApplication<Application>()
        return when {
            !MapboxConfig.hasValidToken() -> MapEngineStatus.MissingToken
            !MapboxConfig.isNetworkAvailable(ctx) -> MapEngineStatus.Offline
            else -> MapEngineStatus.Loading
        }
    }

    private fun queryFileName(resolver: ContentResolver, uri: Uri): String? {
        return try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val PHOTO_TRIGGER_WINDOW = 0.052f
    }
}
