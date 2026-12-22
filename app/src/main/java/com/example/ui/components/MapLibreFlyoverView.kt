package com.example.ui.components

import android.graphics.Bitmap
import android.os.Bundle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.FlyoverSample
import com.example.data.FlyoverTimeline
import com.example.data.ImportedRoute
import com.example.data.PlaybackState
import com.example.data.QualityPreset
import com.example.ui.theme.NavyBorder
import kotlinx.coroutines.flow.StateFlow
import org.maplibre.android.MapLibre
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.HillshadeLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterDemSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private const val PNOA_WMTS_URL =
    "https://www.ign.es/wmts/pnoa-ma?service=WMTS&request=GetTile&version=1.0.0&layer=OI.OrthoimageCoverage&style=default&tilematrixset=GoogleMapsCompatible&tilematrix={z}&tilerow={y}&tilecol={x}&format=image/jpeg"
private const val TERRARIUM_DEM_URL =
    "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png"

private const val SRC_PNOA = "pnoa-raster-source"
private const val LYR_PNOA = "pnoa-raster-layer"
private const val SRC_TERRARIUM = "terrarium-dem-source"
private const val LYR_HILLSHADE = "terrarium-hillshade-layer"
private const val SRC_ROUTE = "flyover-route-source"
private const val LYR_ROUTE_CASING = "flyover-route-casing"
private const val LYR_ROUTE_LINE = "flyover-route-line"
private const val SRC_MARKERS = "flyover-markers-source"
private const val LYR_MARKERS = "flyover-markers-layer"

/**
 * Visor 3D nativo con MapLibre GL Native:
 * - Satélite WMTS PNOA (IGN)
 * - Terreno 3D con DEM Terrarium (exageración configurable)
 * - Línea naranja con casing oscuro dibujada solo hasta el punto actual
 * - Marcadores de salida (verde), posición actual (naranja con aro blanco) y meta
 * - Cámara Flyover suave con cierre panorámico fitBounds 3D
 */
@Composable
fun MapLibreFlyoverView(
    playbackState: StateFlow<PlaybackState>,
    route: ImportedRoute,
    timeline: FlyoverTimeline,
    qualityPreset: QualityPreset,
    isPlaying: Boolean,
    followCamera: Boolean,
    showFinishSummary: Boolean,
    recenterNonce: Int,
    snapshotRequestNonce: Int = 0,
    onSnapshotReady: (Bitmap?) -> Unit = {},
    cameraConfig: FlyoverCameraConfig = FlyoverCameraConfig(
        terrainExaggeration = qualityPreset.terrainExaggeration.toFloat().coerceIn(1.0f, 1.8f),
    ),
    onUserMovedCamera: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val topPaddingPx = remember(density) { with(density) { 80.dp.roundToPx() } }
    val bottomPaddingPx = remember(density) { with(density) { 265.dp.roundToPx() } }
    val lifecycleOwner = LocalLifecycleOwner.current
    val playback by playbackState.collectAsStateWithLifecycle()
    val latestOnUserMovedCamera by rememberUpdatedState(onUserMovedCamera)
    val latestOnSnapshotReady by rememberUpdatedState(onSnapshotReady)

    remember(context) {
        MapLibre.getInstance(context.applicationContext)
    }

    val mapView = remember {
        MapView(context).apply { onCreate(Bundle()) }
    }
    var mapLibreMap by remember { mutableStateOf<MapLibreMap?>(null) }
    var styleReady by remember { mutableStateOf(false) }
    var isUserGesturing by remember { mutableStateOf(false) }
    val latestPlayback by rememberUpdatedState(playback)
    val cameraController = remember(route.activityId) {
        FlyoverCameraController(cameraConfig).apply {
            reset(timeline.smoothedBearingsDeg.firstOrNull() ?: 0.0)
        }
    }

    LaunchedEffect(recenterNonce) {
        if (recenterNonce > 0) {
            cameraController.reset(timeline.smoothedBearingsDeg.firstOrNull() ?: 0.0)
        }
    }

    LaunchedEffect(cameraConfig) {
        cameraController.updateConfig(cameraConfig)
    }

    // Ciclo de vida nativo de MapView
    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
    }

    // Construir el estilo MapLibre una única vez por ruta/exageración
    LaunchedEffect(mapLibreMap, route.activityId, cameraConfig.terrainExaggeration) {
        val map = mapLibreMap ?: return@LaunchedEffect
        styleReady = false
        val styleJson = """{"version":8,"sources":{},"layers":[]}"""
        map.setStyle(Style.Builder().fromJson(styleJson)) { style ->
            // 1. Satélite PNOA (IGN)
            val pnoaTiles = TileSet("2.2.0", PNOA_WMTS_URL).apply {
                minZoom = 0f
                maxZoom = 19f
                attribution = "© IGN PNOA"
            }
            style.addSource(RasterSource(SRC_PNOA, pnoaTiles, 256))
            style.addLayer(RasterLayer(LYR_PNOA, SRC_PNOA))

            // 2. Relieve 3D Terrarium (sombreado hillshade con exageración configurable)
            val demTiles = TileSet("2.2.0", TERRARIUM_DEM_URL).apply {
                minZoom = 0f
                maxZoom = 15f
                encoding = "terrarium"
                attribution = "© Mapzen/AWS Terrain Tiles"
            }
            style.addSource(RasterDemSource(SRC_TERRARIUM, demTiles, 256))
            val hillshadeExaggeration = (cameraConfig.terrainExaggeration * 0.45f).coerceIn(0.35f, 0.95f)
            style.addLayer(
                HillshadeLayer(LYR_HILLSHADE, SRC_TERRARIUM).withProperties(
                    PropertyFactory.hillshadeExaggeration(hillshadeExaggeration),
                    PropertyFactory.hillshadeShadowColor("#0A172A"),
                    PropertyFactory.hillshadeHighlightColor("#FFFFFF"),
                ),
            )

            // 3. Ruta progresiva (casing oscuro + línea naranja)
            style.addSource(GeoJsonSource(SRC_ROUTE, FeatureCollection.fromFeatures(emptyArray())))
            style.addLayer(
                LineLayer(LYR_ROUTE_CASING, SRC_ROUTE).withProperties(
                    PropertyFactory.lineColor("#111827"),
                    PropertyFactory.lineWidth(8.5f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                    PropertyFactory.lineOpacity(0.9f),
                ),
            )
            style.addLayer(
                LineLayer(LYR_ROUTE_LINE, SRC_ROUTE).withProperties(
                    PropertyFactory.lineColor("#FF6B00"),
                    PropertyFactory.lineWidth(5.0f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                ),
            )

            // 4. Marcadores estilo Strava: salida (verde), actual (naranja compacto con aro blanco) y meta (rojo)
            style.addSource(GeoJsonSource(SRC_MARKERS, FeatureCollection.fromFeatures(emptyArray())))
            style.addLayer(
                CircleLayer(LYR_MARKERS, SRC_MARKERS).withProperties(
                    PropertyFactory.circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_VIEWPORT),
                    PropertyFactory.circleRadius(
                        Expression.match(
                            Expression.get("kind"),
                            Expression.literal(6.0f),
                            Expression.stop("current", 6.5f),
                            Expression.stop("start", 5.2f),
                            Expression.stop("finish", 5.8f),
                        ),
                    ),
                    PropertyFactory.circleColor(
                        Expression.match(
                            Expression.get("kind"),
                            Expression.literal("#FF6B00"),
                            Expression.stop("current", "#FF6B00"),
                            Expression.stop("start", "#22C55E"),
                            Expression.stop("finish", "#EF4444"),
                        ),
                    ),
                    PropertyFactory.circleStrokeColor(
                        Expression.match(
                            Expression.get("kind"),
                            Expression.literal("#FFFFFF"),
                            Expression.stop("current", "#FFFFFF"),
                            Expression.stop("start", "#052E16"),
                            Expression.stop("finish", "#FFFFFF"),
                        ),
                    ),
                    PropertyFactory.circleStrokeWidth(
                        Expression.match(
                            Expression.get("kind"),
                            Expression.literal(2.0f),
                            Expression.stop("current", 2.2f),
                            Expression.stop("start", 1.6f),
                            Expression.stop("finish", 1.8f),
                        ),
                    ),
                ),
            )

            styleReady = true
        }
    }

    // Captura de snapshot para exportación de vídeo MP4 en modo PNOA 3D
    LaunchedEffect(snapshotRequestNonce) {
        if (snapshotRequestNonce > 0) {
            val map = mapLibreMap
            if (map != null && styleReady) {
                map.snapshot { bitmap ->
                    latestOnSnapshotReady(bitmap)
                }
            } else {
                latestOnSnapshotReady(null)
            }
        }
    }

    // Actualizar trazado progresivo, marcadores y cámara en cada tick sin recrear el Style
    LaunchedEffect(styleReady, playback.progress, followCamera, showFinishSummary, isPlaying, recenterNonce) {
        if (!styleReady) return@LaunchedEffect
        val map = mapLibreMap ?: return@LaunchedEffect
        val style = map.style ?: return@LaunchedEffect
        val sample: FlyoverSample = playback.currentSample ?: timeline.sampleAt(playback.progress, cameraConfig.lookAheadMeters)

        // Actualizar GeoJson de ruta hasta el punto actual
        val routeSource = style.getSourceAs<GeoJsonSource>(SRC_ROUTE)
        if (routeSource != null) {
            val pts = route.mapPoints
            if (pts.size >= 2) {
                val endIdx = sample.pointIndex.coerceIn(0, pts.lastIndex)
                val linePts = ArrayList<Point>(endIdx + 2)
                for (i in 0..endIdx) {
                    linePts.add(Point.fromLngLat(pts[i].longitude, pts[i].latitude))
                }
                linePts.add(Point.fromLngLat(sample.longitude, sample.latitude))
                routeSource.setGeoJson(Feature.fromGeometry(LineString.fromLngLats(linePts)))
            }
        }

        // Actualizar GeoJson de marcadores (salida, actual, meta al finalizar)
        val markersSource = style.getSourceAs<GeoJsonSource>(SRC_MARKERS)
        if (markersSource != null && route.mapPoints.isNotEmpty()) {
            val features = ArrayList<Feature>(3)
            val startPt = route.mapPoints.first()
            features.add(
                Feature.fromGeometry(Point.fromLngLat(startPt.longitude, startPt.latitude)).apply {
                    addStringProperty("kind", "start")
                },
            )
            if (showFinishSummary || playback.progress >= 0.995f) {
                val endPt = route.mapPoints.last()
                features.add(
                    Feature.fromGeometry(Point.fromLngLat(endPt.longitude, endPt.latitude)).apply {
                        addStringProperty("kind", "finish")
                    },
                )
            }
            features.add(
                Feature.fromGeometry(Point.fromLngLat(sample.longitude, sample.latitude)).apply {
                    addStringProperty("kind", "current")
                },
            )
            markersSource.setGeoJson(FeatureCollection.fromFeatures(features))
        }

        if (showFinishSummary) {
            cameraController.animateToOverview(map, route)
        } else if (followCamera && !isUserGesturing) {
            cameraController.updateFollowCamera(map, sample, timeline, isPlaying)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = {
                mapView.apply {
                    getMapAsync { map ->
                        map.setPadding(0, topPaddingPx, 0, bottomPaddingPx)
                        map.uiSettings.apply {
                            isAttributionEnabled = true
                            isLogoEnabled = true
                            isCompassEnabled = false
                            isRotateGesturesEnabled = true
                            isTiltGesturesEnabled = true
                        }
                        map.addOnCameraMoveStartedListener { reason ->
                            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                                isUserGesturing = true
                            }
                        }
                        map.addOnCameraIdleListener {
                            if (isUserGesturing) {
                                isUserGesturing = false
                                cameraController.syncUserZoom(
                                    map.cameraPosition.zoom,
                                    latestPlayback.currentSample,
                                )
                            }
                        }
                        mapLibreMap = map
                    }
                }
            },
        )

        // Atribución visible y legible sobre el mapa satélite
        Surface(
            color = Color(0xAA0A172A),
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(0.5.dp, NavyBorder),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 10.dp, bottom = 198.dp),
        ) {
            Text(
                text = "© IGN PNOA · © Mapzen/AWS Terrain · © OpenStreetMap contributors",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFE2E8F0),
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}
