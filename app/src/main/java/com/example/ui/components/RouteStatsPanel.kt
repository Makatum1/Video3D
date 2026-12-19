package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.SouthEast
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.ImportedRoute
import com.example.data.RouteStatsCalculator
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.IceWhite
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MintOk
import com.example.ui.theme.NavyBorder
import com.example.ui.theme.NavyElevated
import com.example.ui.theme.NavyGlass
import com.example.ui.theme.SlateMuted
import com.example.ui.theme.SolarOrange
import com.example.ui.theme.VioletAccent

/**
 * Panel inferior flotante con las estadísticas calculadas sobre la ruta limpia
 * y el informe detallado de limpieza de datos GPS.
 */
@Composable
fun RouteStatsPanel(
    route: ImportedRoute,
    isExpanded: Boolean,
    showCleaningDetails: Boolean,
    onToggleExpanded: () -> Unit,
    onToggleCleaningDetails: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val stats = route.stats
    val report = route.cleaningReport

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = NavyGlass,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, NavyBorder),
        tonalElevation = 8.dp,
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            // Cabecera compacta con botón para plegar / desplegar estadísticas
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(MintOk),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.stats_section_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = IceWhite,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(
                        R.string.cleaning_points_kept,
                        report.keptPointCount,
                        report.rawPointCount,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = CyanAccent,
                )
                IconButton(
                    onClick = onToggleExpanded,
                    modifier = Modifier.testTag("toggle_stats_button"),
                ) {
                    Icon(
                        imageVector = if (isExpanded) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess,
                        contentDescription = stringResource(R.string.cd_toggle_stats_sheet),
                        tint = IceWhite,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            // Tres métricas principales siempre visibles incluso plegado
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = if (isExpanded) 12.dp else 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HeroStatChip(
                    icon = Icons.Rounded.Route,
                    label = stringResource(R.string.stat_distance),
                    value = RouteStatsCalculator.formatDistance(stats.distanceMeters),
                    accent = CyanAccent,
                    modifier = Modifier.weight(1f),
                )
                HeroStatChip(
                    icon = Icons.Rounded.NorthEast,
                    label = stringResource(R.string.stat_elevation_gain),
                    value = RouteStatsCalculator.formatElevation(stats.elevationGainMeters),
                    accent = SolarOrange,
                    modifier = Modifier.weight(1f),
                )
                HeroStatChip(
                    icon = Icons.Rounded.SouthEast,
                    label = stringResource(R.string.stat_elevation_loss),
                    value = RouteStatsCalculator.formatElevation(stats.elevationLossMeters),
                    accent = VioletAccent,
                    modifier = Modifier.weight(1f),
                )
            }

            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically(),
                exit = shrinkVertically(),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HorizontalDivider(color = NavyBorder.copy(alpha = 0.7f))

                    // Rejilla de 6 métricas secundarias
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SecondaryStatCell(
                            label = stringResource(R.string.stat_total_time),
                            value = RouteStatsCalculator.formatDuration(stats.totalTimeMillis),
                            modifier = Modifier.weight(1f),
                        )
                        SecondaryStatCell(
                            label = stringResource(R.string.stat_moving_time),
                            value = RouteStatsCalculator.formatDuration(stats.movingTimeMillis),
                            modifier = Modifier.weight(1f),
                        )
                        SecondaryStatCell(
                            label = stringResource(R.string.stat_avg_speed),
                            value = RouteStatsCalculator.formatSpeed(stats.averageSpeedKmh),
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SecondaryStatCell(
                            label = stringResource(R.string.stat_avg_pace),
                            value = RouteStatsCalculator.formatPace(stats.averagePaceMinPerKm),
                            modifier = Modifier.weight(1f),
                        )
                        SecondaryStatCell(
                            label = stringResource(R.string.stat_max_alt),
                            value = RouteStatsCalculator.formatElevation(stats.maxElevationMeters),
                            modifier = Modifier.weight(1f),
                        )
                        SecondaryStatCell(
                            label = stringResource(R.string.stat_min_alt),
                            value = RouteStatsCalculator.formatElevation(stats.minElevationMeters),
                            modifier = Modifier.weight(1f),
                        )
                    }

                    // Botón de detalle de limpieza GPS (mínimo 48.dp de alto)
                    Surface(
                        color = NavyElevated.copy(alpha = 0.85f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, NavyBorder.copy(alpha = 0.85f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("toggle_cleaning_button")
                            .clickable(onClick = onToggleCleaningDetails),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoFixHigh,
                                contentDescription = null,
                                tint = MintOk,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.cleaning_title),
                                style = MaterialTheme.typography.labelLarge,
                                color = IceWhite,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = if (showCleaningDetails) {
                                    stringResource(R.string.cleaning_hide_details)
                                } else {
                                    stringResource(R.string.cleaning_show_details)
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = CyanAccent,
                            )
                        }
                    }

                    AnimatedVisibility(visible = showCleaningDetails) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(NavyElevated.copy(alpha = 0.55f))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            CleaningLine(
                                text = stringResource(R.string.cleaning_jumps_removed, report.gpsJumpsRemoved),
                                highlight = report.gpsJumpsRemoved > 0,
                            )
                            CleaningLine(
                                text = stringResource(R.string.cleaning_duplicates_removed, report.duplicatesRemoved),
                                highlight = report.duplicatesRemoved > 0,
                            )
                            CleaningLine(
                                text = "Picos de altitud suavizados: ${report.elevationSpikesClamped}",
                                highlight = report.elevationSpikesClamped > 0,
                            )
                            if (report.invalidRemoved > 0) {
                                CleaningLine(
                                    text = "Coordenadas inválidas descartadas: ${report.invalidRemoved}",
                                    highlight = true,
                                )
                            }
                            CleaningLine(
                                text = stringResource(
                                    R.string.cleaning_pauses_summary,
                                    RouteStatsCalculator.formatDuration(report.totalPauseMillis),
                                ),
                                highlight = report.totalPauseMillis > 0L,
                            )

                            if (!stats.hasTimeData) {
                                WarningLine(text = stringResource(R.string.cleaning_no_time_warning))
                            }
                            if (!stats.hasElevationData) {
                                WarningLine(text = stringResource(R.string.cleaning_no_ele_warning))
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(2.dp))
                }
            }
        }
    }
}

@Composable
private fun HeroStatChip(
    icon: ImageVector,
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(NavyElevated.copy(alpha = 0.72f))
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = SlateMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = value,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp,
            color = IceWhite,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SecondaryStatCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = SlateMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            color = IceWhite,
            maxLines = 1,
        )
    }
}

@Composable
private fun CleaningLine(text: String, highlight: Boolean) {
    Text(
        text = "• $text",
        style = MaterialTheme.typography.bodyMedium,
        color = if (highlight) IceWhite else SlateMuted,
    )
}

@Composable
private fun WarningLine(text: String) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(top = 4.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Info,
            contentDescription = null,
            tint = AmberWarn,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(15.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = AmberWarn,
        )
    }
}
