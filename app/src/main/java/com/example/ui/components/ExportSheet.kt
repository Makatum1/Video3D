package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.AudioTrack
import com.example.data.ExportAspectRatio
import com.example.data.ExportDuration
import com.example.data.ExportOptions
import com.example.data.ExportResolution
import com.example.data.ExportStatus
import com.example.data.FlyoverSpeed
import com.example.data.ImportedRoute
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.IceWhite
import com.example.ui.theme.MintOk
import com.example.ui.theme.NavyBorder
import com.example.ui.theme.NavyElevated
import com.example.ui.theme.NavyGlass
import com.example.ui.theme.RoseError
import com.example.ui.theme.SlateMuted
import java.util.Locale

/**
 * Panel de exportación MP4 H.264 + AAC (Relive 3D):
 * 1080p / 4K / 720p, duración coherente con el GPX o personalizada, validaciones claras
 * de fotos/pendientes/música, barra de progreso, guardado en galería y compartir nativo.
 */
@Composable
fun ExportSheet(
    route: ImportedRoute?,
    options: ExportOptions,
    status: ExportStatus,
    placedPhotoCount: Int,
    pendingPhotoCount: Int,
    outsideRoutePhotoCount: Int,
    audioTrack: AudioTrack?,
    hasMapSnapshotSupport: Boolean,
    exportedVideosCount: Int = 0,
    playbackSpeed: FlyoverSpeed = FlyoverSpeed.X1,
    onSelectSpeed: (FlyoverSpeed) -> Unit = {},
    onUpdateOptions: (ExportOptions) -> Unit,
    onStartExport: () -> Unit,
    onCancelExport: () -> Unit,
    onSaveToGallery: () -> Unit,
    onShareVideo: () -> Unit,
    onPreviewVideo: (String) -> Unit = {},
    onOpenVideos: () -> Unit = {},
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isEncoding = status is ExportStatus.Encoding
    val resolvedSec = options.resolvedDurationSeconds(route, playbackSpeed)
    val (outW, outH) = options.outputDimensions()

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = 580.dp),
        color = NavyGlass,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, NavyBorder),
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Exportar vídeo MP4", style = MaterialTheme.typography.titleLarge, color = IceWhite)
                    Text(
                        "H.264 · ${outW}×${outH} · $resolvedSec s · ${playbackSpeed.label} · 30 fps",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SlateMuted,
                    )
                }
                SpeedSelectorButton(
                    selectedSpeed = playbackSpeed,
                    onSelectSpeed = onSelectSpeed,
                    enabled = !isEncoding,
                    testTag = "export_speed_button",
                )
                IconButton(onClick = onClose, enabled = !isEncoding, modifier = Modifier.testTag("close_export_button")) {
                    Icon(Icons.Rounded.Close, contentDescription = "Cerrar exportación", tint = IceWhite)
                }
            }

            // Validaciones claras antes de exportar
            if (route == null) {
                ValidationNotice("Falta el archivo GPX. Importa una ruta antes de exportar.", RoseError)
            } else {
                if (placedPhotoCount == 0 && pendingPhotoCount == 0) {
                    ValidationNotice("No hay fotos añadidas. Puedes exportar solo el recorrido 3D o añadir fotos primero.", CyanAccent, info = true)
                }
                if (pendingPhotoCount > 0) {
                    ValidationNotice(
                        "$pendingPhotoCount foto(s) pendiente(s) de ubicación manual no aparecerán en el vídeo hasta que las ubiques.",
                        AmberWarn,
                    )
                }
                if (outsideRoutePhotoCount > 0) {
                    ValidationNotice(
                        "$outsideRoutePhotoCount foto(s) estaba(n) fuera del recorrido y se ajustó/ajustaron al punto más cercano.",
                        AmberWarn,
                    )
                }
                if (audioTrack == null) {
                    ValidationNotice("Sin canción cargada. El vídeo se exportará en silencio salvo que subas un MP3/WAV/M4A.", CyanAccent, info = true)
                }
            }

            OptionGroup(
                title = "Formato",
                items = ExportAspectRatio.entries.map { it.label to (options.aspectRatio == it) },
                enabled = !isEncoding,
                onSelect = { idx -> onUpdateOptions(options.copy(aspectRatio = ExportAspectRatio.entries[idx])) },
            )
            OptionGroup(
                title = "Duración base (${resolvedSec} s a ${playbackSpeed.label})",
                items = ExportDuration.entries.map { it.label to (options.duration == it) },
                enabled = !isEncoding,
                onSelect = { idx -> onUpdateOptions(options.copy(duration = ExportDuration.entries[idx])) },
            )
            OptionGroup(
                title = "Resolución",
                items = ExportResolution.entries.map { it.label to (options.resolution == it) },
                enabled = !isEncoding,
                onSelect = { idx -> onUpdateOptions(options.copy(resolution = ExportResolution.entries[idx])) },
            )

            if (options.resolution == ExportResolution.UHD_4K) {
                ValidationNotice(
                    "4K requiere mucha memoria y un codificador hardware compatible. Si falla en tu móvil, usa 1080p o 720p.",
                    AmberWarn,
                )
            }

            ToggleRow(
                label = "Mostrar estadísticas y barra en el vídeo",
                checked = options.showStats,
                enabled = !isEncoding,
                onCheckedChange = { onUpdateOptions(options.copy(showStats = it)) },
            )
            if (placedPhotoCount > 0) {
                ToggleRow(
                    label = "Incluir $placedPhotoCount foto(s) ubicada(s) con pin",
                    checked = options.includePhotos,
                    enabled = !isEncoding,
                    onCheckedChange = { onUpdateOptions(options.copy(includePhotos = it)) },
                )
            }
            if (audioTrack != null) {
                ToggleRow(
                    label = "Incluir música (${audioTrack.displayName})",
                    checked = options.includeAudio,
                    enabled = !isEncoding,
                    onCheckedChange = { onUpdateOptions(options.copy(includeAudio = it)) },
                )
            }
            if (hasMapSnapshotSupport) {
                ToggleRow(
                    label = "Usar captura del mapa satélite como fondo",
                    checked = options.useMapSnapshotBackground,
                    enabled = !isEncoding,
                    onCheckedChange = { onUpdateOptions(options.copy(useMapSnapshotBackground = it)) },
                )
            }

            when (status) {
                ExportStatus.Idle -> {
                    Button(
                        onClick = onStartExport,
                        enabled = route != null,
                        colors = ButtonDefaults.buttonColors(containerColor = CyanAccent, contentColor = DeepNavy),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("start_export_button"),
                    ) {
                        Icon(Icons.Rounded.MovieCreation, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Generar vídeo MP4", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
                    }
                }

                is ExportStatus.Encoding -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LinearProgressIndicator(
                            progress = { status.progress.coerceIn(0f, 1f) },
                            color = CyanAccent,
                            trackColor = NavyBorder,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(status.statusText, style = MaterialTheme.typography.bodyMedium, color = IceWhite, modifier = Modifier.weight(1f))
                            Text("${(status.progress * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = CyanAccent)
                        }
                        OutlinedButton(
                            onClick = onCancelExport,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("cancel_export_button"),
                        ) {
                            Text("Cancelar exportación", color = RoseError)
                        }
                    }
                }

                is ExportStatus.Success -> {
                    val sizeMb = status.sizeBytes / (1024f * 1024f)
                    Surface(
                        color = MintOk.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MintOk.copy(alpha = 0.55f)),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MintOk, modifier = Modifier.size(20.dp))
                                Text(
                                    "MP4 listo (${String.format(Locale("es", "ES"), "%.1f MB", sizeMb)}) · ${if (status.includedAudio) "con música" else "sin música"}",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = IceWhite,
                                )
                            }
                            if (status.savedToGallery) {
                                Text("Guardado en Movies/Video3D.", style = MaterialTheme.typography.bodyMedium, color = MintOk)
                            }
                            Button(
                                onClick = { onPreviewVideo(status.filePath) },
                                colors = ButtonDefaults.buttonColors(containerColor = MintOk, contentColor = DeepNavy),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("preview_exported_video_button"),
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Ver vídeo", fontWeight = FontWeight.Bold)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                Button(
                                    onClick = onSaveToGallery,
                                    enabled = !status.savedToGallery,
                                    colors = ButtonDefaults.buttonColors(containerColor = CyanAccent, contentColor = DeepNavy),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("save_video_gallery_button"),
                                ) {
                                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (status.savedToGallery) "Guardado" else "Guardar")
                                }
                                OutlinedButton(
                                    onClick = onShareVideo,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("share_video_button"),
                                ) {
                                    Icon(Icons.Rounded.Share, contentDescription = null, tint = IceWhite, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Compartir", color = IceWhite)
                                }
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = onStartExport,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) {
                        Text("Exportar otra versión", color = CyanAccent)
                    }
                }

                is ExportStatus.Error -> {
                    Surface(
                        color = RoseError.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, RoseError.copy(alpha = 0.55f)),
                    ) {
                        Text(status.message, style = MaterialTheme.typography.bodyMedium, color = IceWhite, modifier = Modifier.padding(12.dp))
                    }
                    Button(
                        onClick = onStartExport,
                        colors = ButtonDefaults.buttonColors(containerColor = CyanAccent, contentColor = DeepNavy),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) {
                        Text("Reintentar exportación")
                    }
                }
            }

            if (!isEncoding && exportedVideosCount > 0) {
                OutlinedButton(
                    onClick = onOpenVideos,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("export_open_videos_button"),
                ) {
                    Icon(Icons.Rounded.VideoLibrary, contentDescription = null, tint = IceWhite, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Ver vídeos creados ($exportedVideosCount)", color = IceWhite)
                }
            }
        }
    }
}

@Composable
private fun ValidationNotice(text: String, accent: Color, info: Boolean = false) {
    Surface(
        color = accent.copy(alpha = 0.12f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (info) Icons.Rounded.Info else Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp),
            )
            Text(text, style = MaterialTheme.typography.bodyMedium, color = IceWhite)
        }
    }
}

@Composable
private fun OptionGroup(
    title: String,
    items: List<Pair<String, Boolean>>,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = SlateMuted)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items.forEachIndexed { idx, (label, selected) ->
                Surface(
                    color = if (selected) CyanAccent.copy(alpha = 0.22f) else NavyElevated.copy(alpha = 0.78f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, if (selected) CyanAccent else NavyBorder),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clickable(enabled = enabled) { onSelect(idx) },
                ) {
                    Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) CyanAccent else IceWhite,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = IceWhite, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}
