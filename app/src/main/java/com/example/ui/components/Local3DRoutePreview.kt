package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import com.example.data.FlyoverSample
import com.example.data.FlyoverTimeline
import com.example.data.ImportedRoute
import com.example.data.MapStylePreset
import com.example.data.QualityPreset
import com.example.data.RouteColorTheme
import com.example.data.RoutePhoto
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.IceWhite
import com.example.ui.theme.NavySurface
import com.example.ui.theme.SlateMuted
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Vista previa interactiva 3D local con soporte completo:
 * colores de ruta, estilos visuales, pines de fotos, marcador animado y órbita suave.
 */
@Composable
fun Local3DRoutePreview(
    route: ImportedRoute,
    timeline: FlyoverTimeline,
    photos: List<RoutePhoto>,
    qualityPreset: QualityPreset,
    mapStyle: MapStylePreset,
    routeColorTheme: RouteColorTheme,
    flyoverSample: FlyoverSample?,
    followCamera: Boolean,
    focusCameraOnPhotos: Boolean = true,
    activePhotoCards: List<RoutePhoto> = emptyList(),
    recenterNonce: Int,
    onUserMovedCamera: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var yaw by remember { mutableFloatStateOf(-0.42f) }
    var pitch by remember { mutableFloatStateOf(0.86f) }
    var zoom by remember { mutableFloatStateOf(1.0f) }

    var camFocusX by remember { mutableFloatStateOf(0f) }
    var camFocusY by remember { mutableFloatStateOf(0f) }
    var camFocusZ by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(recenterNonce, route) {
        yaw = -0.42f
        pitch = 0.86f
        zoom = 1.0f
        camFocusX = 0f
        camFocusY = 0f
        camFocusZ = 0f
    }

    val startColor = Color(routeColorTheme.startColorArgb)
    val midColor = Color(routeColorTheme.midColorArgb)
    val endColor = Color(routeColorTheme.endColorArgb)

    val bgBrush = remember(mapStyle) {
        when (mapStyle) {
            MapStylePreset.SATELLITE -> Brush.verticalGradient(listOf(Color(0xFF06101F), DeepNavy, NavySurface))
            MapStylePreset.OUTDOORS -> Brush.verticalGradient(listOf(Color(0xFF0B1C22), Color(0xFF0F2A2E), Color(0xFF173A3C)))
            MapStylePreset.DARK -> Brush.verticalGradient(listOf(Color(0xFF05070B), Color(0xFF0A0F1A), Color(0xFF111827)))
        }
    }

    val geoSpace = remember(route) {
        val midLat = (route.minLat + route.maxLat) / 2.0
        val midLon = (route.minLon + route.maxLon) / 2.0
        val cosLat = cos(Math.toRadians(midLat)).coerceAtLeast(0.2)

        val rawX = route.mapPoints.map { (it.longitude - midLon) * cosLat }
        val rawY = route.mapPoints.map { -(it.latitude - midLat) }

        val minX = rawX.minOrNull() ?: 0.0
        val maxX = rawX.maxOrNull() ?: 1.0
        val minY = rawY.minOrNull() ?: 0.0
        val maxY = rawY.maxOrNull() ?: 1.0
        val centerX = (minX + maxX) / 2.0
        val centerY = (minY + maxY) / 2.0
        val span = max(maxX - minX, maxY - minY).coerceAtLeast(1e-6)

        val minEle = route.stats.minElevationMeters ?: 0.0
        val maxEle = route.stats.maxElevationMeters ?: minEle
        val eleSpan = (maxEle - minEle).coerceAtLeast(1.0)
        val hasEle = route.stats.hasElevationData

        val points = route.mapPoints.mapIndexed { idx, pt ->
            val nx = ((rawX[idx] - centerX) / span).toFloat()
            val ny = ((rawY[idx] - centerY) / span).toFloat()
            val nz = if (hasEle && pt.elevationMeters != null) {
                (((pt.elevationMeters - minEle) / eleSpan) * 0.34).toFloat()
            } else 0f
            Triple(nx, ny, nz)
        }

        object {
            val pts = points
            val midLatVal = midLat
            val midLonVal = midLon
            val cosLatVal = cosLat
            val cx = centerX
            val cy = centerY
            val spanVal = span
            val minEleVal = minEle
            val eleSpanVal = eleSpan
            val hasEleVal = hasEle
        }
    }

    fun toNorm(lat: Double, lon: Double, ele: Double?): Triple<Float, Float, Float> {
        val rx = (lon - geoSpace.midLonVal) * geoSpace.cosLatVal
        val ry = -(lat - geoSpace.midLatVal)
        val nx = ((rx - geoSpace.cx) / geoSpace.spanVal).toFloat()
        val ny = ((ry - geoSpace.cy) / geoSpace.spanVal).toFloat()
        val nz = if (geoSpace.hasEleVal && ele != null) {
            (((ele - geoSpace.minEleVal) / geoSpace.eleSpanVal) * 0.34).toFloat()
        } else 0f
        return Triple(nx, ny, nz)
    }

    val markerNormalized = remember(flyoverSample, geoSpace) {
        flyoverSample?.let { toNorm(it.latitude, it.longitude, it.elevationMeters) }
    }

    LaunchedEffect(markerNormalized, followCamera, flyoverSample?.progress, focusCameraOnPhotos, activePhotoCards.size) {
        if (followCamera && markerNormalized != null && flyoverSample != null) {
            val focusActive = focusCameraOnPhotos && activePhotoCards.isNotEmpty()
            val alpha = 0.16f
            camFocusX += (markerNormalized.first * 0.55f - camFocusX) * alpha
            camFocusY += (markerNormalized.second * 0.55f - camFocusY) * alpha
            camFocusZ += (markerNormalized.third * 0.45f - camFocusZ) * alpha
            val targetYaw = -0.42f + sin(flyoverSample.progress * Math.PI * 2.5).toFloat() * 0.48f
            val targetPitch = (if (focusActive) 0.78f else 0.72f) + cos(flyoverSample.progress * Math.PI * 2.0).toFloat() * 0.10f
            val targetZoom = if (focusActive) 1.48f else 1.24f
            yaw += (targetYaw - yaw) * 0.08f
            pitch += (targetPitch - pitch) * 0.08f
            zoom += (targetZoom - zoom) * 0.08f
        } else if (followCamera) {
            camFocusX += (0f - camFocusX) * 0.08f
            camFocusY += (0f - camFocusY) * 0.08f
            camFocusZ += (0f - camFocusZ) * 0.08f
        }
    }

    val zExaggeration = qualityPreset.terrainExaggeration.toFloat()

    Canvas(
        modifier = modifier
            .background(bgBrush)
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    onUserMovedCamera()
                    yaw += pan.x * 0.006f
                    pitch = (pitch - pan.y * 0.005f).coerceIn(0.28f, 1.38f)
                    zoom = (zoom * gestureZoom).coerceIn(0.6f, 3.4f)
                }
            },
    ) {
        val w = size.width
        val h = size.height
        val center = Offset(w * 0.5f, h * 0.37f)
        val baseScale = minOf(w, h) * 0.72f * zoom

        val cosYaw = cos(yaw); val sinYaw = sin(yaw)
        val sinPitch = sin(pitch); val cosPitch = cos(pitch)

        fun project(x: Float, y: Float, z: Float): Offset {
            val sx = x - camFocusX; val sy = y - camFocusY; val sz = z - camFocusZ
            val rx = sx * cosYaw - sy * sinYaw
            val ry = sx * sinYaw + sy * cosYaw
            val depth = 2.4f + ry * cosPitch
            val perspective = 2.15f / depth.coerceAtLeast(0.8f)
            return Offset(
                center.x + rx * baseScale * perspective,
                center.y + (ry * sinPitch - sz * zExaggeration * cosPitch) * baseScale * perspective,
            )
        }

        val gridColor = when (mapStyle) {
            MapStylePreset.OUTDOORS -> Color(0xFF2D6A6B).copy(alpha = 0.42f)
            MapStylePreset.DARK -> Color(0xFF334155).copy(alpha = 0.35f)
            MapStylePreset.SATELLITE -> Color(0xFF1E3A5F).copy(alpha = 0.42f)
        }
        for (i in 0..8) {
            val t = -0.68f + (1.36f * i / 8)
            drawLine(gridColor, project(t, -0.68f, 0f), project(t, 0.68f, 0f), if (i == 4) 1.6f else 1.0f)
            drawLine(gridColor, project(-0.68f, t, 0f), project(0.68f, t, 0f), if (i == 4) 1.6f else 1.0f)
        }

        val normalized = geoSpace.pts
        if (normalized.size < 2) return@Canvas

        val shadowPath = Path()
        val remainingPath = Path()
        val donePath = Path()
        val splitIndex = (flyoverSample?.pointIndex ?: 0).coerceIn(0, normalized.lastIndex)
        val curtainStep = max(1, normalized.size / 85)

        normalized.forEachIndexed { idx, (x, y, z) ->
            val pGround = project(x, y, 0f)
            val pElev = project(x, y, z)
            if (idx == 0) {
                shadowPath.moveTo(pGround.x, pGround.y)
                remainingPath.moveTo(pElev.x, pElev.y)
                donePath.moveTo(pElev.x, pElev.y)
            } else {
                shadowPath.lineTo(pGround.x, pGround.y)
                remainingPath.lineTo(pElev.x, pElev.y)
                if (idx <= splitIndex) donePath.lineTo(pElev.x, pElev.y)
            }
            if (z > 0.01f && idx % curtainStep == 0) {
                drawLine((if (idx <= splitIndex) startColor else SlateMuted).copy(alpha = 0.22f), pGround, pElev, 1.4f)
            }
        }

        markerNormalized?.let {
            val mp = project(it.first, it.second, it.third)
            donePath.lineTo(mp.x, mp.y)
        }

        drawPath(shadowPath, Color.Black.copy(alpha = 0.44f), style = Stroke(5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(remainingPath, SlateMuted.copy(alpha = 0.45f), style = Stroke(4.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(
            donePath,
            Brush.linearGradient(listOf(startColor.copy(alpha = 0.30f), midColor.copy(alpha = 0.28f), endColor.copy(alpha = 0.30f))),
            style = Stroke(16f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(
            donePath,
            Brush.linearGradient(listOf(startColor, midColor, endColor)),
            style = Stroke(6.2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Pines con línea visual (tether) para cada foto ubicada en el recorrido
        val activeIds = activePhotoCards.map { it.id }.toSet()
        photos.filter { it.isPlaced }.forEachIndexed { idx, p ->
            val rp = p.routeProgress ?: return@forEachIndexed
            val sample = timeline.sampleAt(rp)
            val norm = toNorm(sample.latitude, sample.longitude, sample.elevationMeters)
            val anchor = project(norm.first, norm.second, norm.third)
            // Separación ligera para evitar solapamiento visual de pines cercanos
            val lift = if (p.id in activeIds) 58f else 34f + (idx % 2) * 14f
            val cap = Offset(anchor.x + ((idx % 3) - 1) * 8f, anchor.y - lift)
            val isActive = p.id in activeIds
            drawLine(
                color = if (isActive) IceWhite else midColor.copy(alpha = 0.85f),
                start = anchor,
                end = cap,
                strokeWidth = if (isActive) 2.6f else 1.8f,
            )
            drawCircle(IceWhite, radius = if (isActive) 5.5f else 4f, center = anchor)
            drawCircle(if (isActive) startColor else midColor, radius = if (isActive) 11f else 7.5f, center = cap)
            drawCircle(IceWhite, radius = if (isActive) 6.2f else 4f, center = cap)
        }

        val first = normalized.first()
        val last = normalized.last()
        val startPos = project(first.first, first.second, first.third)
        val endPos = project(last.first, last.second, last.third)
        drawCircle(DeepNavy, 9f, startPos); drawCircle(startColor, 6f, startPos)
        drawCircle(DeepNavy, 9f, endPos); drawCircle(endColor, 6f, endPos)

        markerNormalized?.let {
            val mGround = project(it.first, it.second, 0f)
            val mPos = project(it.first, it.second, it.third)
            drawLine(startColor.copy(alpha = 0.6f), mGround, mPos, 2.4f)
            drawCircle(
                Brush.radialGradient(listOf(startColor.copy(alpha = 0.55f), midColor.copy(alpha = 0.18f), Color.Transparent), mPos, 34f),
                radius = 34f, center = mPos,
            )
            drawCircle(IceWhite, 11.5f, mPos)
            drawCircle(Brush.linearGradient(listOf(startColor, midColor, endColor)), 8.2f, mPos)
        }
    }
}
