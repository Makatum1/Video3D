package com.example.ui

import android.app.Application
import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ActiveSheet
import com.example.data.AudioTrack
import com.example.data.AudioTrackManager
import com.example.data.ExportOptions
import com.example.data.ExportStatus
import com.example.data.ExportedVideoItem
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
import com.example.data.PlaybackState
import com.example.data.QualityPreset
import com.example.data.RouteColorTheme
import com.example.data.RoutePhoto
import com.example.data.RouteStatsCalculator
import com.example.data.SamplePuigCampana
import com.example.data.Video3DUiState
import com.example.data.VideoExporter
import com.example.data.db.ActivityEntity
import com.example.data.db.Video3DRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
    private var snapshotTimeoutJob: Job? = null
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

    private val _playbackState = MutableStateFlow(PlaybackState())
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private var openActivityJob: Job? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            if (!repository.isSampleVideoSeeded()) {
                if (VideoExporter.seedSampleVideo(application) != null) {
                    repository.markSampleVideoSeeded()
                }
            }
            VideoExporter.pruneOldExports(application, keepLast = 3)
            refreshExportedVideosInternal()
        }
    }

    val hasValidMapboxToken: Boolean
        get() = MapboxConfig.hasValidToken()

    val mapboxToken: String
        get() = MapboxConfig.getAccessToken()

    fun importGpx(uri: Uri) {
        if (_uiState.value.isImporting) return
        val appContext = getApplication<Application>()

        _uiState.update { it.copy(isImporting = true, importError = null, isPlaying = false) }

        viewModelScope.launch {
            var rawGpxFile: File? = null
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = appContext.contentResolver
                    val fileName = queryFileName(resolver, uri) ?: "ruta.gpx"
                    val activityId = UUID.randomUUID().toString()

                    // Conservar copia exacta e intacta del GPX original antes de parsear/limpiar.
                    val gpxFile = File(repository.rawGpxDir, "$activityId.gpx")
                    rawGpxFile = gpxFile
                    resolver.openInputStream(uri)?.use { stream ->
                        FileOutputStream(gpxFile).use { out -> stream.copyTo(out) }
                    } ?: error("No se pudo abrir el archivo GPX.")

                    if (!gpxFile.exists() || gpxFile.length() == 0L) {
                        error("El archivo GPX está vacío.")
                    }

                    val rawGpx = FileInputStream(gpxFile).use { GpxParser.parse(it) }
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
                        originalGpxPath = gpxFile.absolutePath,
                    )
                    repository.saveActivity(route)
                    route to FlyoverTimeline.build(route)
                }
            }

            result.onSuccess { (route, timeline) ->
                deleteAudioFile(_uiState.value.audioTrack)
                _playbackState.value = PlaybackState(progress = 0f, currentSample = timeline.sampleAt(0f))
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
                        followCamera = true,
                        exportStatus = ExportStatus.Idle,
                        statusMessage = "GPX original guardado sin modificar.",
                    )
                }
            }.onFailure { err ->
                rawGpxFile?.let { file ->
                    withContext(Dispatchers.IO) { runCatching { file.delete() } }
                }
                _uiState.update {
                    it.copy(isImporting = false, importError = err.message ?: "Error al procesar el archivo GPX.")
                }
            }
        }
    }

    fun openSamplePuigCampanaRoute() {
        val preset = _uiState.value.qualityPreset
        val route = SamplePuigCampana.buildSampleRoute(preset)
        val timeline = FlyoverTimeline.build(route)
        deleteAudioFile(_uiState.value.audioTrack)
        _playbackState.value = PlaybackState(progress = 0f, currentSample = timeline.sampleAt(0f))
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
                followCamera = true,
                exportStatus = ExportStatus.Idle,
                statusMessage = "Ruta aproximada del Puig Campana (puedes importar el GPX exacto de Wikiloc).",
            )
        }
    }

    fun openSavedActivity(activityId: String) {
        openActivityJob?.cancel()
        openActivityJob = viewModelScope.launch {
            val loaded = repository.loadActivity(activityId, _uiState.value.qualityPreset) ?: run {
                _uiState.update { it.copy(statusMessage = "No se pudo abrir esta actividad.") }
                return@launch
            }
            val (route, photos) = loaded
            deleteAudioFile(_uiState.value.audioTrack)
            val timeline = FlyoverTimeline.build(route)
            val durationMs = _uiState.value.exportOptions.resolvedDurationSeconds(route, _uiState.value.playbackSpeed) * 1000L
            _playbackState.value = PlaybackState(progress = 0f, currentSample = timeline.sampleAt(0f))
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
                    followCamera = true,
                    recenterNonce = it.recenterNonce + 1,
                    exportStatus = ExportStatus.Idle,
                )
            }
        }
    }

    fun deleteSavedActivity(activityId: String) {
        viewModelScope.launch {
            val isActiveRoute = _uiState.value.route?.activityId == activityId
            if (isActiveRoute) {
                deleteAudioFile(_uiState.value.audioTrack)
            }
            repository.deleteActivity(activityId)
            if (isActiveRoute) {
                _playbackState.value = PlaybackState()
            }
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
                    )
                } else {
                    state
                }
            }
        }
    }

    /** Vuelve a la pantalla principal cerrando la ruta activa sin salir de la aplicación. */
    fun returnToHome() {
        openActivityJob?.cancel()
        openActivityJob = null
        exportJob?.cancel()
        exportJob = null
        waitingForSnapshot = false
        snapshotTimeoutJob?.cancel()
        snapshotTimeoutJob = null
        pendingExportSnapshot?.recycle()
        pendingExportSnapshot = null
        deleteAudioFile(_uiState.value.audioTrack)
        _playbackState.value = PlaybackState()
        _uiState.update { state ->
            state.copy(
                route = null,
                timeline = null,
                photos = emptyList(),
                activePhotoCards = emptyList(),
                selectedPhotoIdForManualEdit = null,
                audioTrack = null,
                isPlaying = false,
                activeSheet = ActiveSheet.NONE,
                exportStatus = ExportStatus.Idle,
            )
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
            try {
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
                val firstNeedingPlacement = result.photos.firstOrNull { !it.isPlaced || it.isOutsideRoute }
                val summary = buildString {
                    if (firstNeedingPlacement != null) {
                        if (!firstNeedingPlacement.isPlaced) {
                            append("Sin ubicación exacta: elige en el mapa dónde va «${firstNeedingPlacement.label}».")
                        } else {
                            append("Foto fuera de ruta: confirma o ajusta dónde va «${firstNeedingPlacement.label}».")
                        }
                    } else {
                        append("${result.photos.size} foto(s) ubicada(s) · GPS: ${result.matchedByGps}, Hora: ${result.matchedByTime}")
                        if (result.assumedTimeZoneWarnings > 0) append(", TZ asumida: ${result.assumedTimeZoneWarnings}")
                    }
                }
                val durationMs = state.exportOptions.resolvedDurationSeconds(route, state.playbackSpeed) * 1000L
                _uiState.update { cur ->
                    if (cur.route?.activityId != route.activityId) {
                        cur.copy(isImportingPhotos = false)
                    } else {
                        val merged = (cur.photos + result.photos).sortedWith(
                            compareBy<RoutePhoto> { it.routeProgress ?: Float.MAX_VALUE }.thenBy { it.label },
                        )
                        cur.copy(
                            photos = merged,
                            selectedPhotoIdForManualEdit = firstNeedingPlacement?.id ?: cur.selectedPhotoIdForManualEdit,
                            activePhotoCards = findActivePhotos(merged, _playbackState.value.progress, cur.audioTrack, durationMs),
                            isImportingPhotos = false,
                            exportStatus = if (cur.exportStatus is ExportStatus.Success) ExportStatus.Idle else cur.exportStatus,
                            statusMessage = summary,
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                _uiState.update {
                    it.copy(
                        isImportingPhotos = false,
                        statusMessage = err.message ?: "No se pudieron importar las fotos.",
                    )
                }
            }
        }
    }

    fun selectPhotoForManualEdit(photoId: String?) {
        _uiState.update { it.copy(selectedPhotoIdForManualEdit = photoId) }
    }

    fun saveManualPhotoPlacement(photoId: String, progress: Float) {
        val clamped = progress.coerceIn(0f, 1f)
        val state = _uiState.value
        val durationMs = state.exportOptions.resolvedDurationSeconds(state.route, state.playbackSpeed) * 1000L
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
            val nextPending = updated.firstOrNull { !it.isPlaced }
            cur.copy(
                photos = updated,
                selectedPhotoIdForManualEdit = nextPending?.id,
                activePhotoCards = findActivePhotos(updated, _playbackState.value.progress, cur.audioTrack, durationMs),
                statusMessage = if (nextPending != null) {
                    "Ubicación guardada. Ahora elige dónde va «${nextPending.label}»."
                } else {
                    "Ubicación de la foto guardada en la ruta."
                },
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
        val durationMs = state.exportOptions.resolvedDurationSeconds(state.route, state.playbackSpeed) * 1000L
        viewModelScope.launch {
            repository.deletePhoto(activityId, photo)
            _uiState.update { cur ->
                val remaining = cur.photos.filterNot { it.id == photo.id }
                cur.copy(
                    photos = remaining,
                    selectedPhotoIdForManualEdit = if (cur.selectedPhotoIdForManualEdit == photo.id) null else cur.selectedPhotoIdForManualEdit,
                    activePhotoCards = findActivePhotos(remaining, _playbackState.value.progress, cur.audioTrack, durationMs),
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
                if (_uiState.value.route?.activityId != route.activityId) {
                    runCatching { File(track.filePath).delete() }
                    _uiState.update { it.copy(isAnalyzingAudio = false) }
                    return@onSuccess
                }
                // Limpiar canción anterior si existía
                _uiState.value.audioTrack?.let { old -> runCatching { File(old.filePath).delete() } }
                val durationMs = _uiState.value.exportOptions.resolvedDurationSeconds(route, _uiState.value.playbackSpeed) * 1000L
                _uiState.update { cur ->
                    cur.copy(
                        audioTrack = track,
                        isAnalyzingAudio = false,
                        activePhotoCards = findActivePhotos(cur.photos, _playbackState.value.progress, track, durationMs),
                        exportStatus = if (cur.exportStatus is ExportStatus.Success) ExportStatus.Idle else cur.exportStatus,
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
        val state = _uiState.value
        val durationMs = state.exportOptions.resolvedDurationSeconds(state.route, state.playbackSpeed) * 1000L
        _uiState.update { cur ->
            cur.copy(
                audioTrack = track,
                activePhotoCards = findActivePhotos(cur.photos, _playbackState.value.progress, track, durationMs),
            )
        }
    }

    fun removeAudio() {
        val old = _uiState.value.audioTrack ?: return
        deleteAudioFile(old)
        val state = _uiState.value
        val durationMs = state.exportOptions.resolvedDurationSeconds(state.route, state.playbackSpeed) * 1000L
        _uiState.update { cur ->
            cur.copy(
                audioTrack = null,
                activePhotoCards = findActivePhotos(cur.photos, _playbackState.value.progress, null, durationMs),
                statusMessage = "Canción eliminada.",
            )
        }
    }

    private fun deleteAudioFile(track: AudioTrack?) {
        val path = track?.filePath ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { File(path).delete() }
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
        val canSnapshot = state.exportOptions.useMapSnapshotBackground && (
            state.mapStyle == MapStylePreset.PNOA_FLYOVER ||
                (hasValidMapboxToken && state.mapStatus is MapEngineStatus.Ready)
            )
        if (canSnapshot) {
            waitingForSnapshot = true
            snapshotTimeoutJob?.cancel()
            snapshotTimeoutJob = viewModelScope.launch {
                delay(SNAPSHOT_TIMEOUT_MS)
                if (waitingForSnapshot) {
                    Log.w(TAG, "Timeout esperando snapshot del mapa (${SNAPSHOT_TIMEOUT_MS}ms); continuando sin fondo.")
                    onMapSnapshotCaptured(null)
                }
            }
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
        snapshotTimeoutJob?.cancel()
        snapshotTimeoutJob = null
        pendingExportSnapshot?.recycle()
        pendingExportSnapshot = snapshot
        runExportJob(snapshot)
    }

    private fun runExportJob(snapshot: Bitmap?) {
        val state = _uiState.value
        val route = state.route
        val timeline = state.timeline
        if (route == null || timeline == null) {
            snapshot?.recycle()
            if (pendingExportSnapshot === snapshot) pendingExportSnapshot = null
            return
        }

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
                    playbackSpeed = state.playbackSpeed,
                    mapStyle = state.mapStyle,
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
                refreshExportedVideos()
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
                if (pendingExportSnapshot === snapshot) {
                    pendingExportSnapshot = null
                }
            }
        }
    }

    private fun Video3DUiState.optionsIncludesAudioButFailed(included: Boolean): Boolean =
        exportOptions.includeAudio && audioTrack != null && !included

    fun cancelExport() {
        waitingForSnapshot = false
        snapshotTimeoutJob?.cancel()
        snapshotTimeoutJob = null
        exportJob?.cancel()
        exportJob = null
        _uiState.update { it.copy(exportStatus = ExportStatus.Idle) }
    }

    fun saveExportedVideoToGallery() {
        val success = _uiState.value.exportStatus as? ExportStatus.Success ?: return
        saveVideoFileToGallery(File(success.filePath))
    }

    fun shareExportedVideo() {
        val success = _uiState.value.exportStatus as? ExportStatus.Success ?: return
        shareVideoFile(File(success.filePath))
    }

    // --- Vídeos creados y reproductor ---

    fun refreshExportedVideos() {
        viewModelScope.launch(Dispatchers.IO) {
            refreshExportedVideosInternal()
        }
    }

    private suspend fun refreshExportedVideosInternal() {
        val savedNames = repository.loadSavedGalleryNames()
        val list = VideoExporter.listExportedVideos(getApplication(), savedNames)
        _uiState.update { cur ->
            val updatedPreview = cur.previewVideo?.let { prev ->
                list.firstOrNull { it.filePath == prev.filePath }
            }
            cur.copy(exportedVideos = list, previewVideo = updatedPreview)
        }
    }

    fun openVideoPreview(video: ExportedVideoItem) {
        _uiState.update { it.copy(isPlaying = false, previewVideo = video) }
    }

    fun openExportedVideoByPath(filePath: String) {
        val existing = _uiState.value.exportedVideos.firstOrNull { it.filePath == filePath }
        if (existing != null) {
            openVideoPreview(existing)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            refreshExportedVideosInternal()
            val found = _uiState.value.exportedVideos.firstOrNull { it.filePath == filePath }
            if (found != null) {
                _uiState.update { it.copy(isPlaying = false, previewVideo = found) }
            }
        }
    }

    fun closeVideoPreview() {
        _uiState.update { it.copy(previewVideo = null) }
    }

    fun saveVideoToGallery(video: ExportedVideoItem) {
        saveVideoFileToGallery(File(video.filePath))
    }

    private fun saveVideoFileToGallery(file: File) {
        viewModelScope.launch {
            val saved = runCatching {
                val ok = VideoExporter.saveToGallery(getApplication(), file)
                if (ok) repository.markSavedToGallery(file.name)
                ok
            }.getOrDefault(false)
            if (saved) {
                _uiState.update { cur ->
                    val updatedExport = (cur.exportStatus as? ExportStatus.Success)?.let { success ->
                        if (success.filePath == file.absolutePath) success.copy(savedToGallery = true) else success
                    } ?: cur.exportStatus
                    val updatedVideos = cur.exportedVideos.map {
                        if (it.filePath == file.absolutePath) it.copy(savedToGallery = true) else it
                    }
                    val updatedPreview = cur.previewVideo?.let {
                        if (it.filePath == file.absolutePath) it.copy(savedToGallery = true) else it
                    }
                    cur.copy(
                        exportStatus = updatedExport,
                        exportedVideos = updatedVideos,
                        previewVideo = updatedPreview,
                        statusMessage = "Vídeo guardado en Movies/Video3D.",
                    )
                }
            } else {
                _uiState.update { it.copy(statusMessage = "No se pudo guardar en la galería. Usa Compartir.") }
            }
        }
    }

    fun shareVideoItem(video: ExportedVideoItem) {
        shareVideoFile(File(video.filePath))
    }

    private fun shareVideoFile(file: File) {
        runCatching {
            VideoExporter.shareVideo(getApplication(), file)
        }.onFailure {
            _uiState.update { it.copy(statusMessage = "No se pudo abrir la hoja de compartir.") }
        }
    }

    fun deleteExportedVideo(video: ExportedVideoItem) {
        viewModelScope.launch(Dispatchers.IO) {
            val deleted = VideoExporter.deleteExportedVideo(File(video.filePath))
            if (deleted) {
                _uiState.update { cur ->
                    val clearExport = (cur.exportStatus as? ExportStatus.Success)?.filePath == video.filePath
                    cur.copy(
                        exportStatus = if (clearExport) ExportStatus.Idle else cur.exportStatus,
                        previewVideo = if (cur.previewVideo?.filePath == video.filePath) null else cur.previewVideo,
                        statusMessage = "Vídeo eliminado.",
                    )
                }
                refreshExportedVideosInternal()
            } else {
                _uiState.update { it.copy(statusMessage = "No se pudo borrar el vídeo.") }
            }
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
            val importResult = runCatching {
                getApplication<Application>().contentResolver.openInputStream(uri)?.use { input ->
                    repository.importBackupJson(input)
                } ?: error("No se pudo abrir el archivo de copia.")
            }.getOrElse {
                _uiState.update { s -> s.copy(statusMessage = "Error al restaurar copia: ${it.message}") }
                return@launch
            }
            val msg = if (importResult.skippedDuplicates > 0) {
                "Restauradas ${importResult.importedCount} rutas (${importResult.skippedDuplicates} duplicadas omitidas)."
            } else {
                "Restauradas ${importResult.importedCount} rutas desde la copia JSON."
            }
            _uiState.update { it.copy(statusMessage = msg) }
        }
    }

    fun selectQuality(preset: QualityPreset) {
        repository.saveQualityPreset(preset)
        val curProgress = _playbackState.value.progress
        var newTimeline: FlyoverTimeline? = null
        _uiState.update { state ->
            val updatedRoute = state.route?.let { current ->
                current.copy(mapPoints = GpxCleaner.simplifyForMap(current.cleanedPoints, preset.maxMapPoints))
            }
            val updatedTimeline = updatedRoute?.let { FlyoverTimeline.build(it) }
            newTimeline = updatedTimeline
            state.copy(
                qualityPreset = preset,
                route = updatedRoute,
                timeline = updatedTimeline,
                exportStatus = if (state.exportStatus is ExportStatus.Success) ExportStatus.Idle else state.exportStatus,
            )
        }
        _playbackState.value = PlaybackState(
            progress = curProgress,
            currentSample = newTimeline?.sampleAt(curProgress),
        )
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
        var restartPlayback: PlaybackState? = null
        _uiState.update { state ->
            val timeline = state.timeline ?: return@update state
            if (state.isPlaying) {
                state.copy(isPlaying = false)
            } else {
                val curProgress = _playbackState.value.progress
                val restartProgress = if (curProgress >= 0.999f) 0f else curProgress
                val durationMs = state.exportOptions.resolvedDurationSeconds(state.route, state.playbackSpeed) * 1000L
                restartPlayback = PlaybackState(
                    progress = restartProgress,
                    currentSample = timeline.sampleAt(restartProgress),
                )
                state.copy(
                    isPlaying = true,
                    showFinishSummary = false,
                    followCamera = true,
                    activePhotoCards = findActivePhotos(state.photos, restartProgress, state.audioTrack, durationMs),
                )
            }
        }
        restartPlayback?.let { _playbackState.value = it }
    }

    fun repeatFlyover() {
        val state = _uiState.value
        val timeline = state.timeline ?: return
        val durationMs = state.exportOptions.resolvedDurationSeconds(state.route, state.playbackSpeed) * 1000L
        _playbackState.value = PlaybackState(
            progress = 0f,
            currentSample = timeline.sampleAt(0f),
        )
        _uiState.update { cur ->
            cur.copy(
                isPlaying = true,
                showFinishSummary = false,
                followCamera = true,
                activePhotoCards = findActivePhotos(cur.photos, 0f, cur.audioTrack, durationMs),
            )
        }
    }

    fun setPlaybackSpeed(speed: FlyoverSpeed) {
        _uiState.update { state ->
            val durationMs = state.exportOptions.resolvedDurationSeconds(state.route, speed) * 1000L
            state.copy(
                playbackSpeed = speed,
                activePhotoCards = findActivePhotos(state.photos, _playbackState.value.progress, state.audioTrack, durationMs),
            )
        }
    }

    fun seekTo(rawProgress: Float) {
        val state = _uiState.value
        val timeline = state.timeline ?: return
        val clamped = rawProgress.coerceIn(0f, 1f)
        val durationMs = state.exportOptions.resolvedDurationSeconds(state.route, state.playbackSpeed) * 1000L
        _playbackState.value = PlaybackState(
            progress = clamped,
            currentSample = timeline.sampleAt(clamped),
        )
        val newActive = findActivePhotos(state.photos, clamped, state.audioTrack, durationMs)
        if (!samePhotoIds(newActive, state.activePhotoCards) || state.showFinishSummary) {
            _uiState.update {
                it.copy(
                    activePhotoCards = newActive,
                    showFinishSummary = if (clamped < 0.999f) false else it.showFinishSummary,
                )
            }
        }
    }

    fun jumpByFraction(delta: Float) = seekTo(_playbackState.value.progress + delta)

    fun toggleFollowCamera() {
        _uiState.update { it.copy(followCamera = !it.followCamera) }
    }

    fun onUserMovedCamera() {
        _uiState.update { if (it.followCamera) it.copy(followCamera = false) else it }
    }

    fun advanceFrame(deltaSeconds: Float) {
        val state = _uiState.value
        if (!state.isPlaying) return
        val timeline = state.timeline ?: run {
            _uiState.update { it.copy(isPlaying = false) }
            return
        }
        val safeDelta = deltaSeconds.coerceIn(0f, 0.25f)
        val durationSec = state.exportOptions.resolvedDurationSeconds(state.route, state.playbackSpeed).toFloat().coerceAtLeast(1f)
        val nextProgress = (_playbackState.value.progress + safeDelta / durationSec)
            .coerceIn(0f, 1f)
        _playbackState.value = PlaybackState(
            progress = nextProgress,
            currentSample = timeline.sampleAt(nextProgress),
        )
        val shouldStop = nextProgress >= 1f
        val newActive = findActivePhotos(state.photos, nextProgress, state.audioTrack, (durationSec * 1000f).toLong())
        val activeChanged = !samePhotoIds(newActive, state.activePhotoCards)
        if (shouldStop || activeChanged) {
            _uiState.update { cur ->
                cur.copy(
                    isPlaying = if (shouldStop) false else cur.isPlaying,
                    showFinishSummary = if (shouldStop) true else cur.showFinishSummary,
                    activePhotoCards = if (activeChanged) newActive else cur.activePhotoCards,
                )
            }
        }
    }

    private fun samePhotoIds(a: List<RoutePhoto>, b: List<RoutePhoto>): Boolean {
        if (a.size != b.size) return false
        for (i in a.indices) {
            if (a[i].id != b[i].id) return false
        }
        return true
    }

    fun onMapStatusChanged(status: MapEngineStatus) {
        _uiState.update { it.copy(mapStatus = status) }
    }

    fun openSheet(sheet: ActiveSheet) {
        if (sheet == ActiveSheet.VIDEOS) {
            refreshExportedVideos()
        }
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
        private const val TAG = "Video3DViewModel"
        private const val PHOTO_TRIGGER_WINDOW = 0.055f
        const val SNAPSHOT_TIMEOUT_MS = 5_000L
    }
}
