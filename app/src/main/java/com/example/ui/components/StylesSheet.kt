package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.MapStylePreset
import com.example.data.QualityPreset
import com.example.data.RouteColorTheme
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.IceWhite
import com.example.ui.theme.NavyBorder
import com.example.ui.theme.NavyElevated
import com.example.ui.theme.NavyGlass
import com.example.ui.theme.SlateMuted

/**
 * Panel de personalización visual (Fase 5): calidad 3D, estilo de mapa y paleta de la ruta.
 */
@Composable
fun StylesSheet(
    qualityPreset: QualityPreset,
    mapStyle: MapStylePreset,
    routeColorTheme: RouteColorTheme,
    onSelectQuality: (QualityPreset) -> Unit,
    onSelectMapStyle: (MapStylePreset) -> Unit,
    onSelectRouteColor: (RouteColorTheme) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = NavyGlass,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, NavyBorder),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Estilos y rendimiento 3D", style = MaterialTheme.typography.titleLarge, color = IceWhite, modifier = Modifier.weight(1f))
                IconButton(onClick = onClose, modifier = Modifier.testTag("close_styles_button")) {
                    Icon(Icons.Rounded.Close, contentDescription = "Cerrar estilos", tint = IceWhite)
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Estilo del mapa", style = MaterialTheme.typography.labelMedium, color = SlateMuted)
                MapStylePreset.entries.chunked(2).forEach { rowPresets ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        rowPresets.forEach { preset ->
                            val selected = preset == mapStyle
                            Surface(
                                color = if (selected) CyanAccent.copy(alpha = 0.2f) else NavyElevated.copy(alpha = 0.78f),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, if (selected) CyanAccent else NavyBorder),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("map_style_${preset.id}")
                                    .clickable { onSelectMapStyle(preset) },
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp)) {
                                    Text(preset.label, style = MaterialTheme.typography.labelLarge, color = if (selected) CyanAccent else IceWhite, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Color de la ruta", style = MaterialTheme.typography.labelMedium, color = SlateMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    RouteColorTheme.entries.forEach { theme ->
                        val selected = theme == routeColorTheme
                        Surface(
                            color = if (selected) NavyElevated else NavyElevated.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) Color(theme.startColorArgb) else NavyBorder),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("route_color_${theme.id}")
                                .clickable { onSelectRouteColor(theme) },
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(
                                            Brush.horizontalGradient(
                                                listOf(Color(theme.startColorArgb), Color(theme.midColorArgb), Color(theme.endColorArgb)),
                                            ),
                                        ),
                                )
                                Text(theme.label, style = MaterialTheme.typography.labelMedium, color = IceWhite, maxLines = 1)
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Calidad 3D (fluidez)", style = MaterialTheme.typography.labelMedium, color = SlateMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    val items = listOf(
                        QualityPreset.LOW to "Baja",
                        QualityPreset.MEDIUM to "Media",
                        QualityPreset.HIGH to "Alta",
                    )
                    items.forEach { (preset, label) ->
                        val selected = preset == qualityPreset
                        Surface(
                            color = if (selected) CyanAccent.copy(alpha = 0.2f) else NavyElevated.copy(alpha = 0.78f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, if (selected) CyanAccent else NavyBorder),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("style_quality_${preset.id}")
                                .clickable { onSelectQuality(preset) },
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp)) {
                                Text(label, style = MaterialTheme.typography.labelLarge, color = if (selected) CyanAccent else IceWhite, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}
