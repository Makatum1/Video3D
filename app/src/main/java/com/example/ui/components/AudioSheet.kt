package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AudioTrack
import com.example.data.RouteStatsCalculator
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.IceWhite
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MintOk
import com.example.ui.theme.NavyBorder
import com.example.ui.theme.NavyElevated
import com.example.ui.theme.NavyGlass
import com.example.ui.theme.RoseError
import com.example.ui.theme.RoyalBlue
import com.example.ui.theme.SlateMuted
import com.example.ui.theme.SolarOrange
import com.example.ui.theme.VioletAccent

/**
 * Editor de canción sincronizada (MP3/WAV/M4A):
 * forma de onda real, beats detectados, recorte inicio/fin, offset, fade in/out, volumen, loop y beat sync.
 */
@Composable
fun AudioSheet(
    track: AudioTrack?,
    isAnalyzing: Boolean,
    videoProgress: Float,
    videoDurationSeconds: Int,
    onPickAudio: () -> Unit,
    onUpdateTrack: (AudioTrack) -> Unit,
    onRemoveAudio: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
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
                    Text("Música del vídeo", style = MaterialTheme.typography.titleLarge, color = IceWhite)
                    Text(
                        "MP3, WAV o M4A con forma de onda y beats.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SlateMuted,
                    )
                }
                IconButton(onClick = onClose, modifier = Modifier.testTag("close_audio_button")) {
                    Icon(Icons.Rounded.Close, contentDescription = "Cerrar audio", tint = IceWhite)
                }
            }

            // Selector de archivo de audio
            Surface(
                color = ElectricBlue,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .testTag("pick_audio_button")
                    .clickable(enabled = !isAnalyzing, onClick = onPickAudio),
            ) {
                Box(
                    modifier = Modifier.background(
                        androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(ElectricBlue, RoyalBlue)),
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        modifier = Modifier.padding(vertical = 12.dp, horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        if (isAnalyzing) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.White, strokeWidth = 2.2.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Analizando forma de onda y beats…", style = MaterialTheme.typography.labelLarge, color = Color.White)
                        } else {
                            Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                if (track == null) "Subir canción (MP3 / WAV / M4A)" else "Cambiar canción",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = Color.White,
                            )
                        }
                    }
                }
            }

            if (track == null) {
                Surface(
                    color = NavyElevated.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, NavyBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = SlateMuted, modifier = Modifier.size(22.dp))
                        Text(
                            "Aún no hay canción cargada. El vídeo se exportará sin música hasta que añadas un archivo MP3, WAV o M4A.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SlateMuted,
                        )
                    }
                }
            } else {
                // Tarjeta de info + eliminar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(NavyElevated.copy(alpha = 0.85f))
                        .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = CyanAccent, modifier = Modifier.size(22.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(track.displayName, style = MaterialTheme.typography.titleMedium, color = IceWhite, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "Duración: ${RouteStatsCalculator.formatDuration(track.durationMillis)} · Recorte: ${RouteStatsCalculator.formatDuration(track.effectiveDurationMs)} · ${track.beatTimestampsMs.size} beats",
                            style = MaterialTheme.typography.labelMedium,
                            color = SlateMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = onRemoveAudio, modifier = Modifier.testTag("remove_audio_button")) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Quitar canción", tint = RoseError)
                    }
                }

                // Forma de onda real con recorte, curvas fade y marcadores de beats
                WaveformPreview(
                    track = track,
                    videoProgress = videoProgress,
                    videoDurationSeconds = videoDurationSeconds,
                )

                // Recorte inicio / fin
                val durFloat = track.durationMillis.coerceAtLeast(1000L).toFloat()
                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Recortar inicio / fin", style = MaterialTheme.typography.labelMedium, color = SlateMuted)
                        Text(
                            "${RouteStatsCalculator.formatDuration(track.trimStartMs)} – ${RouteStatsCalculator.formatDuration(track.trimEndMs)}",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            color = CyanAccent,
                        )
                    }
                    RangeSlider(
                        value = (track.trimStartMs.toFloat()..track.trimEndMs.toFloat()),
                        valueRange = 0f..durFloat,
                        onValueChange = { range ->
                            val start = range.start.toLong().coerceIn(0L, track.durationMillis - 500L)
                            val end = range.endInclusive.toLong().coerceIn(start + 500L, track.durationMillis)
                            onUpdateTrack(track.copy(trimStartMs = start, trimEndMs = end))
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = IceWhite,
                            activeTrackColor = CyanAccent,
                            inactiveTrackColor = NavyBorder,
                        ),
                    )
                }

                // Offset
                LabeledSlider(
                    title = "Offset (inicio en el vídeo)",
                    valueLabel = String.format(java.util.Locale("es", "ES"), "%.1f s", track.offsetMs / 1000f),
                    value = track.offsetMs.toFloat(),
                    valueRange = 0f..10_000f,
                    onValueChange = { onUpdateTrack(track.copy(offsetMs = it.toLong())) },
                )

                // Fade in / out
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        LabeledSlider(
                            title = "Fade In",
                            valueLabel = String.format(java.util.Locale("es", "ES"), "%.1f s", track.fadeInMs / 1000f),
                            value = track.fadeInMs.toFloat(),
                            valueRange = 0f..5_000f,
                            onValueChange = { onUpdateTrack(track.copy(fadeInMs = it.toLong())) },
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        LabeledSlider(
                            title = "Fade Out",
                            valueLabel = String.format(java.util.Locale("es", "ES"), "%.1f s", track.fadeOutMs / 1000f),
                            value = track.fadeOutMs.toFloat(),
                            valueRange = 0f..5_000f,
                            onValueChange = { onUpdateTrack(track.copy(fadeOutMs = it.toLong())) },
                        )
                    }
                }

                // Volumen
                LabeledSlider(
                    title = "Volumen",
                    valueLabel = "${(track.volume * 100).toInt()}%",
                    value = track.volume,
                    valueRange = 0f..1f,
                    onValueChange = { onUpdateTrack(track.copy(volume = it)) },
                )

                // Loop + Beat sync
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Repetir canción para cubrir el vídeo", style = MaterialTheme.typography.bodyMedium, color = IceWhite, modifier = Modifier.weight(1f))
                    Switch(checked = track.loopToFit, onCheckedChange = { onUpdateTrack(track.copy(loopToFit = it)) })
                }
                val canSyncBeats = track.hasRealAnalysis && track.beatTimestampsMs.isNotEmpty()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Sincronizar fotos con beats",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (canSyncBeats) IceWhite else SlateMuted,
                        )
                        Text(
                            when {
                                !track.hasRealAnalysis -> "No se pudieron analizar beats reales en este dispositivo."
                                track.beatTimestampsMs.isEmpty() -> "No se detectaron beats suficientes en esta canción."
                                else -> "Ajusta la aparición de fotos cercanas al pulso musical."
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = SlateMuted,
                        )
                    }
                    Switch(
                        checked = track.syncPhotosToBeats && canSyncBeats,
                        enabled = canSyncBeats,
                        onCheckedChange = { onUpdateTrack(track.copy(syncPhotosToBeats = it)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun WaveformPreview(
    track: AudioTrack,
    videoProgress: Float,
    videoDurationSeconds: Int,
) {
    val peaks = track.waveformPeaks
    val dur = track.durationMillis.coerceAtLeast(1L).toFloat()
    val trimStartFrac = (track.trimStartMs / dur).coerceIn(0f, 1f)
    val trimEndFrac = (track.trimEndMs / dur).coerceIn(0f, 1f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(82.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(DeepNavy)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (peaks.isEmpty()) {
            Text(
                "Forma de onda no disponible para este archivo.",
                style = MaterialTheme.typography.labelMedium,
                color = SlateMuted,
            )
        } else Canvas(modifier = Modifier.fillMaxWidth().height(62.dp)) {
            val w = size.width
            val h = size.height
            val midY = h * 0.5f

            if (peaks.isNotEmpty()) {
                val barW = (w / peaks.size).coerceAtLeast(2f)
                peaks.forEachIndexed { i, amp ->
                    val frac = i.toFloat() / peaks.size.toFloat()
                    val inTrim = frac in trimStartFrac..trimEndFrac
                    val barH = (amp * h * 0.88f).coerceAtLeast(4f)
                    val x = i * barW
                    drawLine(
                        color = if (inTrim) CyanAccent else SlateMuted.copy(alpha = 0.25f),
                        start = Offset(x + barW * 0.5f, midY - barH * 0.5f),
                        end = Offset(x + barW * 0.5f, midY + barH * 0.5f),
                        strokeWidth = (barW * 0.62f).coerceAtLeast(1.6f),
                    )
                }
            }

            // Beats detectados dentro del rango recortado
            track.beatTimestampsMs.forEach { beatMs ->
                val frac = (beatMs / dur).coerceIn(0f, 1f)
                if (frac in trimStartFrac..trimEndFrac) {
                    val bx = frac * w
                    drawCircle(color = SolarOrange.copy(alpha = 0.85f), radius = 2.6f, center = Offset(bx, 4f))
                }
            }

            // Curvas fade in / fade out sobre el tramo seleccionado
            val sx = trimStartFrac * w
            val ex = trimEndFrac * w
            val fadeInW = ((track.fadeInMs / dur) * w).coerceAtMost((ex - sx) * 0.5f)
            val fadeOutW = ((track.fadeOutMs / dur) * w).coerceAtMost((ex - sx) * 0.5f)
            val envPath = Path().apply {
                moveTo(sx, h)
                lineTo(sx + fadeInW, 6f)
                lineTo(ex - fadeOutW, 6f)
                lineTo(ex, h)
            }
            drawPath(envPath, color = VioletAccent.copy(alpha = 0.8f), style = Stroke(width = 2.4f))

            // Cursor de reproducción sincronizado
            val videoMs = (videoProgress * videoDurationSeconds * 1000L).toLong()
            if (videoMs >= track.offsetMs) {
                val clipLen = track.effectiveDurationMs
                val rel = videoMs - track.offsetMs
                val inClipMs = if (track.loopToFit && clipLen > 0L) rel % clipLen else rel.coerceAtMost(clipLen)
                val playFrac = ((track.trimStartMs + inClipMs).toFloat() / dur).coerceIn(0f, 1f)
                val px = playFrac * w
                drawLine(color = MintOk, start = Offset(px, 0f), end = Offset(px, h), strokeWidth = 3f)
            }
        }
    }
}

@Composable
private fun LabeledSlider(
    title: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = SlateMuted)
            Text(valueLabel, fontFamily = JetBrainsMonoFontFamily, fontSize = 11.sp, color = IceWhite)
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            valueRange = valueRange,
            onValueChange = onValueChange,
            colors = SliderDefaults.colors(
                thumbColor = IceWhite,
                activeTrackColor = ElectricBlue,
                inactiveTrackColor = NavyBorder,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp),
        )
    }
}
