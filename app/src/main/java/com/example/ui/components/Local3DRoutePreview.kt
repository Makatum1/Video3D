package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Paint as AndroidPaint
import android.graphics.RectF
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.data.FlyoverSample
import com.example.data.FlyoverTimeline
import com.example.data.ImportedRoute
import com.example.data.MapStylePreset
import com.example.data.PuigDemGrid
import com.example.data.QualityPreset
import com.example.data.RouteColorTheme
import com.example.data.RoutePhoto
import com.example.data.SamplePuigCampana
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.IceWhite
import com.example.ui.theme.NavyBorder
import com.example.ui.theme.NavyGlass
import com.example.ui.theme.NavySurface
import com.example.ui.theme.SlateMuted
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

private fun lerpAngle(current: Float, target: Float, alpha: Float): Float {
    var diff = target - current
    while (diff > Math.PI) diff -= (2.0 * Math.PI).toFloat()
    while (diff < -Math.PI) diff += (2.0 * Math.PI).toFloat()
    return current + diff * alpha
}

/**
 * Vista previa interactiva 3D local:
 * - Si la ruta está dentro del mapa offline de Puig Campana, usa [PuigCampanaMapAssets]
 *   (raymarching 3D real en Satélite 3D/Topo/Nocturno y transformación Matrix en Normal 2D).
 * - Para cualquier otro GPX sin token de Mapbox, muestra el trazado 3D interactivo.
 * En modo seguimiento, gira y desplaza el mapa para que el avance apunte siempre arriba.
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
    val context = LocalContext.current
    val hasBundledMap = remember(route.minLat, route.maxLat, route.minLon, route.maxLon) {
        SamplePuigCampana.containsRoute(route)
    }

    if (hasBundledMap) {
        val demGrid by produceState<PuigDemGrid?>(initialValue = null, key1 = hasBundledMap) {
            value = withContext(Dispatchers.IO) { SamplePuigCampana.loadDemGrid(context) }
        }
        val assets by produceState<PuigCampanaMapAssets?>(initialValue = null, key1 = mapStyle, key2 = demGrid) {
            val grid = demGrid ?: return@produceState
            value = withContext(Dispatchers.IO) { PuigCampanaMapAssets.load(context, mapStyle, grid) }
        }
        DisposableEffect(assets) {
            val current = assets
            onDispose {
                runCatching { current?.bitmap?.recycle() }
            }
        }
        val loadedAssets = assets
        if (loadedAssets != null) {
            PuigCampanaOfflineMapView(
                assets = loadedAssets,
                route = route,
                timeline = timeline,
                photos = photos,
                qualityPreset = qualityPreset,
                mapStyle = mapStyle,
                routeColorTheme = routeColorTheme,
                flyoverSample = flyoverSample,
                followCamera = followCamera,
                focusCameraOnPhotos = focusCameraOnPhotos,
                activePhotoCards = activePhotoCards,
                recenterNonce = recenterNonce,
                onUserMovedCamera = onUserMovedCamera,
                modifier = modifier,
            )
            return
        }
    }

    Wireframe3DPreview(
        route = route,
        timeline = timeline,
        photos = photos,
        qualityPreset = qualityPreset,
        mapStyle = mapStyle,
        routeColorTheme = routeColorTheme,
        flyoverSample = flyoverSample,
        followCamera = followCamera,
        focusCameraOnPhotos = focusCameraOnPhotos,
        activePhotoCards = activePhotoCards,
        recenterNonce = recenterNonce,
        onUserMovedCamera = onUserMovedCamera,
        modifier = modifier,
    )
}

@Composable
private fun PuigCampanaOfflineMapView(
    assets: PuigCampanaMapAssets,
    route: ImportedRoute,
    timeline: FlyoverTimeline,
    photos: List<RoutePhoto>,
    qualityPreset: QualityPreset,
    mapStyle: MapStylePreset,
    routeColorTheme: RouteColorTheme,
    flyoverSample: FlyoverSample?,
    followCamera: Boolean,
    focusCameraOnPhotos: Boolean,
    activePhotoCards: List<RoutePhoto>,
    recenterNonce: Int,
    onUserMovedCamera: () -> Unit,
    modifier: Modifier,
) {
    val isNormalMode = mapStyle == MapStylePreset.NORMAL
    val startColor = Color(routeColorTheme.startColorArgb)
    val midColor = Color(routeColorTheme.midColorArgb)
    val endColor = Color(routeColorTheme.endColorArgb)

    val routeMapPts = remember(route, assets) {
        route.mapPoints.map { pt ->
            val mx = assets.toMapX(pt.longitude)
            val my = assets.toMapY(pt.latitude)
            val ele = assets.sampleElevationMeters(pt.latitude, pt.longitude)
            Triple(mx, my, ele)
        }
    }

    val smoothHeadings = remember(routeMapPts) {
        if (routeMapPts.size < 2) FloatArray(routeMapPts.size)
        else {
            val raw = FloatArray(routeMapPts.size) { i ->
                val i0 = (i - 3).coerceAtLeast(0)
                val i1 = (i + 7).coerceAtMost(routeMapPts.lastIndex)
                val dx = routeMapPts[i1].first - routeMapPts[i0].first
                val dy = routeMapPts[i1].second - routeMapPts[i0].second
                if (hypot(dx, dy) < 1e-3f) 0f else atan2(dy, dx)
            }
            val win = max(4, routeMapPts.size / 22)
            var lastValidHeading = (-Math.PI / 2.0).toFloat()
            FloatArray(routeMapPts.size) { i ->
                var sx = 0f
                var sy = 0f
                val a = (i - win).coerceAtLeast(0)
                val b = (i + win).coerceAtMost(routeMapPts.lastIndex)
                for (j in a..b) {
                    sx += cos(raw[j])
                    sy += sin(raw[j])
                }
                if (hypot(sx, sy) > 0.35f) {
                    lastValidHeading = atan2(sy, sx)
                }
                lastValidHeading
            }
        }
    }

    val initialIdx = (flyoverSample?.pointIndex ?: 0).coerceIn(0, routeMapPts.lastIndex.coerceAtLeast(0))
    val initialPt = routeMapPts.getOrElse(initialIdx) { Triple(assets.worldW * 0.5f, assets.worldH * 0.5f, 600f) }
    val initialHeading = smoothHeadings.getOrElse(initialIdx) { (-Math.PI / 2.0).toFloat() }

    var focusX by remember { mutableFloatStateOf(initialPt.first) }
    var focusY by remember { mutableFloatStateOf(initialPt.second) }
    var focusEle by remember { mutableFloatStateOf(initialPt.third) }
    var headingRad by remember { mutableFloatStateOf(initialHeading) }
    var followDist by remember { mutableFloatStateOf(350f) }
    var horizonRatio by remember { mutableFloatStateOf(0.08f) }
    var normalZoom by remember { mutableFloatStateOf(1.65f) }

    LaunchedEffect(recenterNonce, route, isNormalMode) {
        val idx = (flyoverSample?.pointIndex ?: 0).coerceIn(0, routeMapPts.lastIndex.coerceAtLeast(0))
        val pt = routeMapPts.getOrElse(idx) { Triple(assets.worldW * 0.5f, assets.worldH * 0.5f, 600f) }
        focusX = pt.first
        focusY = pt.second
        focusEle = pt.third
        headingRad = if (isNormalMode) (-Math.PI / 2.0).toFloat() else smoothHeadings.getOrElse(idx) { (-Math.PI / 2.0).toFloat() }
        followDist = 350f
        horizonRatio = 0.08f
        normalZoom = 1.65f
    }

    LaunchedEffect(flyoverSample?.pointIndex, flyoverSample?.latitude, flyoverSample?.longitude, followCamera, isNormalMode, activePhotoCards.size, focusCameraOnPhotos) {
        if (followCamera && flyoverSample != null && routeMapPts.isNotEmpty()) {
            val targetX = assets.toMapX(flyoverSample.longitude)
            val targetY = assets.toMapY(flyoverSample.latitude)
            val targetEle = assets.sampleElevationMeters(flyoverSample.latitude, flyoverSample.longitude)
            val idx = flyoverSample.pointIndex.coerceIn(0, smoothHeadings.lastIndex.coerceAtLeast(0))
            val targetHeading = smoothHeadings.getOrElse(idx) { headingRad }
            val focusActive = focusCameraOnPhotos && activePhotoCards.isNotEmpty()
            val targetDist = if (focusActive) 265f else 350f
            val targetNormalZoom = if (focusActive) 2.25f else 1.78f
            focusX = targetX
            focusY = targetY
            for (step in 0 until 24) {
                focusEle += (targetEle - focusEle) * 0.45f
                val nextHeading = lerpAngle(headingRad, targetHeading, 0.18f)
                var turnDelta = nextHeading - headingRad
                while (turnDelta > Math.PI) turnDelta -= (2.0 * Math.PI).toFloat()
                while (turnDelta < -Math.PI) turnDelta += (2.0 * Math.PI).toFloat()
                headingRad += turnDelta.coerceIn(-0.14f, 0.14f)
                followDist += (targetDist - followDist) * 0.18f
                normalZoom += (targetNormalZoom - normalZoom) * 0.18f
                if (abs(targetEle - focusEle) < 0.5f && abs(turnDelta) < 0.005f && abs(targetDist - followDist) < 0.5f && abs(targetNormalZoom - normalZoom) < 0.005f) {
                    break
                }
                delay(16L)
            }
        }
    }

    // Buffer equilibrado HD para el render 3D offline (300x533: nítido con z=15 y muy fluido)
    val rw = 300
    val rh = 533
    val renderBitmap = remember { Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888) }
    DisposableEffect(Unit) {
        onDispose { runCatching { renderBitmap.recycle() } }
    }
    val frameBuf = remember { IntArray(rw * rh) }
    val yBuffer = remember { IntArray(rw) }
    val blitPaint = remember { AndroidPaint(AndroidPaint.FILTER_BITMAP_FLAG) }
    val matrix = remember { Matrix() }
    val dstRect = remember { RectF() }
    val shadowPath = remember { Path() }
    val remPath = remember { Path() }
    val donePath = remember { Path() }

    val zScale = 0.14f * (qualityPreset.terrainExaggeration.toFloat() / 1.35f).coerceIn(0.85f, 1.25f)
    val fovScaleRatio = 1.04f // Mantiene el punto siempre centrado en ~42% de la altura (sobre el panel inferior)

    Box(modifier = modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .background(if (isNormalMode) Color(0xFFE5ECF2) else DeepNavy)
                .pointerInput(isNormalMode) {
                    detectTransformGestures { _, pan, gestureZoom, _ ->
                        onUserMovedCamera()
                        if (isNormalMode) {
                            val rot = (headingRad + Math.PI / 2.0).toFloat()
                            val cosR = cos(rot)
                            val sinR = sin(rot)
                            val invZ = 1f / normalZoom.coerceAtLeast(0.6f)
                            focusX -= (pan.x * cosR + pan.y * sinR) * invZ * 0.7f
                            focusY -= (-pan.x * sinR + pan.y * cosR) * invZ * 0.7f
                            normalZoom = (normalZoom * gestureZoom).coerceIn(0.75f, 4.5f)
                        } else {
                            headingRad += pan.x * 0.006f
                            horizonRatio = (horizonRatio + pan.y * 0.0005f).coerceIn(0.02f, 0.28f)
                            followDist = (followDist / gestureZoom).coerceIn(180f, 580f)
                        }
                    }
                },
        ) {
            val w = size.width
            val h = size.height
            val nativeCanvas = drawContext.canvas.nativeCanvas
            val splitIndex = (flyoverSample?.pointIndex ?: 0).coerceIn(0, routeMapPts.lastIndex.coerceAtLeast(0))

            if (isNormalMode) {
                val rotDeg = -Math.toDegrees(headingRad + Math.PI / 2.0).toFloat()
                val scale = (minOf(w, h) / 620f) * normalZoom
                val cx = w * 0.5f
                val cy = h * 0.43f
                val tsX = assets.worldToTexScaleX()
                val tsY = assets.worldToTexScaleY()
                matrix.reset()
                matrix.postTranslate(-focusX * tsX, -focusY * tsY)
                matrix.postRotate(rotDeg)
                matrix.postScale(scale / tsX, scale / tsY)
                matrix.postTranslate(cx, cy)
                nativeCanvas.drawBitmap(assets.bitmap, matrix, blitPaint)

                val cosR = cos(Math.toRadians(rotDeg.toDouble())).toFloat()
                val sinR = sin(Math.toRadians(rotDeg.toDouble())).toFloat()
                fun mapPt(mx: Float, my: Float): Offset {
                    val dx = mx - focusX
                    val dy = my - focusY
                    return Offset(
                        cx + (dx * cosR - dy * sinR) * scale,
                        cy + (dx * sinR + dy * cosR) * scale,
                    )
                }

                if (routeMapPts.size >= 2) {
                    shadowPath.rewind()
                    remPath.rewind()
                    donePath.rewind()
                    routeMapPts.forEachIndexed { idx, (mx, my, _) ->
                        val p = mapPt(mx, my)
                        if (idx == 0) {
                            shadowPath.moveTo(p.x, p.y)
                            remPath.moveTo(p.x, p.y)
                            donePath.moveTo(p.x, p.y)
                        } else {
                            shadowPath.lineTo(p.x, p.y)
                            remPath.lineTo(p.x, p.y)
                            if (idx <= splitIndex) donePath.lineTo(p.x, p.y)
                        }
                    }
                    flyoverSample?.let { s ->
                        val mp = mapPt(assets.toMapX(s.longitude), assets.toMapY(s.latitude))
                        donePath.lineTo(mp.x, mp.y)
                    }
                    drawPath(shadowPath, Color.Black.copy(alpha = 0.28f), style = Stroke(9f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    drawPath(remPath, Color(0xFF0F172A).copy(alpha = 0.55f), style = Stroke(5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    drawPath(donePath, Brush.linearGradient(listOf(startColor.copy(alpha = 0.35f), endColor.copy(alpha = 0.35f))), style = Stroke(15f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    drawPath(donePath, Brush.linearGradient(listOf(startColor, midColor, endColor)), style = Stroke(6.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))

                    // Pines de fotos
                    val activeIds = activePhotoCards.map { it.id }.toSet()
                    photos.filter { it.isPlaced }.forEach { p ->
                        val rp = p.routeProgress ?: return@forEach
                        val ps = timeline.sampleAt(rp)
                        val pt = mapPt(assets.toMapX(ps.longitude), assets.toMapY(ps.latitude))
                        val isActive = p.id in activeIds
                        drawCircle(if (isActive) startColor else midColor, if (isActive) 10f else 7.5f, pt)
                        drawCircle(IceWhite, if (isActive) 5.5f else 3.8f, pt)
                    }

                    flyoverSample?.let { s ->
                        val mp = mapPt(assets.toMapX(s.longitude), assets.toMapY(s.latitude))
                        drawCircle(startColor.copy(alpha = 0.38f), 28f, mp)
                        drawCircle(IceWhite, 11.5f, mp)
                        drawCircle(Brush.linearGradient(listOf(startColor, endColor)), 8f, mp)
                    }
                }
            } else {
                val activeSampleX = if (followCamera && flyoverSample != null) assets.toMapX(flyoverSample.longitude) else focusX
                val activeSampleY = if (followCamera && flyoverSample != null) assets.toMapY(flyoverSample.latitude) else focusY
                val activeSampleEle = if (followCamera && flyoverSample != null) assets.sampleElevationMeters(flyoverSample.latitude, flyoverSample.longitude) else focusEle
                val camX = activeSampleX - cos(headingRad) * followDist
                val camY = activeSampleY - sin(headingRad) * followDist
                val camGroundEle = assets.sampleElevationAtMapXY(camX, camY)
                val camHeightAboveFocus = followDist * 0.585f
                val camZ = max(activeSampleEle * zScale + camHeightAboveFocus, camGroundEle * zScale + 65f)
                assets.renderTerrainFrame(
                    outBitmap = renderBitmap,
                    frameBuf = frameBuf,
                    yBuffer = yBuffer,
                    camX = camX,
                    camY = camY,
                    camZ = camZ,
                    headingRad = headingRad,
                    horizonRatio = horizonRatio,
                    fovScale = rw * fovScaleRatio,
                    zScale = zScale,
                )
                dstRect.set(0f, 0f, w, h)
                nativeCanvas.drawBitmap(renderBitmap, null, dstRect, blitPaint)

                fun proj(mx: Float, my: Float, ele: Float): Offset? {
                    val p = assets.projectToScreen(
                        mx = mx,
                        my = my,
                        eleM = ele + 2f,
                        camX = camX,
                        camY = camY,
                        camZ = camZ,
                        headingRad = headingRad,
                        horizonRatio = horizonRatio,
                        fovScaleRatio = fovScaleRatio,
                        zScale = zScale,
                        bufW = rw,
                        bufH = rh,
                        screenW = w,
                        screenH = h,
                    ) ?: return null
                    return Offset(p.first, p.second)
                }

                if (routeMapPts.size >= 2) {
                    shadowPath.rewind()
                    remPath.rewind()
                    donePath.rewind()
                    var startedAll = false
                    var startedDone = false
                    routeMapPts.forEachIndexed { idx, (mx, my, ele) ->
                        val p = proj(mx, my, ele)
                        if (p == null) {
                            startedAll = false
                            startedDone = false
                        } else {
                            if (!startedAll) {
                                shadowPath.moveTo(p.x, p.y)
                                remPath.moveTo(p.x, p.y)
                                startedAll = true
                            } else {
                                shadowPath.lineTo(p.x, p.y)
                                remPath.lineTo(p.x, p.y)
                            }
                            if (idx <= splitIndex) {
                                if (!startedDone) {
                                    donePath.moveTo(p.x, p.y)
                                    startedDone = true
                                } else {
                                    donePath.lineTo(p.x, p.y)
                                }
                            }
                        }
                    }
                    flyoverSample?.let { s ->
                        val mp = proj(
                            assets.toMapX(s.longitude),
                            assets.toMapY(s.latitude),
                            assets.sampleElevationMeters(s.latitude, s.longitude),
                        )
                        if (mp != null && startedDone) donePath.lineTo(mp.x, mp.y)
                    }

                    drawPath(shadowPath, Color.Black.copy(alpha = 0.45f), style = Stroke(10f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    drawPath(remPath, Color(0xFFE2E8F0).copy(alpha = 0.70f), style = Stroke(4.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    drawPath(donePath, Brush.linearGradient(listOf(startColor.copy(alpha = 0.36f), midColor.copy(alpha = 0.32f), endColor.copy(alpha = 0.36f))), style = Stroke(17f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    drawPath(donePath, Brush.linearGradient(listOf(startColor, midColor, endColor)), style = Stroke(6.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))

                    // Pines de fotos
                    val activeIds = activePhotoCards.map { it.id }.toSet()
                    photos.filter { it.isPlaced }.forEachIndexed { idx, p ->
                        val rp = p.routeProgress ?: return@forEachIndexed
                        val ps = timeline.sampleAt(rp)
                        val anchor = proj(
                            assets.toMapX(ps.longitude),
                            assets.toMapY(ps.latitude),
                            assets.sampleElevationMeters(ps.latitude, ps.longitude),
                        ) ?: return@forEachIndexed
                        val isActive = p.id in activeIds
                        val lift = if (isActive) 56f else 32f + (idx % 2) * 12f
                        val cap = Offset(anchor.x, anchor.y - lift)
                        drawLine(if (isActive) IceWhite else midColor.copy(alpha = 0.85f), anchor, cap, if (isActive) 2.5f else 1.8f)
                        drawCircle(IceWhite, if (isActive) 5.5f else 4f, anchor)
                        drawCircle(if (isActive) startColor else midColor, if (isActive) 11f else 7.5f, cap)
                        drawCircle(IceWhite, if (isActive) 6f else 4f, cap)
                    }

                    flyoverSample?.let { s ->
                        val mp = proj(
                            assets.toMapX(s.longitude),
                            assets.toMapY(s.latitude),
                            assets.sampleElevationMeters(s.latitude, s.longitude),
                        ) ?: return@let
                        drawCircle(
                            Brush.radialGradient(listOf(startColor.copy(alpha = 0.58f), midColor.copy(alpha = 0.20f), Color.Transparent), mp, 36f),
                            radius = 36f, center = mp,
                        )
                        drawCircle(IceWhite, 12f, mp)
                        drawCircle(Brush.linearGradient(listOf(startColor, midColor, endColor)), 8.2f, mp)
                    }
                }
            }
        }

        Surface(
            color = NavyGlass.copy(alpha = 0.82f),
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(0.5.dp, NavyBorder),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .padding(bottom = 206.dp, start = 12.dp),
        ) {
            Text(
                text = when (mapStyle) {
                    MapStylePreset.NORMAL -> "© OpenStreetMap"
                    MapStylePreset.SATELLITE, MapStylePreset.PNOA_FLYOVER -> "© Esri World Imagery · Terrarium DEM"
                    MapStylePreset.OUTDOORS, MapStylePreset.DARK -> "© OpenStreetMap · OpenTopoMap · DEM"
                },
                style = MaterialTheme.typography.labelSmall,
                color = SlateMuted,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun Wireframe3DPreview(
    route: ImportedRoute,
    timeline: FlyoverTimeline,
    photos: List<RoutePhoto>,
    qualityPreset: QualityPreset,
    mapStyle: MapStylePreset,
    routeColorTheme: RouteColorTheme,
    flyoverSample: FlyoverSample?,
    followCamera: Boolean,
    focusCameraOnPhotos: Boolean,
    activePhotoCards: List<RoutePhoto>,
    recenterNonce: Int,
    onUserMovedCamera: () -> Unit,
    modifier: Modifier,
) {
    val isNormalMode = mapStyle == MapStylePreset.NORMAL
    val defaultYaw = if (isNormalMode) 0f else -0.42f
    val defaultPitch = if (isNormalMode) 1.50f else 0.78f

    var yaw by remember { mutableFloatStateOf(defaultYaw) }
    var pitch by remember { mutableFloatStateOf(defaultPitch) }
    var zoom by remember { mutableFloatStateOf(1.0f) }

    var camFocusX by remember { mutableFloatStateOf(0f) }
    var camFocusY by remember { mutableFloatStateOf(0f) }
    var camFocusZ by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(recenterNonce, route, isNormalMode) {
        yaw = defaultYaw
        pitch = defaultPitch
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
            MapStylePreset.NORMAL -> Brush.verticalGradient(listOf(Color(0xFFE5ECF2), Color(0xFFDCE6EE), Color(0xFFD2DFE9)))
            MapStylePreset.SATELLITE, MapStylePreset.PNOA_FLYOVER -> Brush.verticalGradient(listOf(Color(0xFF06101F), DeepNavy, NavySurface))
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
        val cx = (minX + maxX) / 2.0
        val cy = (minY + maxY) / 2.0
        val span = max(maxX - minX, maxY - minY).coerceAtLeast(1e-6)
        val minEle = route.stats.minElevationMeters ?: 0.0
        val maxEle = route.stats.maxElevationMeters ?: minEle
        val eleSpan = (maxEle - minEle).coerceAtLeast(1.0)
        val hasEle = route.stats.hasElevationData
        val points = route.mapPoints.mapIndexed { idx, pt ->
            Triple(
                ((rawX[idx] - cx) / span).toFloat(),
                ((rawY[idx] - cy) / span).toFloat(),
                if (hasEle && pt.elevationMeters != null) (((pt.elevationMeters - minEle) / eleSpan) * 0.34).toFloat() else 0f,
            )
        }
        object {
            val pts = points
            val midLatVal = midLat
            val midLonVal = midLon
            val cosLatVal = cosLat
            val cxVal = cx
            val cyVal = cy
            val spanVal = span
            val minEleVal = minEle
            val eleSpanVal = eleSpan
            val hasEleVal = hasEle
        }
    }

    fun toNorm(lat: Double, lon: Double, ele: Double?): Triple<Float, Float, Float> {
        val rx = (lon - geoSpace.midLonVal) * geoSpace.cosLatVal
        val ry = -(lat - geoSpace.midLatVal)
        return Triple(
            ((rx - geoSpace.cxVal) / geoSpace.spanVal).toFloat(),
            ((ry - geoSpace.cyVal) / geoSpace.spanVal).toFloat(),
            if (geoSpace.hasEleVal && ele != null) (((ele - geoSpace.minEleVal) / geoSpace.eleSpanVal) * 0.34).toFloat() else 0f,
        )
    }

    val markerNormalized = remember(flyoverSample, geoSpace) {
        flyoverSample?.let { toNorm(it.latitude, it.longitude, it.elevationMeters) }
    }

    LaunchedEffect(markerNormalized, followCamera, flyoverSample?.pointIndex, focusCameraOnPhotos, activePhotoCards.size, isNormalMode) {
        if (followCamera && markerNormalized != null && flyoverSample != null) {
            val focusActive = focusCameraOnPhotos && activePhotoCards.isNotEmpty()
            val targetZ = if (isNormalMode) 0f else markerNormalized.third * 0.48f
            val pts = geoSpace.pts
            val curIdx = flyoverSample.pointIndex.coerceIn(0, pts.lastIndex.coerceAtLeast(0))
            val lookBack = (curIdx - 2).coerceAtLeast(0)
            val lookAhead = (curIdx + 6).coerceAtMost(pts.lastIndex.coerceAtLeast(0))
            val dx = if (pts.size >= 2) pts[lookAhead].first - pts[lookBack].first else 0f
            val dy = if (pts.size >= 2) pts[lookAhead].second - pts[lookBack].second else -1f
            val targetYaw = if (hypot(dx, dy) > 1e-4f) atan2(-dx, -dy) else yaw
            val targetPitch = if (isNormalMode) 1.50f else 0.72f
            val targetZoom = if (focusActive) 1.56f else 1.34f
            for (step in 0 until 24) {
                camFocusX += (markerNormalized.first - camFocusX) * 0.22f
                camFocusY += (markerNormalized.second - camFocusY) * 0.22f
                camFocusZ += (targetZ - camFocusZ) * 0.20f
                yaw = lerpAngle(yaw, targetYaw, 0.12f)
                pitch += (targetPitch - pitch) * 0.08f
                zoom += (targetZoom - zoom) * 0.08f
                if (abs(markerNormalized.first - camFocusX) < 0.002f &&
                    abs(markerNormalized.second - camFocusY) < 0.002f &&
                    abs(targetPitch - pitch) < 0.005f &&
                    abs(targetZoom - zoom) < 0.005f
                ) {
                    break
                }
                delay(16L)
            }
        }
    }

    val zExaggeration = if (isNormalMode) 0f else qualityPreset.terrainExaggeration.toFloat()

    Canvas(
        modifier = modifier
            .background(bgBrush)
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    onUserMovedCamera()
                    yaw += pan.x * 0.006f
                    pitch = (pitch - pan.y * 0.005f).coerceIn(0.28f, 1.54f)
                    zoom = (zoom * gestureZoom).coerceIn(0.55f, 3.6f)
                }
            },
    ) {
        val w = size.width
        val h = size.height
        val center = Offset(w * 0.5f, h * 0.42f)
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
            MapStylePreset.NORMAL -> Color(0xFF94A3B8).copy(alpha = 0.45f)
            MapStylePreset.OUTDOORS -> Color(0xFF2D6A6B).copy(alpha = 0.42f)
            MapStylePreset.DARK -> Color(0xFF334155).copy(alpha = 0.35f)
            MapStylePreset.SATELLITE, MapStylePreset.PNOA_FLYOVER -> Color(0xFF1E3A5F).copy(alpha = 0.42f)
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
        normalized.forEachIndexed { idx, (x, y, z) ->
            val pg = project(x, y, 0f)
            val pe = project(x, y, if (isNormalMode) 0f else z)
            if (idx == 0) {
                shadowPath.moveTo(pg.x, pg.y); remainingPath.moveTo(pe.x, pe.y); donePath.moveTo(pe.x, pe.y)
            } else {
                shadowPath.lineTo(pg.x, pg.y); remainingPath.lineTo(pe.x, pe.y)
                if (idx <= splitIndex) donePath.lineTo(pe.x, pe.y)
            }
        }
        markerNormalized?.let {
            val mp = project(it.first, it.second, if (isNormalMode) 0f else it.third)
            donePath.lineTo(mp.x, mp.y)
        }
        drawPath(shadowPath, Color.Black.copy(alpha = 0.35f), style = Stroke(6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(remainingPath, SlateMuted.copy(alpha = 0.55f), style = Stroke(4.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(donePath, Brush.linearGradient(listOf(startColor, midColor, endColor)), style = Stroke(6.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))

        markerNormalized?.let {
            val mp = project(it.first, it.second, if (isNormalMode) 0f else it.third)
            drawCircle(startColor.copy(alpha = 0.4f), 28f, mp)
            drawCircle(IceWhite, 11f, mp)
            drawCircle(endColor, 7.5f, mp)
        }
    }
}
