package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.FlyoverTimeline
import com.example.data.ImportedRoute
import com.example.data.MapStylePreset
import com.example.data.PlaybackState
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.IceWhite
import com.example.ui.theme.NavyBorder
import com.example.ui.theme.NavyGlass
import com.example.ui.theme.SlateMuted
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

private val StravaOrange = Color(0xFFFF6B00)

/**
 * HUD superior compacto con fondo semitransparente para el sobrevuelo 3D:
 * muestra título de la actividad, ritmo actual (min/km), distancia (km) y altitud (m).
 */
@Composable
fun FlyoverTopHud(
    playbackState: StateFlow<PlaybackState>,
    route: ImportedRoute,
    timeline: FlyoverTimeline,
    modifier: Modifier = Modifier,
) {
    val playback by playbackState.collectAsStateWithLifecycle()
    val sample = playback.currentSample ?: remember(timeline) { timeline.sampleAt(0f) }

    val distanceKm = sample.distanceMeters / 1000.0
    val paceText = formatPaceMinPerKm(sample.instantSpeedKmh, route.stats.averagePaceMinPerKm)
    val altText = sample.elevationMeters?.let { "${it.toInt()} m" } ?: "-- m"

    Surface(
        color = Color(0xB80A172A),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, NavyBorder),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = route.name,
                style = MaterialTheme.typography.labelLarge,
                color = IceWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HudMetricCell(label = "RITMO", value = paceText, accent = StravaOrange)
                HudMetricCell(
                    label = "DISTANCIA",
                    value = String.format(Locale.US, "%.2f km", distanceKm),
                    accent = IceWhite,
                )
                HudMetricCell(label = "ALTITUD", value = altText, accent = CyanAccent)
            }
        }
    }
}

@Composable
private fun HudMetricCell(
    label: String,
    value: String,
    accent: Color,
) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = SlateMuted,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = accent,
        )
    }
}

/**
 * Tarjeta de cierre al finalizar el sobrevuelo tras fitBounds 3D:
 * muestra ritmo medio, distancia total, desnivel positivo y botón para repetir.
 */
@Composable
fun FlyoverFinishSummaryCard(
    route: ImportedRoute,
    onRepeat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val totalKm = route.stats.distanceMeters / 1000.0
    val gainM = route.stats.elevationGainMeters?.toInt() ?: 0
    val avgPace = formatPaceFromMinPerKm(route.stats.averagePaceMinPerKm)

    Surface(
        color = Color(0xDC0A172A),
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, StravaOrange.copy(alpha = 0.7f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("flyover_finish_summary_card"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Recorrido completado · ${route.name}",
                style = MaterialTheme.typography.titleSmall,
                color = IceWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                HudMetricCell(label = "RITMO MEDIO", value = avgPace, accent = StravaOrange)
                HudMetricCell(
                    label = "DISTANCIA",
                    value = String.format(Locale.US, "%.2f km", totalKm),
                    accent = IceWhite,
                )
                HudMetricCell(label = "DESNIVEL +", value = "$gainM m", accent = CyanAccent)
            }
            Button(
                onClick = onRepeat,
                colors = ButtonDefaults.buttonColors(
                    containerColor = StravaOrange,
                    contentColor = DeepNavy,
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("repeat_flyover_button"),
            ) {
                Icon(Icons.Rounded.Replay, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Repetir sobrevuelo", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/**
 * Botón de capas para alternar entre los mapas existentes (Mapbox) y el nuevo Flyover 3D (PNOA + Terrarium).
 */
@Composable
fun MapLayersMenuButton(
    activeStyle: MapStylePreset,
    onSelectStyle: (MapStylePreset) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        Surface(
            onClick = { expanded = true },
            color = NavyGlass,
            shape = RoundedCornerShape(999.dp),
            border = BorderStroke(1.dp, NavyBorder),
            modifier = Modifier.testTag("map_layers_button"),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Layers,
                    contentDescription = "Capas de mapa",
                    tint = if (activeStyle == MapStylePreset.PNOA_FLYOVER) StravaOrange else CyanAccent,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "Capas · ${activeStyle.label}",
                    style = MaterialTheme.typography.labelMedium,
                    color = IceWhite,
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = DeepNavy,
        ) {
            MapStylePreset.entries.forEach { preset ->
                val selected = preset == activeStyle
                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = preset.label,
                                color = if (selected) StravaOrange else IceWhite,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = StravaOrange,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelectStyle(preset)
                    },
                )
            }
        }
    }
}

internal fun formatPaceMinPerKm(instantSpeedKmh: Double?, fallbackAvgPaceMinPerKm: Double?): String {
    val minPerKm = when {
        instantSpeedKmh != null && instantSpeedKmh > 0.5 -> 60.0 / instantSpeedKmh
        fallbackAvgPaceMinPerKm != null && fallbackAvgPaceMinPerKm > 0.0 -> fallbackAvgPaceMinPerKm
        else -> null
    }
    return formatPaceFromMinPerKm(minPerKm)
}

internal fun formatPaceFromMinPerKm(minPerKm: Double?): String {
    if (minPerKm == null || !minPerKm.isFinite() || minPerKm <= 0.0 || minPerKm > 99.0) {
        return "--:-- /km"
    }
    val totalSec = (minPerKm * 60.0).toInt()
    val mins = totalSec / 60
    val secs = totalSec % 60
    return String.format(Locale.US, "%d:%02d /km", mins, secs)
}
