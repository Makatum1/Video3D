package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Assessment
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.FlyoverSample
import com.example.data.FlyoverSpeed
import com.example.data.FlyoverTimeline
import com.example.data.ImportedRoute
import com.example.data.RouteColorTheme
import com.example.data.RoutePhoto
import com.example.data.RouteStatsCalculator
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.IceWhite
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MintOk
import com.example.ui.theme.NavyBorder
import com.example.ui.theme.NavyElevated
import com.example.ui.theme.NavyGlass
import com.example.ui.theme.SlateMuted
import com.example.ui.theme.SolarOrange
import com.example.ui.theme.VioletAccent
import java.util.Locale

/**
 * Panel inferior completo de Video3D: telemetría en vivo, perfil de altitud con fotos,
 * scrubber, reproducción 1x–16x y accesos rápidos a Fotos, Exportar y Resumen.
 */
@Composable
fun FlyoverControlsPanel(
    route: ImportedRoute,
    timeline: FlyoverTimeline,
    photos: List<RoutePhoto>,
    routeColorTheme: RouteColorTheme,
    sample: FlyoverSample,
    isPlaying: Boolean,
    progress: Float,
    playbackSpeed: FlyoverSpeed,
    followCamera: Boolean,
    onTogglePlayPause: () -> Unit,
    onSeek: (Float) -> Unit,
    onJumpBack: () -> Unit,
    onJumpForward: () -> Unit,
    onSelectSpeed: (FlyoverSpeed) -> Unit,
    hasAudio: Boolean = false,
    exportedVideosCount: Int = 0,
    onToggleFollowCamera: () -> Unit,
    onOpenPhotos: () -> Unit,
    onOpenAudio: () -> Unit,
    onOpenExport: () -> Unit,
    onOpenVideos: () -> Unit,
    onOpenSummary: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isFinished = progress >= 0.999f && !isPlaying
    val startColor = Color(routeColorTheme.startColorArgb)
    val midColor = Color(routeColorTheme.midColorArgb)
    val endColor = Color(routeColorTheme.endColorArgb)

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = NavyGlass,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, NavyBorder),
        tonalElevation = 8.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            // Nombre del GPX encima de la telemetría inferior
            Text(
                text = route.name,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = IceWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 2.dp),
            )

            // 1. Telemetría en vivo
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LiveMetricTile(stringResource(R.string.flyover_live_dist), RouteStatsCalculator.formatDistance(sample.distanceMeters), startColor, Modifier.weight(1.1f))
                LiveMetricTile(stringResource(R.string.flyover_live_alt), RouteStatsCalculator.formatElevation(sample.elevationMeters), IceWhite, Modifier.weight(0.95f))
                LiveMetricTile(stringResource(R.string.flyover_live_gain), RouteStatsCalculator.formatElevation(sample.cumulativeGainMeters), endColor, Modifier.weight(0.95f))
                LiveMetricTile(
                    stringResource(R.string.flyover_live_speed),
                    sample.instantSpeedKmh?.let { String.format(Locale("es", "ES"), "%.1f", it) + " km/h" } ?: "—",
                    midColor,
                    Modifier.weight(1.05f),
                )
            }

            // 2. Perfil de altitud interactivo con marcadores de foto
            ElevationProfileChart(
                timeline = timeline,
                photos = photos,
                routeColorTheme = routeColorTheme,
                progress = progress,
                minElevationMeters = route.stats.minElevationMeters,
                maxElevationMeters = route.stats.maxElevationMeters,
                onSeek = onSeek,
            )

            // 3. Barra de progreso
            Column {
                Slider(
                    value = progress.coerceIn(0f, 1f),
                    onValueChange = onSeek,
                    colors = SliderDefaults.colors(thumbColor = IceWhite, activeTrackColor = startColor, inactiveTrackColor = NavyBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(30.dp)
                        .testTag("flyover_progress_slider"),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        if (timeline.hasTimeData) "${stringResource(R.string.flyover_live_time)}: ${RouteStatsCalculator.formatDuration(sample.elapsedTimeMillis)}" else RouteStatsCalculator.formatDistance(sample.distanceMeters),
                        style = MaterialTheme.typography.labelSmall,
                        color = SlateMuted,
                    )
                    Text("${(progress * 100f).toInt()}%", style = MaterialTheme.typography.labelSmall, color = startColor)
                }
            }

            // 4. Fila de transporte
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                CompactPillToggle(
                    active = followCamera,
                    activeColor = MintOk,
                    icon = if (followCamera) Icons.Rounded.Videocam else Icons.Rounded.VideocamOff,
                    label = if (followCamera) "Cámara" else "Libre",
                    contentDescription = stringResource(R.string.cd_toggle_follow_camera),
                    onClick = onToggleFollowCamera,
                    testTag = "toggle_follow_camera_button",
                )

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = onJumpBack, modifier = Modifier.testTag("flyover_back_button")) {
                        Icon(Icons.Rounded.FastRewind, contentDescription = stringResource(R.string.flyover_back), tint = IceWhite, modifier = Modifier.size(23.dp))
                    }
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(startColor, midColor, endColor)))
                            .testTag("flyover_play_pause_button")
                            .clickable(onClick = onTogglePlayPause),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = when {
                                isPlaying -> Icons.Rounded.Pause
                                isFinished -> Icons.Rounded.Replay
                                else -> Icons.Rounded.PlayArrow
                            },
                            contentDescription = when {
                                isPlaying -> stringResource(R.string.flyover_pause)
                                isFinished -> stringResource(R.string.flyover_restart)
                                else -> stringResource(R.string.flyover_play)
                            },
                            tint = DeepNavy,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    IconButton(onClick = onJumpForward, modifier = Modifier.testTag("flyover_forward_button")) {
                        Icon(Icons.Rounded.FastForward, contentDescription = stringResource(R.string.flyover_forward), tint = IceWhite, modifier = Modifier.size(23.dp))
                    }
                }

                CompactPillToggle(
                    active = false,
                    activeColor = CyanAccent,
                    icon = Icons.Rounded.Assessment,
                    label = "Datos",
                    contentDescription = stringResource(R.string.cd_toggle_summary_sheet),
                    onClick = onOpenSummary,
                    testTag = "open_summary_button",
                )
            }

            // 5. Velocidades 0,5x–16x + accesos rápidos a Fotos, Música y Exportar
            val pendingPhotos = photos.count { !it.isPlaced }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                QuickActionChip(
                    icon = Icons.Rounded.PhotoLibrary,
                    label = when {
                        photos.isEmpty() -> "Fotos"
                        pendingPhotos > 0 -> "Fotos (${photos.size}) · $pendingPhotos!"
                        else -> "Fotos (${photos.size})"
                    },
                    accent = VioletAccent,
                    onClick = onOpenPhotos,
                    testTag = "open_photos_button",
                )
                QuickActionChip(
                    icon = Icons.Rounded.MusicNote,
                    label = if (hasAudio) "Música ✓" else "Música",
                    accent = CyanAccent,
                    onClick = onOpenAudio,
                    testTag = "open_audio_button",
                )
                QuickActionChip(
                    icon = Icons.Rounded.MovieCreation,
                    label = "Exportar",
                    accent = SolarOrange,
                    onClick = onOpenExport,
                    testTag = "open_export_button",
                )
                QuickActionChip(
                    icon = Icons.Rounded.VideoLibrary,
                    label = if (exportedVideosCount > 0) "Vídeos ($exportedVideosCount)" else "Vídeos",
                    accent = MintOk,
                    onClick = onOpenVideos,
                    testTag = "open_videos_button",
                )
                FlyoverSpeed.entries.forEach { speed ->
                    val selected = speed == playbackSpeed
                    Surface(
                        color = if (selected) startColor.copy(alpha = 0.22f) else NavyElevated.copy(alpha = 0.72f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, if (selected) startColor else NavyBorder.copy(alpha = 0.8f)),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("speed_chip_${speed.label}")
                            .clickable { onSelectSpeed(speed) },
                    ) {
                        Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
                            Text(
                                speed.label,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 12.sp,
                                color = if (selected) startColor else IceWhite,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickActionChip(
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit,
    testTag: String,
) {
    Surface(
        color = accent.copy(alpha = 0.16f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.6f)),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag(testTag)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = IceWhite, maxLines = 1)
        }
    }
}

@Composable
private fun LiveMetricTile(label: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(NavyElevated.copy(alpha = 0.78f))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = SlateMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, fontFamily = JetBrainsMonoFontFamily, fontWeight = FontWeight.Bold, fontSize = 11.5.sp, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CompactPillToggle(
    active: Boolean,
    activeColor: Color,
    icon: ImageVector,
    label: String,
    contentDescription: String,
    onClick: () -> Unit,
    testTag: String,
) {
    Surface(
        color = if (active) activeColor.copy(alpha = 0.18f) else NavyElevated.copy(alpha = 0.8f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (active) activeColor.copy(alpha = 0.75f) else NavyBorder),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag(testTag)
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(icon, contentDescription = contentDescription, tint = if (active) activeColor else IceWhite, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.height(1.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = if (active) activeColor else SlateMuted, maxLines = 1)
        }
    }
}

/**
 * Botón compacto de velocidad (0,5x, 1x, 2x, 4x, 8x, 16x) con menú desplegable
 * que respeta tanto la vista previa como el vídeo MP4 exportado.
 */
@Composable
fun SpeedSelectorButton(
    selectedSpeed: FlyoverSpeed,
    onSelectSpeed: (FlyoverSpeed) -> Unit,
    enabled: Boolean = true,
    testTag: String = "header_speed_button",
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val isDefault = selectedSpeed == FlyoverSpeed.X1
    val accentColor = if (isDefault) CyanAccent else Color(0xFFFB923C)

    Box(modifier = modifier) {
        Surface(
            color = accentColor.copy(alpha = if (enabled) 0.16f else 0.08f),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, accentColor.copy(alpha = if (enabled) 0.65f else 0.25f)),
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .heightIn(min = 36.dp)
                .testTag(testTag)
                .clickable(enabled = enabled) { expanded = true },
        ) {
            Row(
                modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = selectedSpeed.label,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = if (enabled) accentColor else SlateMuted,
                    maxLines = 1,
                )
                Icon(
                    imageVector = Icons.Rounded.ArrowDropDown,
                    contentDescription = "Cambiar velocidad del vídeo",
                    tint = if (enabled) accentColor else SlateMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = NavyElevated,
        ) {
            FlyoverSpeed.entries.forEach { speed ->
                val isSelected = speed == selectedSpeed
                DropdownMenuItem(
                    text = {
                        Text(
                            text = if (speed == FlyoverSpeed.X1) "${speed.label} (normal)" else speed.label,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) CyanAccent else IceWhite,
                        )
                    },
                    leadingIcon = if (isSelected) {
                        {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = CyanAccent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else null,
                    onClick = {
                        expanded = false
                        onSelectSpeed(speed)
                    },
                    modifier = Modifier.testTag("speed_menu_item_${speed.label}"),
                )
            }
        }
    }
}

