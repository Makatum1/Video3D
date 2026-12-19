package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.FlyoverTimeline
import com.example.data.RouteColorTheme
import com.example.data.RoutePhoto
import com.example.data.RouteStatsCalculator
import com.example.ui.theme.IceWhite
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.NavyElevated
import com.example.ui.theme.SlateMuted
import kotlin.math.max

/**
 * Perfil interactivo de altitud con gradiente configurable, cursor en vivo y puntos de fotos.
 */
@Composable
fun ElevationProfileChart(
    timeline: FlyoverTimeline,
    photos: List<RoutePhoto>,
    routeColorTheme: RouteColorTheme,
    progress: Float,
    minElevationMeters: Double?,
    maxElevationMeters: Double?,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val startColor = Color(routeColorTheme.startColorArgb)
    val midColor = Color(routeColorTheme.midColorArgb)
    val endColor = Color(routeColorTheme.endColorArgb)

    val samples = remember(timeline) {
        if (!timeline.hasElevationData || timeline.points.size < 2 || timeline.totalDistanceMeters <= 0.0) {
            emptyList()
        } else {
            val targetBuckets = minOf(120, timeline.points.size)
            val step = (timeline.points.size - 1).toDouble() / (targetBuckets - 1).toDouble()
            List(targetBuckets) { i ->
                val idx = (i * step).toInt().coerceIn(0, timeline.points.lastIndex)
                val normX = (timeline.cumulativeDistancesMeters[idx] / timeline.totalDistanceMeters).toFloat()
                val ele = timeline.points[idx].elevationMeters ?: minElevationMeters ?: 0.0
                normX to ele
            }
        }
    }

    val minEle = minElevationMeters ?: samples.minOfOrNull { it.second } ?: 0.0
    val maxEle = maxElevationMeters ?: samples.maxOfOrNull { it.second } ?: (minEle + 10.0)
    val eleRange = max(10.0, maxEle - minEle)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(NavyElevated.copy(alpha = 0.72f))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(stringResource(R.string.flyover_elevation_profile), style = MaterialTheme.typography.labelMedium, color = IceWhite)
            if (samples.isNotEmpty()) {
                Text(
                    "${RouteStatsCalculator.formatElevation(minEle)} – ${RouteStatsCalculator.formatElevation(maxEle)}",
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 10.sp,
                    color = SlateMuted,
                )
            } else {
                Text(stringResource(R.string.flyover_profile_hint), style = MaterialTheme.typography.labelMedium, color = SlateMuted)
            }
        }

        if (samples.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.flyover_no_elevation), style = MaterialTheme.typography.bodyMedium, color = SlateMuted)
            }
        } else {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .testTag("elevation_profile_chart")
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            onSeek((offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f))
                        }
                    }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures { change, _ ->
                            change.consume()
                            onSeek((change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f))
                        }
                    },
            ) {
                val w = size.width
                val h = size.height
                val topPad = 6f
                val bottomPad = 4f
                val usableH = (h - topPad - bottomPad).coerceAtLeast(1f)

                val linePath = Path()
                val fillPath = Path()
                samples.forEachIndexed { idx, (nx, ele) ->
                    val x = nx * w
                    val y = topPad + (1f - ((ele - minEle) / eleRange).toFloat().coerceIn(0f, 1f)) * usableH
                    if (idx == 0) {
                        linePath.moveTo(x, y); fillPath.moveTo(x, h); fillPath.lineTo(x, y)
                    } else {
                        linePath.lineTo(x, y); fillPath.lineTo(x, y)
                    }
                }
                fillPath.lineTo(w, h); fillPath.close()

                drawLine(Color.White.copy(alpha = 0.08f), Offset(0f, topPad + usableH * 0.5f), Offset(w, topPad + usableH * 0.5f), 1f)
                drawPath(fillPath, SlateMuted.copy(alpha = 0.16f))
                drawPath(linePath, SlateMuted.copy(alpha = 0.5f), style = Stroke(2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round))

                val cursorX = progress.coerceIn(0f, 1f) * w
                clipRect(0f, 0f, cursorX, h) {
                    drawPath(fillPath, Brush.verticalGradient(listOf(startColor.copy(alpha = 0.40f), midColor.copy(alpha = 0.12f))))
                    drawPath(linePath, Brush.horizontalGradient(listOf(startColor, midColor, endColor)), style = Stroke(3.6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }

                // Puntos luminosos de fotos ubicadas a lo largo del perfil
                photos.filter { it.isPlaced }.forEach { photo ->
                    val rp = photo.routeProgress ?: return@forEach
                    val px = rp.coerceIn(0f, 1f) * w
                    val pe = timeline.sampleAt(rp).elevationMeters ?: minEle
                    val py = topPad + (1f - ((pe - minEle) / eleRange).toFloat().coerceIn(0f, 1f)) * usableH
                    drawCircle(IceWhite, 5.5f, Offset(px, py))
                    drawCircle(midColor, 3.2f, Offset(px, py))
                }

                val curEle = timeline.sampleAt(progress).elevationMeters ?: minEle
                val cursorY = topPad + (1f - ((curEle - minEle) / eleRange).toFloat().coerceIn(0f, 1f)) * usableH
                drawLine(IceWhite.copy(alpha = 0.72f), Offset(cursorX, 0f), Offset(cursorX, h), 2f)
                drawCircle(startColor.copy(alpha = 0.35f), 12f, Offset(cursorX, cursorY))
                drawCircle(IceWhite, 6f, Offset(cursorX, cursorY))
                drawCircle(endColor, 3.2f, Offset(cursorX, cursorY))
            }
        }
    }
}
