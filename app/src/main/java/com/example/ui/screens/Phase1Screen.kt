package com.example.ui.screens

import android.media.MediaPlayer
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.example.R
import com.example.data.ActiveSheet
import com.example.data.AudioTrack
import com.example.data.AudioTrackManager
import com.example.data.ExportStatus
import com.example.data.FlyoverSpeed
import com.example.data.FlyoverTimeline
import com.example.data.ImportedRoute
import com.example.data.MapEngineStatus
import com.example.data.MapStylePreset
import com.example.data.PlaybackState
import com.example.data.QualityPreset
import com.example.data.RouteColorTheme
import com.example.data.RoutePhoto
import com.example.data.SamplePuigCampana
import com.example.ui.Video3DViewModel
import com.example.ui.components.AudioSheet
import com.example.ui.components.CreatedVideosSheet
import com.example.ui.components.ExportSheet
import com.example.ui.components.FlyoverControlsPanel
import com.example.ui.components.FlyoverFinishSummaryCard
import com.example.ui.components.FlyoverTopHud
import com.example.ui.components.HistorySheet
import com.example.ui.components.Local3DRoutePreview
import com.example.ui.components.MapLayersMenuButton
import com.example.ui.components.MapLibreFlyoverView
import com.example.ui.components.Mapbox3DWebView
import com.example.ui.components.PhotosSheet
import com.example.ui.components.RouteStatsPanel
import com.example.ui.components.SpeedSelectorButton
import com.example.ui.components.StylesSheet
import com.example.ui.components.VideoPreviewDialog
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.IceWhite
import com.example.ui.theme.MintOk
import com.example.ui.theme.NavyBorder
import com.example.ui.theme.NavyGlass
import com.example.ui.theme.RoseError
import com.example.ui.theme.SlateMuted
import com.example.ui.theme.SolarOrange
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import kotlin.math.abs

/**
 * Pantalla principal de Video3D (Relive 3D):
 * GPX original intacto, mapa 3D, sobrevuelo animado con cámara focus en fotos,
 * billboards anti-solapamiento, edición manual override, canción sincronizada con waveform/beats
 * y exportación MP4 1080p/4K con audio AAC.
 */
@Composable
fun Phase1Screen(
    viewModel: Video3DViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val savedActivities by viewModel.savedActivities.collectAsStateWithLifecycle()
    var snapshotRequestNonce by remember { mutableIntStateOf(0) }

    val route = state.route
    val timeline = state.timeline
    val resolvedDurationSec = state.exportOptions.resolvedDurationSeconds(route, state.playbackSpeed)
    val resolvedDurationMs = resolvedDurationSec * 1000L

    // Reproductor de vista previa sincronizado en un efecto aislado (no recompone Phase1Screen a 60 Hz)
    AudioPreviewSyncEffect(
        playbackState = viewModel.playbackState,
        isPlaying = state.isPlaying,
        audioTrack = state.audioTrack,
        resolvedDurationMs = resolvedDurationMs,
    )

    // Pausar reproducción y audio si la app pasa a segundo plano
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentIsPlaying by rememberUpdatedState(state.isPlaying)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                if (currentIsPlaying) {
                    viewModel.togglePlayPause()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Reloj de animación sincronizado con la tasa de refresco
    LaunchedEffect(state.isPlaying) {
        if (!state.isPlaying) return@LaunchedEffect
        var lastNanos = withFrameNanos { it }
        while (true) {
            val nowNanos = withFrameNanos { it }
            val dtSeconds = (nowNanos - lastNanos) / 1_000_000_000f
            lastNanos = nowNanos
            viewModel.advanceFrame(dtSeconds)
        }
    }

    // Auto-ocultar mensajes informativos tras 4 s
    LaunchedEffect(state.statusMessage) {
        if (state.statusMessage != null) {
            delay(4000L)
            viewModel.clearStatusMessage()
        }
    }

    val gpxPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importGpx(uri)
    }
    val openGpxPicker = {
        gpxPicker.launch(arrayOf("application/gpx+xml", "application/xml", "text/xml", "application/octet-stream", "*/*"))
    }

    // Selector de fotos sin permisos amplios (Android Photo Picker)
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        if (uris.isNotEmpty()) viewModel.importPhotos(uris)
    }
    val openPhotoPicker = {
        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    // Selector de canción MP3 / WAV / M4A
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importAudio(uri)
    }
    val openAudioPicker = {
        audioPicker.launch(arrayOf("audio/mpeg", "audio/wav", "audio/x-wav", "audio/mp4", "audio/*"))
    }

    // Backup / Restaurar JSON
    val exportBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) viewModel.exportBackupToUri(uri)
    }
    val importBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importBackupFromUri(uri)
    }

    BackHandler(enabled = state.activeSheet != ActiveSheet.NONE || route != null) {
        when {
            state.activeSheet != ActiveSheet.NONE -> {
                if (state.exportStatus is ExportStatus.Encoding) {
                    viewModel.cancelExport()
                } else {
                    viewModel.closeSheet()
                }
            }
            route != null -> viewModel.returnToHome()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(DeepNavy)) {
        if (route == null || timeline == null) {
            EmptyRouteScreen(
                isImporting = state.isImporting,
                errorMessage = state.importError,
                hasMapboxToken = viewModel.hasValidMapboxToken,
                savedCount = savedActivities.size,
                exportedVideosCount = state.exportedVideos.size,
                onImportClick = openGpxPicker,
                onOpenSampleRoute = viewModel::openSamplePuigCampanaRoute,
                onOpenHistory = { viewModel.openSheet(ActiveSheet.HISTORY) },
                onOpenVideos = { viewModel.openSheet(ActiveSheet.VIDEOS) },
                onDismissError = viewModel::dismissError,
            )
        } else {
            val hasBundledOfflineMap = remember(route.minLat, route.maxLat, route.minLon, route.maxLon) {
                SamplePuigCampana.containsRoute(route)
            }
            val usePnoaFlyover = state.mapStyle == MapStylePreset.PNOA_FLYOVER
            val useMapbox = !usePnoaFlyover &&
                viewModel.hasValidMapboxToken &&
                state.mapStatus !is MapEngineStatus.Offline &&
                state.mapStatus !is MapEngineStatus.Error &&
                state.mapStatus !is MapEngineStatus.MissingToken
            val focusPhotoActive = state.focusCameraOnPhotos && state.activePhotoCards.isNotEmpty()

            // Capa 1: Mapa 3D a pantalla completa (MapLibre PNOA Flyover, Mapbox 3D o vista local)
            if (usePnoaFlyover) {
                MapLibreFlyoverView(
                    playbackState = viewModel.playbackState,
                    route = route,
                    timeline = timeline,
                    qualityPreset = state.qualityPreset,
                    isPlaying = state.isPlaying,
                    followCamera = state.followCamera,
                    showFinishSummary = state.showFinishSummary,
                    recenterNonce = state.recenterNonce,
                    onUserMovedCamera = viewModel::onUserMovedCamera,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (useMapbox) {
                Mapbox3DHost(
                    playbackState = viewModel.playbackState,
                    token = viewModel.mapboxToken,
                    route = route,
                    timeline = timeline,
                    photos = state.photos,
                    qualityPreset = state.qualityPreset,
                    mapStyle = state.mapStyle,
                    routeColorTheme = state.routeColorTheme,
                    isPlaying = state.isPlaying,
                    followCamera = state.followCamera,
                    focusPhoto = focusPhotoActive,
                    recenterNonce = state.recenterNonce,
                    retryNonce = state.mapRetryNonce,
                    snapshotRequestNonce = snapshotRequestNonce,
                    onSnapshotReady = viewModel::onMapSnapshotCaptured,
                    onStatusChanged = viewModel::onMapStatusChanged,
                    onUserMovedCamera = viewModel::onUserMovedCamera,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Local3DRoutePreviewHost(
                    playbackState = viewModel.playbackState,
                    route = route,
                    timeline = timeline,
                    photos = state.photos,
                    qualityPreset = state.qualityPreset,
                    mapStyle = state.mapStyle,
                    routeColorTheme = state.routeColorTheme,
                    followCamera = state.followCamera,
                    focusCameraOnPhotos = state.focusCameraOnPhotos,
                    activePhotoCards = state.activePhotoCards,
                    recenterNonce = state.recenterNonce,
                    onUserMovedCamera = viewModel::onUserMovedCamera,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // Fila anti-solapamiento de tarjetas/billboards animadas al pasar por las fotos ubicadas
            AnimatedVisibility(
                visible = state.activePhotoCards.isNotEmpty() && state.activeSheet == ActiveSheet.NONE,
                enter = scaleIn(
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
                    initialScale = 0.78f,
                ) + fadeIn(),
                exit = scaleOut(targetScale = 0.85f) + fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 84.dp, start = 12.dp, end = 12.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val cardWidth = when (state.activePhotoCards.size) {
                        1 -> 164.dp
                        2 -> 142.dp
                        else -> 112.dp
                    }
                    state.activePhotoCards.forEach { photo ->
                        FloatingPhotoBillboard(
                            photo = photo,
                            widthDp = cardWidth.value.toInt(),
                            onClick = {
                                viewModel.selectPhotoForManualEdit(photo.id)
                                viewModel.openSheet(ActiveSheet.PHOTOS)
                            },
                        )
                    }
                }
            }

            // Indicador de carga de Mapbox
            AnimatedVisibility(
                visible = useMapbox && state.mapStatus is MapEngineStatus.Loading,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Surface(color = NavyGlass, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, NavyBorder)) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = CyanAccent, strokeWidth = 2.2.dp)
                        Text(stringResource(R.string.map_loading), style = MaterialTheme.typography.bodyMedium, color = IceWhite)
                    }
                }
            }

            // Capa 2: Barra superior flotante
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
                    .statusBarsPadding()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    color = NavyGlass,
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, NavyBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 2.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = viewModel::returnToHome, modifier = Modifier.testTag("back_to_home_button")) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Volver al inicio", tint = IceWhite, modifier = Modifier.size(21.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(route.name, style = MaterialTheme.typography.titleMedium, color = IceWhite, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(if (usePnoaFlyover || useMapbox || hasBundledOfflineMap) MintOk else SolarOrange))
                                Text(
                                    when {
                                        usePnoaFlyover -> "MapLibre 3D · ${state.mapStyle.label}"
                                        useMapbox -> "${stringResource(R.string.map_mapbox_badge)} HD · ${state.mapStyle.label}"
                                        hasBundledOfflineMap -> "Mapa HD offline · ${state.mapStyle.label}"
                                        else -> "${stringResource(R.string.map_preview_badge)} · ${state.mapStyle.label}"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = SlateMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(6.dp))
                        SpeedSelectorButton(
                            selectedSpeed = state.playbackSpeed,
                            onSelectSpeed = viewModel::setPlaybackSpeed,
                            testTag = "header_speed_button",
                        )

                        IconButton(onClick = { viewModel.openSheet(ActiveSheet.HISTORY) }, modifier = Modifier.testTag("open_history_button")) {
                            Icon(Icons.Rounded.History, contentDescription = "Historial local", tint = IceWhite, modifier = Modifier.size(21.dp))
                        }
                        IconButton(onClick = { viewModel.openSheet(ActiveSheet.STYLES) }, modifier = Modifier.testTag("open_styles_button")) {
                            Icon(Icons.Rounded.Palette, contentDescription = "Estilos y calidad 3D", tint = IceWhite, modifier = Modifier.size(21.dp))
                        }
                        IconButton(onClick = viewModel::recenterRoute, modifier = Modifier.testTag("recenter_route_button")) {
                            Icon(Icons.Rounded.MyLocation, contentDescription = stringResource(R.string.cd_recenter_route), tint = IceWhite, modifier = Modifier.size(20.dp))
                        }
                        IconButton(onClick = openGpxPicker, enabled = !state.isImporting, modifier = Modifier.testTag("import_gpx_button")) {
                            Icon(Icons.Rounded.UploadFile, contentDescription = stringResource(R.string.cd_import_gpx), tint = CyanAccent, modifier = Modifier.size(21.dp))
                        }
                    }
                }

                if (!usePnoaFlyover) {
                    when (val ms = state.mapStatus) {
                        MapEngineStatus.MissingToken -> {
                            if (!hasBundledOfflineMap) {
                                StatusNoticeCard(stringResource(R.string.map_missing_token_title), stringResource(R.string.map_missing_token_body), SolarOrange, false, viewModel::retryMap)
                            }
                        }
                        MapEngineStatus.Offline -> {
                            if (!hasBundledOfflineMap) {
                                StatusNoticeCard(stringResource(R.string.map_error_title), stringResource(R.string.map_offline_notice), SolarOrange, true, viewModel::retryMap)
                            }
                        }
                        is MapEngineStatus.Error -> {
                            if (!hasBundledOfflineMap) {
                                StatusNoticeCard(stringResource(R.string.map_error_title), ms.message, RoseError, true, viewModel::retryMap)
                            }
                        }
                        else -> Unit
                    }
                }

                // HUD superior Flyover (título, ritmo min/km, distancia km, altitud m) en modo PNOA 3D
                AnimatedVisibility(
                    visible = usePnoaFlyover && state.activeSheet == ActiveSheet.NONE,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    FlyoverTopHud(
                        playbackState = viewModel.playbackState,
                        route = route,
                        timeline = timeline,
                    )
                }

                // Botón de capas con todos los mapas existentes y el nuevo Flyover 3D (PNOA)
                AnimatedVisibility(
                    visible = state.activeSheet == ActiveSheet.NONE,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.End),
                ) {
                    MapLayersMenuButton(
                        activeStyle = state.mapStyle,
                        onSelectStyle = viewModel::selectMapStyle,
                    )
                }

                // Tarjeta de resumen al finalizar el sobrevuelo con botón Repetir
                AnimatedVisibility(
                    visible = usePnoaFlyover && state.showFinishSummary && state.activeSheet == ActiveSheet.NONE,
                    enter = fadeIn() + scaleIn(initialScale = 0.94f),
                    exit = fadeOut() + scaleOut(targetScale = 0.94f),
                ) {
                    FlyoverFinishSummaryCard(
                        route = route,
                        onRepeat = viewModel::repeatFlyover,
                    )
                }
            }

            // Capa 3: Controles de sobrevuelo
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
                    .navigationBarsPadding()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                FlyoverControlsHost(
                    playbackState = viewModel.playbackState,
                    route = route,
                    timeline = timeline,
                    photos = state.photos,
                    routeColorTheme = state.routeColorTheme,
                    isPlaying = state.isPlaying,
                    playbackSpeed = state.playbackSpeed,
                    followCamera = state.followCamera,
                    hasAudio = state.audioTrack != null,
                    exportedVideosCount = state.exportedVideos.size,
                    onTogglePlayPause = viewModel::togglePlayPause,
                    onSeek = viewModel::seekTo,
                    onJumpBack = { viewModel.jumpByFraction(-0.10f) },
                    onJumpForward = { viewModel.jumpByFraction(0.10f) },
                    onSelectSpeed = viewModel::setPlaybackSpeed,
                    onToggleFollowCamera = viewModel::toggleFollowCamera,
                    onOpenPhotos = { viewModel.openSheet(ActiveSheet.PHOTOS) },
                    onOpenAudio = { viewModel.openSheet(ActiveSheet.AUDIO) },
                    onOpenExport = { viewModel.openSheet(ActiveSheet.EXPORT) },
                    onOpenVideos = { viewModel.openSheet(ActiveSheet.VIDEOS) },
                    onOpenSummary = { viewModel.openSheet(ActiveSheet.SUMMARY) },
                )
            }
        }

        // Capa 4: Hoja modal activa (Resumen / Fotos / Música / Exportar / Historial / Estilos)
        AnimatedVisibility(
            visible = state.activeSheet != ActiveSheet.NONE,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.56f))
                    .clickable(enabled = state.exportStatus !is ExportStatus.Encoding) { viewModel.closeSheet() },
            )
        }

        AnimatedVisibility(
            visible = state.activeSheet != ActiveSheet.NONE,
            enter = slideInVertically { it / 2 } + fadeIn(),
            exit = slideOutVertically { it / 2 } + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .widthIn(max = 640.dp)
                .navigationBarsPadding()
                .padding(horizontal = 10.dp, vertical = 10.dp),
        ) {
            when (state.activeSheet) {
                ActiveSheet.SUMMARY -> if (route != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Surface(color = NavyGlass, shape = CircleShape, border = BorderStroke(1.dp, NavyBorder)) {
                                IconButton(onClick = viewModel::closeSheet, modifier = Modifier.testTag("close_summary_button")) {
                                    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.cd_close_summary_sheet), tint = IceWhite, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                        RouteStatsPanel(
                            route = route,
                            isExpanded = true,
                            showCleaningDetails = state.showCleaningDetails,
                            onToggleExpanded = viewModel::closeSheet,
                            onToggleCleaningDetails = viewModel::toggleCleaningDetails,
                        )
                    }
                }

                ActiveSheet.PHOTOS -> if (route != null && timeline != null) {
                    PhotosSheetHost(
                        playbackState = viewModel.playbackState,
                        route = route,
                        timeline = timeline,
                        photos = state.photos,
                        selectedPhotoId = state.selectedPhotoIdForManualEdit,
                        focusCameraOnPhotos = state.focusCameraOnPhotos,
                        isImporting = state.isImportingPhotos,
                        mapStyle = state.mapStyle,
                        onToggleFocusCamera = viewModel::toggleFocusCameraOnPhotos,
                        onAddPhotos = openPhotoPicker,
                        onSelectPhotoForEdit = viewModel::selectPhotoForManualEdit,
                        onSaveManualPlacement = viewModel::saveManualPhotoPlacement,
                        onJumpToPhoto = { p -> viewModel.seekTo(p); viewModel.closeSheet() },
                        onDeletePhoto = viewModel::deletePhoto,
                        onClose = viewModel::closeSheet,
                    )
                }

                ActiveSheet.AUDIO -> AudioSheetHost(
                    playbackState = viewModel.playbackState,
                    track = state.audioTrack,
                    isAnalyzing = state.isAnalyzingAudio,
                    videoDurationSeconds = resolvedDurationSec,
                    onPickAudio = openAudioPicker,
                    onUpdateTrack = viewModel::updateAudioTrack,
                    onRemoveAudio = viewModel::removeAudio,
                    onClose = viewModel::closeSheet,
                )

                ActiveSheet.EXPORT -> ExportSheet(
                    route = route,
                    options = state.exportOptions,
                    status = state.exportStatus,
                    placedPhotoCount = state.photos.count { it.isPlaced },
                    pendingPhotoCount = state.photos.count { !it.isPlaced },
                    outsideRoutePhotoCount = state.photos.count { it.isOutsideRoute },
                    audioTrack = state.audioTrack,
                    hasMapSnapshotSupport = viewModel.hasValidMapboxToken &&
                        state.mapStatus is MapEngineStatus.Ready,
                    exportedVideosCount = state.exportedVideos.size,
                    playbackSpeed = state.playbackSpeed,
                    onSelectSpeed = viewModel::setPlaybackSpeed,
                    onUpdateOptions = viewModel::updateExportOptions,
                    onStartExport = {
                        viewModel.beginExportWithOptionalSnapshot {
                            snapshotRequestNonce++
                        }
                    },
                    onCancelExport = viewModel::cancelExport,
                    onSaveToGallery = viewModel::saveExportedVideoToGallery,
                    onShareVideo = viewModel::shareExportedVideo,
                    onPreviewVideo = viewModel::openExportedVideoByPath,
                    onOpenVideos = { viewModel.openSheet(ActiveSheet.VIDEOS) },
                    onClose = viewModel::closeSheet,
                )

                ActiveSheet.HISTORY -> HistorySheet(
                    activities = savedActivities,
                    activeActivityId = route?.activityId,
                    searchQuery = state.historyQuery,
                    onSearchChange = viewModel::updateHistoryQuery,
                    onSelectActivity = viewModel::openSavedActivity,
                    onDeleteActivity = viewModel::deleteSavedActivity,
                    onExportBackup = { exportBackupLauncher.launch("video3d_backup.json") },
                    onImportBackup = { importBackupLauncher.launch(arrayOf("application/json", "*/*")) },
                    onClose = viewModel::closeSheet,
                )

                ActiveSheet.STYLES -> StylesSheet(
                    qualityPreset = state.qualityPreset,
                    mapStyle = state.mapStyle,
                    routeColorTheme = state.routeColorTheme,
                    onSelectQuality = viewModel::selectQuality,
                    onSelectMapStyle = viewModel::selectMapStyle,
                    onSelectRouteColor = viewModel::selectRouteColorTheme,
                    onClose = viewModel::closeSheet,
                )

                ActiveSheet.VIDEOS -> CreatedVideosSheet(
                    videos = state.exportedVideos,
                    onPlayVideo = viewModel::openVideoPreview,
                    onSaveToGallery = viewModel::saveVideoToGallery,
                    onShareVideo = viewModel::shareVideoItem,
                    onDeleteVideo = viewModel::deleteExportedVideo,
                    onClose = viewModel::closeSheet,
                )

                ActiveSheet.NONE -> Unit
            }
        }

        // Reproductor de vídeo creado (con opciones directas de guardar en galería y compartir)
        state.previewVideo?.let { video ->
            VideoPreviewDialog(
                video = video,
                onSaveToGallery = viewModel::saveVideoToGallery,
                onShareVideo = viewModel::shareVideoItem,
                onDeleteVideo = viewModel::deleteExportedVideo,
                onClose = viewModel::closeVideoPreview,
            )
        }

        // Notificación rápida flotante
        AnimatedVisibility(
            visible = state.statusMessage != null,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 74.dp, start = 16.dp, end = 16.dp),
        ) {
            state.statusMessage?.let { msg ->
                Surface(color = NavyGlass, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, MintOk.copy(alpha = 0.6f))) {
                    Text(msg, style = MaterialTheme.typography.bodyMedium, color = IceWhite, modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp))
                }
            }
        }
    }
}

@Composable
private fun MapModeQuickToggle(
    activeStyle: MapStylePreset,
    onSelectNormal: () -> Unit,
    onSelectSatellite: () -> Unit,
) {
    val isNormal = activeStyle == MapStylePreset.NORMAL
    val isSatellite = activeStyle == MapStylePreset.SATELLITE
    Surface(
        color = NavyGlass,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, NavyBorder),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isNormal) CyanAccent.copy(alpha = 0.22f) else Color.Transparent)
                    .testTag("quick_map_normal")
                    .clickable(onClick = onSelectNormal)
                    .padding(horizontal = 12.dp),
            ) {
                Icon(
                    Icons.Rounded.Map,
                    contentDescription = "Mapa normal",
                    tint = if (isNormal) CyanAccent else SlateMuted,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    "Normal",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isNormal) CyanAccent else IceWhite,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isSatellite) CyanAccent.copy(alpha = 0.22f) else Color.Transparent)
                    .testTag("quick_map_satelite")
                    .clickable(onClick = onSelectSatellite)
                    .padding(horizontal = 12.dp),
            ) {
                Icon(
                    Icons.Rounded.Public,
                    contentDescription = "Satélite 3D",
                    tint = if (isSatellite) CyanAccent else SlateMuted,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    "Satélite 3D",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isSatellite) CyanAccent else IceWhite,
                )
            }
        }
    }
}

@Composable
private fun FloatingPhotoBillboard(photo: RoutePhoto, widthDp: Int, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            color = NavyGlass,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.5.dp, CyanAccent.copy(alpha = 0.85f)),
            modifier = Modifier
                .width(widthDp.dp)
                .clickable(onClick = onClick),
        ) {
            Column(modifier = Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AsyncImage(
                    model = File(photo.filePath),
                    contentDescription = photo.label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(86.dp)
                        .clip(RoundedCornerShape(10.dp)),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(Icons.Rounded.LocationOn, contentDescription = null, tint = CyanAccent, modifier = Modifier.size(12.dp))
                    Text(photo.label, style = MaterialTheme.typography.labelMedium, color = IceWhite, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        // Pequeño indicador de pin anclado bajo la tarjeta
        Box(
            modifier = Modifier
                .width(2.dp)
                .height(10.dp)
                .background(CyanAccent.copy(alpha = 0.85f)),
        )
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(IceWhite),
        )
    }
}

@Composable
private fun StatusNoticeCard(
    title: String,
    body: String,
    accent: Color,
    showRetry: Boolean,
    onRetry: () -> Unit,
) {
    Surface(
        color = NavyGlass,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.labelLarge, color = accent)
                Text(body, style = MaterialTheme.typography.bodyMedium, color = SlateMuted)
            }
            if (showRetry) {
                Spacer(modifier = Modifier.width(6.dp))
                TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp).testTag("retry_map_button")) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, tint = CyanAccent, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.map_error_retry), color = CyanAccent, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun AudioPreviewSyncEffect(
    playbackState: StateFlow<PlaybackState>,
    isPlaying: Boolean,
    audioTrack: AudioTrack?,
    resolvedDurationMs: Long,
) {
    val playback by playbackState.collectAsStateWithLifecycle()
    val latestProgress by rememberUpdatedState(playback.progress)
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var preparedTrackId by remember { mutableStateOf<String?>(null) }

    DisposableEffect(audioTrack?.id, audioTrack?.filePath) {
        val track = audioTrack
        var disposed = false
        mediaPlayer = null
        preparedTrackId = null
        val player = if (track != null && File(track.filePath).exists()) {
            runCatching {
                MediaPlayer().apply {
                    setOnPreparedListener { mp ->
                        if (!disposed) {
                            mediaPlayer = mp
                            preparedTrackId = track.id
                        }
                    }
                    setOnErrorListener { mp, _, _ ->
                        if (!disposed && mediaPlayer === mp) {
                            mediaPlayer = null
                            preparedTrackId = null
                        }
                        true
                    }
                    setDataSource(track.filePath)
                    prepareAsync()
                }
            }.getOrNull()
        } else {
            null
        }
        onDispose {
            disposed = true
            runCatching { player?.stop() }
            runCatching { player?.release() }
            if (mediaPlayer === player) {
                mediaPlayer = null
                preparedTrackId = null
            }
        }
    }

    LaunchedEffect(isPlaying, audioTrack, preparedTrackId, resolvedDurationMs) {
        val player = mediaPlayer ?: return@LaunchedEffect
        val track = audioTrack ?: return@LaunchedEffect
        if (preparedTrackId != track.id) return@LaunchedEffect

        if (!isPlaying) {
            runCatching { if (player.isPlaying) player.pause() }
            return@LaunchedEffect
        }

        val clipLen = track.effectiveDurationMs
        while (true) {
            val videoTimeMs = (latestProgress * resolvedDurationMs).toLong()
            if (videoTimeMs < track.offsetMs) {
                runCatching { if (player.isPlaying) player.pause() }
            } else {
                val elapsedInAudio = videoTimeMs - track.offsetMs
                if (!track.loopToFit && elapsedInAudio >= clipLen) {
                    runCatching { if (player.isPlaying) player.pause() }
                } else {
                    val desiredMs = (track.trimStartMs + (elapsedInAudio % clipLen)).toInt()
                    val gain = AudioTrackManager.computeGainAt(track, videoTimeMs, resolvedDurationMs)
                    runCatching {
                        player.setVolume(gain, gain)
                        if (abs(player.currentPosition - desiredMs) > 650) {
                            player.seekTo(desiredMs)
                        }
                        if (!player.isPlaying) player.start()
                    }
                }
            }
            delay(200L)
        }
    }
}

@Composable
private fun Mapbox3DHost(
    playbackState: StateFlow<PlaybackState>,
    token: String,
    route: ImportedRoute,
    timeline: FlyoverTimeline,
    photos: List<RoutePhoto>,
    qualityPreset: QualityPreset,
    mapStyle: MapStylePreset,
    routeColorTheme: RouteColorTheme,
    isPlaying: Boolean,
    followCamera: Boolean,
    focusPhoto: Boolean,
    recenterNonce: Int,
    retryNonce: Int,
    snapshotRequestNonce: Int,
    onSnapshotReady: (android.graphics.Bitmap?) -> Unit,
    onStatusChanged: (MapEngineStatus) -> Unit,
    onUserMovedCamera: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val playback by playbackState.collectAsStateWithLifecycle()
    Mapbox3DWebView(
        token = token,
        route = route,
        timeline = timeline,
        photos = photos,
        qualityPreset = qualityPreset,
        mapStyle = mapStyle,
        routeColorTheme = routeColorTheme,
        flyoverSample = playback.currentSample ?: timeline.sampleAt(0f),
        isPlaying = isPlaying,
        followCamera = followCamera,
        focusPhoto = focusPhoto,
        recenterNonce = recenterNonce,
        retryNonce = retryNonce,
        snapshotRequestNonce = snapshotRequestNonce,
        onSnapshotReady = onSnapshotReady,
        onStatusChanged = onStatusChanged,
        onUserMovedCamera = onUserMovedCamera,
        modifier = modifier,
    )
}

@Composable
private fun Local3DRoutePreviewHost(
    playbackState: StateFlow<PlaybackState>,
    route: ImportedRoute,
    timeline: FlyoverTimeline,
    photos: List<RoutePhoto>,
    qualityPreset: QualityPreset,
    mapStyle: MapStylePreset,
    routeColorTheme: RouteColorTheme,
    followCamera: Boolean,
    focusCameraOnPhotos: Boolean,
    activePhotoCards: List<RoutePhoto>,
    recenterNonce: Int,
    onUserMovedCamera: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val playback by playbackState.collectAsStateWithLifecycle()
    Local3DRoutePreview(
        route = route,
        timeline = timeline,
        photos = photos,
        qualityPreset = qualityPreset,
        mapStyle = mapStyle,
        routeColorTheme = routeColorTheme,
        flyoverSample = playback.currentSample ?: timeline.sampleAt(0f),
        followCamera = followCamera,
        focusCameraOnPhotos = focusCameraOnPhotos,
        activePhotoCards = activePhotoCards,
        recenterNonce = recenterNonce,
        onUserMovedCamera = onUserMovedCamera,
        modifier = modifier,
    )
}

@Composable
private fun FlyoverControlsHost(
    playbackState: StateFlow<PlaybackState>,
    route: ImportedRoute,
    timeline: FlyoverTimeline,
    photos: List<RoutePhoto>,
    routeColorTheme: RouteColorTheme,
    isPlaying: Boolean,
    playbackSpeed: FlyoverSpeed,
    followCamera: Boolean,
    hasAudio: Boolean,
    exportedVideosCount: Int,
    onTogglePlayPause: () -> Unit,
    onSeek: (Float) -> Unit,
    onJumpBack: () -> Unit,
    onJumpForward: () -> Unit,
    onSelectSpeed: (FlyoverSpeed) -> Unit,
    onToggleFollowCamera: () -> Unit,
    onOpenPhotos: () -> Unit,
    onOpenAudio: () -> Unit,
    onOpenExport: () -> Unit,
    onOpenVideos: () -> Unit,
    onOpenSummary: () -> Unit,
) {
    val playback by playbackState.collectAsStateWithLifecycle()
    FlyoverControlsPanel(
        route = route,
        timeline = timeline,
        photos = photos,
        routeColorTheme = routeColorTheme,
        sample = playback.currentSample ?: timeline.sampleAt(0f),
        isPlaying = isPlaying,
        progress = playback.progress,
        playbackSpeed = playbackSpeed,
        followCamera = followCamera,
        hasAudio = hasAudio,
        exportedVideosCount = exportedVideosCount,
        onTogglePlayPause = onTogglePlayPause,
        onSeek = onSeek,
        onJumpBack = onJumpBack,
        onJumpForward = onJumpForward,
        onSelectSpeed = onSelectSpeed,
        onToggleFollowCamera = onToggleFollowCamera,
        onOpenPhotos = onOpenPhotos,
        onOpenAudio = onOpenAudio,
        onOpenExport = onOpenExport,
        onOpenVideos = onOpenVideos,
        onOpenSummary = onOpenSummary,
    )
}

@Composable
private fun PhotosSheetHost(
    playbackState: StateFlow<PlaybackState>,
    route: ImportedRoute,
    timeline: FlyoverTimeline,
    photos: List<RoutePhoto>,
    selectedPhotoId: String?,
    focusCameraOnPhotos: Boolean,
    isImporting: Boolean,
    mapStyle: MapStylePreset,
    onToggleFocusCamera: (Boolean) -> Unit,
    onAddPhotos: () -> Unit,
    onSelectPhotoForEdit: (String?) -> Unit,
    onSaveManualPlacement: (String, Float) -> Unit,
    onJumpToPhoto: (Float) -> Unit,
    onDeletePhoto: (RoutePhoto) -> Unit,
    onClose: () -> Unit,
) {
    val playback by playbackState.collectAsStateWithLifecycle()
    PhotosSheet(
        route = route,
        timeline = timeline,
        photos = photos,
        selectedPhotoId = selectedPhotoId,
        currentProgress = playback.progress,
        focusCameraOnPhotos = focusCameraOnPhotos,
        isImporting = isImporting,
        mapStyle = mapStyle,
        onToggleFocusCamera = onToggleFocusCamera,
        onAddPhotos = onAddPhotos,
        onSelectPhotoForEdit = onSelectPhotoForEdit,
        onSaveManualPlacement = onSaveManualPlacement,
        onJumpToPhoto = onJumpToPhoto,
        onDeletePhoto = onDeletePhoto,
        onClose = onClose,
    )
}

@Composable
private fun AudioSheetHost(
    playbackState: StateFlow<PlaybackState>,
    track: AudioTrack?,
    isAnalyzing: Boolean,
    videoDurationSeconds: Int,
    onPickAudio: () -> Unit,
    onUpdateTrack: (AudioTrack) -> Unit,
    onRemoveAudio: () -> Unit,
    onClose: () -> Unit,
) {
    val playback by playbackState.collectAsStateWithLifecycle()
    AudioSheet(
        track = track,
        isAnalyzing = isAnalyzing,
        videoProgress = playback.progress,
        videoDurationSeconds = videoDurationSeconds,
        onPickAudio = onPickAudio,
        onUpdateTrack = onUpdateTrack,
        onRemoveAudio = onRemoveAudio,
        onClose = onClose,
    )
}
