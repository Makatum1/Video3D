package com.example.ui.components

import android.graphics.Bitmap
import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.ExportedVideoItem
import com.example.data.RouteStatsCalculator
import com.example.data.VideoExporter
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.IceWhite
import com.example.ui.theme.MintOk
import com.example.ui.theme.NavyBorder
import com.example.ui.theme.NavyElevated
import com.example.ui.theme.NavyGlass
import com.example.ui.theme.RoseError
import com.example.ui.theme.SlateMuted
import com.example.ui.theme.SolarOrange
import kotlinx.coroutines.delay
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Apartado de vídeos MP4 creados localmente (cacheDir/exports).
 * Permite reproducir, guardar en galería, compartir o borrar cada vídeo.
 */
@Composable
fun CreatedVideosSheet(
    videos: List<ExportedVideoItem>,
    onPlayVideo: (ExportedVideoItem) -> Unit,
    onSaveToGallery: (ExportedVideoItem) -> Unit,
    onShareVideo: (ExportedVideoItem) -> Unit,
    onDeleteVideo: (ExportedVideoItem) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingDelete by remember { mutableStateOf<ExportedVideoItem?>(null) }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = 540.dp),
        color = NavyGlass,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, NavyBorder),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Vídeos creados (${videos.size})",
                        style = MaterialTheme.typography.titleLarge,
                        color = IceWhite,
                    )
                    Text(
                        "Se conservan los 3 más recientes en caché. Guárdalos en galería para conservarlos.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SlateMuted,
                    )
                }
                IconButton(onClick = onClose, modifier = Modifier.testTag("close_videos_button")) {
                    Icon(Icons.Rounded.Close, contentDescription = "Cerrar vídeos creados", tint = IceWhite)
                }
            }

            if (videos.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        Icons.Rounded.VideoLibrary,
                        contentDescription = null,
                        tint = SlateMuted,
                        modifier = Modifier.size(34.dp),
                    )
                    Text(
                        "Aún no has creado ningún vídeo MP4.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = IceWhite,
                    )
                    Text(
                        "Abre una ruta GPX y pulsa «Exportar» para generar tu primer sobrevuelo en vídeo.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SlateMuted,
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f, fill = false),
                ) {
                    items(videos, key = { it.filePath }) { video ->
                        CreatedVideoCard(
                            video = video,
                            onPlay = { onPlayVideo(video) },
                            onSave = { onSaveToGallery(video) },
                            onShare = { onShareVideo(video) },
                            onDelete = { pendingDelete = video },
                        )
                    }
                }
            }
        }
    }

    pendingDelete?.let { video ->
        DeleteVideoConfirmDialog(
            video = video,
            onConfirm = {
                pendingDelete = null
                onDeleteVideo(video)
            },
            onDismiss = { pendingDelete = null },
        )
    }
}

@Composable
private fun CreatedVideoCard(
    video: ExportedVideoItem,
    onPlay: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    val thumbnail by produceState<Bitmap?>(initialValue = null, key1 = video.filePath, key2 = video.lastModifiedMillis) {
        value = VideoExporter.loadVideoThumbnail(File(video.filePath))
    }
    androidx.compose.runtime.DisposableEffect(thumbnail) {
        val current = thumbnail
        onDispose {
            runCatching { current?.recycle() }
        }
    }

    Surface(
        color = NavyElevated.copy(alpha = 0.82f),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, NavyBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onPlay)
                    .testTag("play_created_video_${video.fileName}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 76.dp, height = 64.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(DeepNavy),
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = thumbnail
                    if (bmp != null && !bmp.isRecycled) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Miniatura de ${friendlyVideoName(video.fileName)}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(Icons.Rounded.Movie, contentDescription = null, tint = SlateMuted, modifier = Modifier.size(26.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Reproducir", tint = IceWhite, modifier = Modifier.size(18.dp))
                    }
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        friendlyVideoName(video.fileName),
                        style = MaterialTheme.typography.titleMedium,
                        color = IceWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val metaParts = buildList {
                        video.durationMillis?.let { add(RouteStatsCalculator.formatDuration(it)) }
                        if (video.width != null && video.height != null) add("${video.width}×${video.height}")
                        add(formatSizeMb(video.sizeBytes))
                    }.joinToString(" · ")
                    Text(metaParts, style = MaterialTheme.typography.labelSmall, color = SlateMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(formatVideoDate(video.lastModifiedMillis), style = MaterialTheme.typography.labelMedium, color = SlateMuted)
                        if (video.savedToGallery) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MintOk, modifier = Modifier.size(13.dp))
                                Text("En galería", style = MaterialTheme.typography.labelSmall, color = MintOk)
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedButton(
                    onClick = onSave,
                    enabled = !video.savedToGallery,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("save_created_video_${video.fileName}"),
                ) {
                    Icon(
                        if (video.savedToGallery) Icons.Rounded.CheckCircle else Icons.Rounded.Download,
                        contentDescription = null,
                        tint = if (video.savedToGallery) MintOk else CyanAccent,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        if (video.savedToGallery) "Guardado" else "Guardar",
                        color = if (video.savedToGallery) MintOk else CyanAccent,
                        maxLines = 1,
                    )
                }
                OutlinedButton(
                    onClick = onShare,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("share_created_video_${video.fileName}"),
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, tint = IceWhite, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("Compartir", color = IceWhite, maxLines = 1)
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("delete_created_video_${video.fileName}"),
                ) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Borrar vídeo", tint = RoseError, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/**
 * Reproductor de vídeo MP4 a pantalla completa con acciones directas de exportar (guardar en galería),
 * compartir y borrar.
 */
@Composable
fun VideoPreviewDialog(
    video: ExportedVideoItem,
    onSaveToGallery: (ExportedVideoItem) -> Unit,
    onShareVideo: (ExportedVideoItem) -> Unit,
    onDeleteVideo: (ExportedVideoItem) -> Unit,
    onClose: () -> Unit,
) {
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var isPrepared by remember { mutableStateOf(false) }
    var hasEnded by remember { mutableStateOf(false) }
    var playbackError by remember { mutableStateOf(false) }
    var positionMs by remember { mutableIntStateOf(0) }
    var durationMs by remember { mutableIntStateOf((video.durationMillis ?: 0L).toInt().coerceAtLeast(0)) }
    var pendingDelete by remember { mutableStateOf(false) }

    LaunchedEffect(isPlaying, isPrepared) {
        if (!isPlaying || !isPrepared) return@LaunchedEffect
        while (isPlaying) {
            val vv = videoViewRef
            if (vv != null) {
                runCatching { positionMs = vv.currentPosition }
            }
            delay(200L)
        }
    }

    DisposableEffect(video.filePath) {
        onDispose {
            runCatching { videoViewRef?.stopPlayback() }
            videoViewRef = null
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = DeepNavy,
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding(),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Cabecera del reproductor
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            friendlyVideoName(video.fileName),
                            style = MaterialTheme.typography.titleMedium,
                            color = IceWhite,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val info = buildList {
                            if (video.width != null && video.height != null) add("${video.width}×${video.height}")
                            add(formatSizeMb(video.sizeBytes))
                        }.joinToString(" · ")
                        Text(info, style = MaterialTheme.typography.labelSmall, color = SlateMuted)
                    }
                    IconButton(
                        onClick = { pendingDelete = true },
                        modifier = Modifier.testTag("preview_delete_video_button"),
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Borrar vídeo", tint = RoseError)
                    }
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.testTag("preview_close_video_button"),
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Cerrar reproductor", tint = IceWhite)
                    }
                }

                // Área de vídeo
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    if (playbackError) {
                        Text(
                            "No se pudo reproducir este vídeo en el dispositivo.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = RoseError,
                        )
                    } else {
                        AndroidView(
                            factory = { ctx ->
                                VideoView(ctx).apply {
                                    setOnPreparedListener { mp ->
                                        isPrepared = true
                                        durationMs = mp.duration.coerceAtLeast(0)
                                        hasEnded = false
                                        mp.isLooping = false
                                        start()
                                        isPlaying = true
                                    }
                                    setOnCompletionListener {
                                        isPlaying = false
                                        hasEnded = true
                                        positionMs = durationMs
                                    }
                                    setOnErrorListener { _, _, _ ->
                                        playbackError = true
                                        isPlaying = false
                                        true
                                    }
                                    setVideoURI(Uri.fromFile(File(video.filePath)))
                                    videoViewRef = this
                                }
                            },
                            update = { view ->
                                videoViewRef = view
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val vv = videoViewRef ?: return@clickable
                                    if (!isPrepared) return@clickable
                                    if (isPlaying) {
                                        vv.pause()
                                        isPlaying = false
                                    } else {
                                        if (hasEnded) {
                                            vv.seekTo(0)
                                            positionMs = 0
                                            hasEnded = false
                                        }
                                        vv.start()
                                        isPlaying = true
                                    }
                                },
                        )
                    }
                }

                // Controles de reproducción + exportar (guardar en galería / compartir)
                Surface(
                    color = NavyGlass,
                    border = BorderStroke(1.dp, NavyBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val safeDuration = durationMs.coerceAtLeast(1)
                        Slider(
                            value = (positionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f),
                            onValueChange = { fraction ->
                                val target = (fraction * safeDuration).toInt()
                                positionMs = target
                                hasEnded = false
                                runCatching { videoViewRef?.seekTo(target) }
                            },
                            enabled = isPrepared && !playbackError,
                            colors = SliderDefaults.colors(
                                thumbColor = IceWhite,
                                activeTrackColor = CyanAccent,
                                inactiveTrackColor = NavyBorder,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(30.dp)
                                .testTag("preview_video_slider"),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                "${RouteStatsCalculator.formatDuration(positionMs.toLong())} / ${RouteStatsCalculator.formatDuration(durationMs.toLong())}",
                                style = MaterialTheme.typography.labelSmall,
                                color = SlateMuted,
                            )
                            Box(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(CyanAccent)
                                    .testTag("preview_play_pause_button")
                                    .clickable(enabled = isPrepared && !playbackError) {
                                        val vv = videoViewRef ?: return@clickable
                                        if (isPlaying) {
                                            vv.pause()
                                            isPlaying = false
                                        } else {
                                            if (hasEnded) {
                                                vv.seekTo(0)
                                                positionMs = 0
                                                hasEnded = false
                                            }
                                            vv.start()
                                            isPlaying = true
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = when {
                                        isPlaying -> Icons.Rounded.Pause
                                        hasEnded -> Icons.Rounded.Replay
                                        else -> Icons.Rounded.PlayArrow
                                    },
                                    contentDescription = when {
                                        isPlaying -> "Pausar vídeo"
                                        hasEnded -> "Volver a reproducir"
                                        else -> "Reproducir vídeo"
                                    },
                                    tint = DeepNavy,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                            Text(
                                if (video.savedToGallery) "Guardado" else "Solo caché",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (video.savedToGallery) MintOk else SolarOrange,
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = { onSaveToGallery(video) },
                                enabled = !video.savedToGallery,
                                colors = ButtonDefaults.buttonColors(containerColor = CyanAccent, contentColor = DeepNavy),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("preview_save_video_button"),
                            ) {
                                Icon(
                                    if (video.savedToGallery) Icons.Rounded.CheckCircle else Icons.Rounded.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    if (video.savedToGallery) "Guardado" else "Guardar en galería",
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }
                            OutlinedButton(
                                onClick = { onShareVideo(video) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("preview_share_video_button"),
                            ) {
                                Icon(Icons.Rounded.Share, contentDescription = null, tint = IceWhite, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Compartir", color = IceWhite, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }

    if (pendingDelete) {
        DeleteVideoConfirmDialog(
            video = video,
            onConfirm = {
                pendingDelete = false
                onDeleteVideo(video)
            },
            onDismiss = { pendingDelete = false },
        )
    }
}

@Composable
private fun DeleteVideoConfirmDialog(
    video: ExportedVideoItem,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NavyElevated,
        title = { Text("¿Borrar vídeo?", color = IceWhite, style = MaterialTheme.typography.titleMedium) },
        text = {
            Text(
                if (video.savedToGallery) {
                    "Se eliminará «${friendlyVideoName(video.fileName)}» de la caché de la app. La copia guardada en Movies/Video3D se conservará."
                } else {
                    "Se eliminará «${friendlyVideoName(video.fileName)}» de la app. Si no lo has guardado en galería, lo perderás."
                },
                color = SlateMuted,
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.testTag("confirm_delete_video_button"),
            ) {
                Text("Borrar", color = RoseError)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("cancel_delete_video_button"),
            ) {
                Text("Cancelar", color = IceWhite)
            }
        },
    )
}

private fun friendlyVideoName(fileName: String): String {
    val withoutExt = fileName.removeSuffix(".mp4").removeSuffix(".MP4")
    val withoutPrefix = withoutExt.removePrefix("video3d_")
    val withoutStamp = withoutPrefix.replace(Regex("_\\d{10,}$"), "")
    return withoutStamp.replace('_', ' ').trim().ifBlank { "Vídeo 3D" }
}

private fun formatSizeMb(bytes: Long): String {
    val mb = bytes / (1024f * 1024f)
    return String.format(Locale("es", "ES"), "%.1f MB", mb)
}

private fun formatVideoDate(epochMillis: Long): String {
    return try {
        SimpleDateFormat("dd MMM · HH:mm", Locale("es", "ES")).format(Date(epochMillis))
    } catch (_: Exception) {
        ""
    }
}
