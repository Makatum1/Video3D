package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EditLocationAlt
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.FlyoverTimeline
import com.example.data.ImportedRoute
import com.example.data.PhotoSource
import com.example.data.RoutePhoto
import com.example.data.RouteStatsCalculator
import com.example.ui.theme.AmberWarn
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
import android.graphics.BitmapFactory
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.example.R
import com.example.data.MapStylePreset
import com.example.data.SamplePuigCampana
import java.io.File
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.tan

/**
 * Panel completo de gestión de fotos sobre el recorrido (Relive 3D):
 * lectura EXIF, advertencias de fuera de recorrido o pendientes, cámara focus,
 * y editor manual arrastrando el pin sobre la línea del recorrido o eligiendo km / tiempo / trackpoint.
 */
@Composable
fun PhotosSheet(
    route: ImportedRoute,
    timeline: FlyoverTimeline,
    photos: List<RoutePhoto>,
    selectedPhotoId: String?,
    currentProgress: Float,
    focusCameraOnPhotos: Boolean,
    isImporting: Boolean,
    mapStyle: MapStylePreset = MapStylePreset.SATELLITE,
    onToggleFocusCamera: (Boolean) -> Unit,
    onAddPhotos: () -> Unit,
    onSelectPhotoForEdit: (String?) -> Unit,
    onSaveManualPlacement: (String, Float) -> Unit,
    onJumpToPhoto: (Float) -> Unit,
    onDeletePhoto: (RoutePhoto) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectedPhoto = photos.firstOrNull { it.id == selectedPhotoId }
    val pendingCount = photos.count { !it.isPlaced }
    val outsideCount = photos.count { it.isOutsideRoute }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = 590.dp),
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
                        if (selectedPhoto == null) "Fotos del recorrido (${photos.size})" else "Ubicar foto manualmente",
                        style = MaterialTheme.typography.titleLarge,
                        color = IceWhite,
                    )
                    Text(
                        if (selectedPhoto == null) "GPS EXIF, hora EXIF o asignación manual." else selectedPhoto.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = SlateMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = { if (selectedPhoto != null) onSelectPhotoForEdit(null) else onClose() },
                    modifier = Modifier.testTag("close_photos_button"),
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Cerrar fotos", tint = IceWhite)
                }
            }

            if (selectedPhoto != null) {
                ManualPhotoPlacementEditor(
                    photo = selectedPhoto,
                    route = route,
                    timeline = timeline,
                    fallbackProgress = currentProgress,
                    mapStyle = mapStyle,
                    pendingCount = pendingCount,
                    onSave = { newProgress ->
                        onSaveManualPlacement(selectedPhoto.id, newProgress)
                    },
                    onPreview = { p ->
                        onSaveManualPlacement(selectedPhoto.id, p)
                        onJumpToPhoto(p)
                    },
                    onCancel = { onSelectPhotoForEdit(null) },
                )
            } else {
                // Botón añadir fotos
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Brush.horizontalGradient(listOf(ElectricBlue, RoyalBlue)))
                        .testTag("add_photos_button")
                        .clickable(enabled = !isImporting, onClick = onAddPhotos),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        modifier = Modifier.padding(vertical = 12.dp, horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        if (isImporting) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.White, strokeWidth = 2.2.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Leyendo EXIF…", style = MaterialTheme.typography.labelLarge, color = Color.White)
                        } else {
                            Icon(Icons.Rounded.AddPhotoAlternate, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Subir una o varias fotos", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold), color = Color.White)
                        }
                    }
                }

                // Avisos claros de validación
                if (pendingCount > 0 || outsideCount > 0) {
                    Surface(
                        color = AmberWarn.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, AmberWarn.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = AmberWarn, modifier = Modifier.size(18.dp))
                            val text = buildString {
                                if (pendingCount > 0) append("$pendingCount pendiente(s) de ubicación manual. ")
                                if (outsideCount > 0) append("$outsideCount fuera del recorrido (>250 m), ajustada(s) al punto más cercano.")
                            }
                            Text(text.trim(), style = MaterialTheme.typography.bodyMedium, color = IceWhite)
                        }
                    }
                }

                // Opción de enfoque de cámara en fotos
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Enfocar cámara en cada foto", style = MaterialTheme.typography.bodyMedium, color = IceWhite)
                        Text("Zoom suave al pasar por una foto ubicada.", style = MaterialTheme.typography.labelMedium, color = SlateMuted)
                    }
                    Switch(checked = focusCameraOnPhotos, onCheckedChange = onToggleFocusCamera)
                }

                if (photos.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 22.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "No hay fotos aún. Sube fotos y la app leerá su GPS/hora EXIF o te pedirá ubicarlas manualmente.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SlateMuted,
                        )
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f, fill = false),
                    ) {
                        items(photos, key = { it.id }) { photo ->
                            PhotoRowCard(
                                photo = photo,
                                totalDistanceMeters = timeline.totalDistanceMeters,
                                onEditManual = { onSelectPhotoForEdit(photo.id) },
                                onJump = { photo.routeProgress?.let(onJumpToPhoto) },
                                onDelete = { onDeletePhoto(photo) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotoRowCard(
    photo: RoutePhoto,
    totalDistanceMeters: Double,
    onEditManual: () -> Unit,
    onJump: () -> Unit,
    onDelete: () -> Unit,
) {
    val badgeColor = when {
        !photo.isPlaced -> AmberWarn
        photo.isOutsideRoute && !photo.manualOverride -> AmberWarn
        photo.source == PhotoSource.EXIF_GPS -> MintOk
        photo.source == PhotoSource.EXIF_TIME -> VioletAccent
        else -> SolarOrange
    }

    val statusText = when {
        !photo.isPlaced -> "Pendiente de ubicación manual"
        photo.manualOverride -> "Manual (sobrescribe EXIF)"
        photo.isOutsideRoute -> "Fuera de ruta (${photo.distanceFromRouteMeters?.roundToInt() ?: 0} m)"
        else -> photo.source.label
    }

    val needsAttention = !photo.isPlaced || (photo.isOutsideRoute && !photo.manualOverride)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(NavyElevated.copy(alpha = 0.82f))
            .clickable(onClick = onEditManual)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                model = File(photo.filePath),
                contentDescription = photo.label,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = photo.isPlaced, onClick = onJump),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(photo.label, style = MaterialTheme.typography.titleMedium, color = IceWhite, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(badgeColor.copy(alpha = 0.18f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(statusText, style = MaterialTheme.typography.labelMedium, color = badgeColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (photo.routeProgress != null) {
                    val kmText = RouteStatsCalculator.formatDistance(photo.routeProgress * totalDistanceMeters)
                    Text("Punto: $kmText (${(photo.routeProgress * 100f).toInt()}%)", style = MaterialTheme.typography.labelSmall, color = SlateMuted)
                } else {
                    Text("Toca para elegir en la ruta dónde va esta foto.", style = MaterialTheme.typography.labelSmall, color = AmberWarn)
                }
            }
            if (needsAttention) {
                Surface(
                    color = AmberWarn.copy(alpha = 0.2f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, AmberWarn.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clickable(onClick = onEditManual)
                        .testTag("place_photo_${photo.id}"),
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
                        Text("Ubicar", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), color = AmberWarn)
                    }
                }
            } else {
                IconButton(onClick = onEditManual, modifier = Modifier.testTag("edit_photo_${photo.id}")) {
                    Icon(Icons.Rounded.EditLocationAlt, contentDescription = "Cambiar ubicación", tint = CyanAccent, modifier = Modifier.size(21.dp))
                }
            }
            IconButton(onClick = onDelete, modifier = Modifier.testTag("delete_photo_${photo.id}")) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Eliminar foto", tint = RoseError, modifier = Modifier.size(20.dp))
            }
        }
    }
}

private enum class PlacementMode(val label: String) {
    MAP_DRAG("Arrastrar"),
    KM("Km"),
    TIME("Tiempo"),
    POINT("Punto"),
}

@Composable
private fun ManualPhotoPlacementEditor(
    photo: RoutePhoto,
    route: ImportedRoute,
    timeline: FlyoverTimeline,
    fallbackProgress: Float,
    mapStyle: MapStylePreset,
    pendingCount: Int,
    onSave: (Float) -> Unit,
    onPreview: (Float) -> Unit,
    onCancel: () -> Unit,
) {
    var draftProgress by remember(photo.id) { mutableFloatStateOf(photo.routeProgress ?: fallbackProgress) }
    var mode by remember(photo.id) { mutableStateOf(PlacementMode.MAP_DRAG) }

    val sample = timeline.sampleAt(draftProgress)
    val totalKm = (timeline.totalDistanceMeters / 1000.0).coerceAtLeast(0.01)
    val curKm = sample.distanceMeters / 1000.0
    val totalTimeMs = (timeline.elapsedMillis?.lastOrNull() ?: 0L).coerceAtLeast(1L)

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AsyncImage(
                model = File(photo.filePath),
                contentDescription = photo.label,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(12.dp)),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "${RouteStatsCalculator.formatDistance(sample.distanceMeters)} · Punto #${sample.pointIndex + 1}/${timeline.points.size}",
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 12.sp,
                    color = CyanAccent,
                )
                if (timeline.hasTimeData) {
                    Text(
                        "Tiempo GPX: ${RouteStatsCalculator.formatDuration(sample.elapsedTimeMillis)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SlateMuted,
                    )
                }
                if (photo.latitude != null && photo.longitude != null) {
                    Text(
                        "GPS EXIF original guardado (override manual activo al guardar).",
                        style = MaterialTheme.typography.labelMedium,
                        color = AmberWarn,
                    )
                }
            }
        }

        if (!photo.isPlaced || (photo.isOutsideRoute && !photo.manualOverride)) {
            Surface(
                color = AmberWarn.copy(alpha = 0.14f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, AmberWarn.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = AmberWarn, modifier = Modifier.size(16.dp))
                    Text(
                        if (!photo.isPlaced) {
                            "No se encontró el punto exacto. Selecciona en el mapa o con Km/Tiempo/Punto dónde va."
                        } else {
                            "Foto detectada fuera del recorrido. Ajusta el pin al lugar exacto si hace falta."
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = IceWhite,
                    )
                }
            }
        }

        // Selector de método de posicionamiento
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            PlacementMode.entries.forEach { m ->
                val enabled = m != PlacementMode.TIME || timeline.hasTimeData
                val selected = mode == m
                Surface(
                    color = if (selected) CyanAccent.copy(alpha = 0.22f) else NavyElevated.copy(alpha = 0.78f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, if (selected) CyanAccent else NavyBorder),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clickable(enabled = enabled) { mode = m },
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
                        Text(
                            m.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = when {
                                !enabled -> SlateMuted.copy(alpha = 0.4f)
                                selected -> CyanAccent
                                else -> IceWhite
                            },
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        when (mode) {
            PlacementMode.MAP_DRAG -> {
                RoutePinDragCanvas(
                    route = route,
                    timeline = timeline,
                    mapStyle = mapStyle,
                    pinProgress = draftProgress,
                    onPinProgressChanged = { draftProgress = it },
                )
                Text("Toca o arrastra sobre el trazado para colocar el pin en el punto exacto.", style = MaterialTheme.typography.labelMedium, color = SlateMuted)
            }

            PlacementMode.KM -> {
                Column {
                    Text("Kilómetro: ${String.format(java.util.Locale("es", "ES"), "%.2f / %.2f km", curKm, totalKm)}", fontFamily = JetBrainsMonoFontFamily, fontSize = 12.sp, color = IceWhite)
                    Slider(
                        value = draftProgress,
                        onValueChange = { draftProgress = it },
                        colors = SliderDefaults.colors(thumbColor = IceWhite, activeTrackColor = CyanAccent, inactiveTrackColor = NavyBorder),
                    )
                }
            }

            PlacementMode.TIME -> {
                val curMs = sample.elapsedTimeMillis ?: 0L
                Column {
                    Text("Tiempo: ${RouteStatsCalculator.formatDuration(curMs)} / ${RouteStatsCalculator.formatDuration(totalTimeMs)}", fontFamily = JetBrainsMonoFontFamily, fontSize = 12.sp, color = IceWhite)
                    Slider(
                        value = (curMs.toFloat() / totalTimeMs.toFloat()).coerceIn(0f, 1f),
                        onValueChange = { targetFrac ->
                            val targetMs = (targetFrac * totalTimeMs).toLong()
                            val arr = timeline.elapsedMillis ?: return@Slider
                            var bestIdx = 0
                            var bestDiff = Long.MAX_VALUE
                            for (i in arr.indices) {
                                val diff = kotlin.math.abs(arr[i] - targetMs)
                                if (diff < bestDiff) { bestDiff = diff; bestIdx = i }
                            }
                            draftProgress = (timeline.cumulativeDistancesMeters[bestIdx] / timeline.totalDistanceMeters).toFloat().coerceIn(0f, 1f)
                        },
                        colors = SliderDefaults.colors(thumbColor = IceWhite, activeTrackColor = VioletAccent, inactiveTrackColor = NavyBorder),
                    )
                }
            }

            PlacementMode.POINT -> {
                val maxIdx = (timeline.points.size - 1).coerceAtLeast(1)
                Column {
                    Text("Trackpoint #${sample.pointIndex + 1} de ${timeline.points.size}", fontFamily = JetBrainsMonoFontFamily, fontSize = 12.sp, color = IceWhite)
                    Slider(
                        value = sample.pointIndex.toFloat(),
                        valueRange = 0f..maxIdx.toFloat(),
                        onValueChange = { idxFloat ->
                            val idx = idxFloat.roundToInt().coerceIn(0, maxIdx)
                            draftProgress = (timeline.cumulativeDistancesMeters[idx] / timeline.totalDistanceMeters).toFloat().coerceIn(0f, 1f)
                        },
                        colors = SliderDefaults.colors(thumbColor = IceWhite, activeTrackColor = SolarOrange, inactiveTrackColor = NavyBorder),
                    )
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Cancelar", color = SlateMuted)
            }
            TextButton(
                onClick = { onPreview(draftProgress) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("preview_manual_photo_button"),
            ) {
                Icon(Icons.Rounded.Visibility, contentDescription = null, tint = CyanAccent, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Vista previa", color = CyanAccent)
            }
            Spacer(modifier = Modifier.weight(1f))
            Button(
                onClick = { onSave(draftProgress) },
                colors = ButtonDefaults.buttonColors(containerColor = CyanAccent, contentColor = DeepNavy),
                modifier = Modifier.heightIn(min = 48.dp).testTag("save_manual_photo_button"),
            ) {
                Icon(Icons.Rounded.LocationOn, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(if (!photo.isPlaced && pendingCount > 1) "Siguiente" else "Guardar")
            }
        }
    }
}

private fun latToMercY(latDeg: Double): Double {
    val rad = Math.toRadians(latDeg.coerceIn(-85.0511, 85.0511))
    return ln(tan(Math.PI / 4.0 + rad / 2.0))
}

@Composable
private fun RoutePinDragCanvas(
    route: ImportedRoute,
    timeline: FlyoverTimeline,
    mapStyle: MapStylePreset,
    pinProgress: Float,
    onPinProgressChanged: (Float) -> Unit,
) {
    val context = LocalContext.current
    val isPuigRoute = remember(route.minLat, route.maxLat, route.minLon, route.maxLon) {
        SamplePuigCampana.containsRoute(route)
    }

    val mapBitmap by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(initialValue = null, key1 = isPuigRoute, key2 = mapStyle) {
        value = if (!isPuigRoute) {
            null
        } else {
            val resId = when (mapStyle) {
                MapStylePreset.NORMAL -> R.drawable.map_puig_campana_normal
                MapStylePreset.SATELLITE, MapStylePreset.PNOA_FLYOVER -> R.drawable.map_puig_campana_satelite
                MapStylePreset.OUTDOORS, MapStylePreset.DARK -> R.drawable.map_puig_campana_relieve
            }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val opts = BitmapFactory.Options().apply {
                        inScaled = false
                        inSampleSize = 2
                    }
                    BitmapFactory.decodeResource(context.resources, resId, opts)
                }.getOrNull()
            }
        }
    }
    DisposableEffect(mapBitmap) {
        onDispose {
            runCatching { mapBitmap?.recycle() }
        }
    }
    val mapImageBitmap = remember(mapBitmap) { mapBitmap?.asImageBitmap() }

    val puigCoords = remember(route, isPuigRoute) {
        if (!isPuigRoute) return@remember emptyList<Pair<Float, Float>>()
        val mercTop = latToMercY(SamplePuigCampana.MAP_MAX_LAT)
        val mercBottom = latToMercY(SamplePuigCampana.MAP_MIN_LAT)
        val lonSpan = (SamplePuigCampana.MAP_MAX_LON - SamplePuigCampana.MAP_MIN_LON).coerceAtLeast(1e-6)
        val mercSpan = (mercTop - mercBottom).coerceAtLeast(1e-6)
        route.mapPoints.map { pt ->
            val u = ((pt.longitude - SamplePuigCampana.MAP_MIN_LON) / lonSpan).toFloat().coerceIn(0f, 1f)
            val v = ((mercTop - latToMercY(pt.latitude)) / mercSpan).toFloat().coerceIn(0f, 1f)
            u to v
        }
    }

    val normPts = remember(route) {
        val midLat = (route.minLat + route.maxLat) / 2.0
        val midLon = (route.minLon + route.maxLon) / 2.0
        val cosLat = cos(Math.toRadians(midLat)).coerceAtLeast(0.2)
        val rawX = route.mapPoints.map { (it.longitude - midLon) * cosLat }
        val rawY = route.mapPoints.map { -(it.latitude - midLat) }
        val minX = rawX.minOrNull() ?: 0.0; val maxX = rawX.maxOrNull() ?: 1.0
        val minY = rawY.minOrNull() ?: 0.0; val maxY = rawY.maxOrNull() ?: 1.0
        val cx = (minX + maxX) / 2.0; val cy = (minY + maxY) / 2.0
        val span = max(maxX - minX, maxY - minY).coerceAtLeast(1e-6)
        route.mapPoints.indices.map { i ->
            ((rawX[i] - cx) / span).toFloat() to ((rawY[i] - cy) / span).toFloat()
        }
    }

    val useGeoMap = mapImageBitmap != null && puigCoords.size >= 2

    fun projectPoint(idx: Int, width: Float, height: Float): Offset {
        if (useGeoMap) {
            val (u, v) = puigCoords[idx]
            return Offset(u * width, v * height)
        }
        val scale = minOf(width, height) * 0.78f
        val (nx, ny) = normPts[idx]
        return Offset(width * 0.5f + nx * scale, height * 0.5f + ny * scale)
    }

    fun snapOffsetToProgress(offset: Offset, width: Float, height: Float): Float {
        val count = if (useGeoMap) puigCoords.size else normPts.size
        var bestIdx = 0; var bestDistSq = Float.MAX_VALUE
        for (idx in 0 until count) {
            val p = projectPoint(idx, width, height)
            val dx = offset.x - p.x
            val dy = offset.y - p.y
            val d2 = dx * dx + dy * dy
            if (d2 < bestDistSq) { bestDistSq = d2; bestIdx = idx }
        }
        val maxIdx = (timeline.cumulativeDistancesMeters.size - 1).coerceAtLeast(0)
        val safeIdx = bestIdx.coerceIn(0, maxIdx)
        val total = timeline.totalDistanceMeters.coerceAtLeast(1e-6)
        return (timeline.cumulativeDistancesMeters[safeIdx] / total).toFloat().coerceIn(0f, 1f)
    }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(190.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(DeepNavy)
            .testTag("manual_pin_drag_canvas")
            .pointerInput(normPts, useGeoMap) {
                detectTapGestures { offset ->
                    onPinProgressChanged(snapOffsetToProgress(offset, size.width.toFloat(), size.height.toFloat()))
                }
            }
            .pointerInput(normPts, useGeoMap) {
                detectDragGestures { change, _ ->
                    change.consume()
                    onPinProgressChanged(snapOffsetToProgress(change.position, size.width.toFloat(), size.height.toFloat()))
                }
            },
    ) {
        val w = size.width
        val h = size.height
        val count = if (useGeoMap) puigCoords.size else normPts.size
        if (count < 2) return@Canvas

        if (useGeoMap && mapImageBitmap != null) {
            drawImage(
                image = mapImageBitmap,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(mapImageBitmap.width, mapImageBitmap.height),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1)),
            )
            drawRect(Color.Black.copy(alpha = 0.16f))
        }

        val path = Path()
        for (idx in 0 until count) {
            val p = projectPoint(idx, w, h)
            if (idx == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        drawPath(path, color = Color.Black.copy(alpha = 0.45f), style = Stroke(9f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(path, color = IceWhite.copy(alpha = 0.65f), style = Stroke(5.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))

        val curIdx = timeline.sampleAt(pinProgress).pointIndex.coerceIn(0, count - 1)
        val donePath = Path()
        for (i in 0..curIdx) {
            val p = projectPoint(i, w, h)
            if (i == 0) donePath.moveTo(p.x, p.y) else donePath.lineTo(p.x, p.y)
        }
        drawPath(donePath, color = CyanAccent, style = Stroke(6.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))

        val pinPos = projectPoint(curIdx, w, h)
        drawCircle(CyanAccent.copy(alpha = 0.35f), radius = 26f, center = pinPos)
        drawCircle(IceWhite, radius = 12f, center = pinPos)
        drawCircle(SolarOrange, radius = 7f, center = pinPos)
    }
}
