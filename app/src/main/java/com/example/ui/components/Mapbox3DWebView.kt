package com.example.ui.components

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import kotlinx.coroutines.delay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.FlyoverSample
import com.example.data.FlyoverTimeline
import com.example.data.ImportedRoute
import com.example.data.MapEngineStatus
import com.example.data.MapStylePreset
import com.example.data.QualityPreset
import com.example.data.RouteColorTheme
import com.example.data.RoutePhoto
import org.json.JSONArray
import org.json.JSONObject

internal const val MAP_ASSET_DOMAIN = "appassets.androidplatform.net"
internal const val MAP_ASSET_PATH = "/assets/web/map3d.html"
internal const val MAP_ASSET_URL = "https://$MAP_ASSET_DOMAIN$MAP_ASSET_PATH"

internal fun isAllowedMapAssetUrl(scheme: String?, host: String?, path: String?): Boolean =
    scheme == "https" && host == MAP_ASSET_DOMAIN && path == MAP_ASSET_PATH

/**
 * Puente WebView para Mapbox GL JS servido vía WebViewAssetLoader (HTTPS),
 * enlaces externos en navegador, actualización ligera de marcador/cámara y snapshot bajo demanda.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun Mapbox3DWebView(
    token: String,
    route: ImportedRoute,
    timeline: FlyoverTimeline,
    photos: List<RoutePhoto>,
    qualityPreset: QualityPreset,
    mapStyle: MapStylePreset,
    routeColorTheme: RouteColorTheme,
    flyoverSample: FlyoverSample?,
    isPlaying: Boolean,
    followCamera: Boolean,
    focusPhoto: Boolean = false,
    recenterNonce: Int,
    retryNonce: Int,
    snapshotRequestNonce: Int,
    onSnapshotReady: (Bitmap?) -> Unit,
    onStatusChanged: (MapEngineStatus) -> Unit,
    onUserMovedCamera: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pageLoaded by remember { mutableStateOf(false) }
    var mapReady by remember { mutableStateOf(false) }

    val routePayloadJson = remember(route, qualityPreset) { buildRouteJson(route) }
    val qualityJson = remember(qualityPreset) { buildQualityJson(qualityPreset) }
    val colorsJson = remember(routeColorTheme) { buildColorsJson(routeColorTheme) }
    val photosJson = remember(photos, timeline) { buildPhotosJson(photos, timeline) }

    LaunchedEffect(retryNonce, mapReady) {
        if (!mapReady) {
            delay(12_000L)
            if (!mapReady) {
                onStatusChanged(
                    MapEngineStatus.Error("Mapbox tardó demasiado en responder. Mostrando vista local."),
                )
            }
        }
    }

    LaunchedEffect(retryNonce) {
        if (retryNonce > 0) {
            pageLoaded = false
            mapReady = false
            onStatusChanged(MapEngineStatus.Loading)
            webViewRef?.loadUrl(MAP_ASSET_URL)
        }
    }

    LaunchedEffect(pageLoaded, routePayloadJson) {
        if (pageLoaded) {
            val initConfig = JSONObject().apply {
                put("token", token)
                put("quality", qualityJson)
                put("colors", colorsJson)
                put("styleUrl", mapStyle.mapboxStyleUrl)
                put("route", routePayloadJson)
                put("photos", photosJson)
            }
            webViewRef?.evaluateJavascript(
                "window.video3dInit && window.video3dInit($initConfig);",
                null,
            )
        }
    }

    LaunchedEffect(pageLoaded, qualityJson) {
        if (pageLoaded) {
            webViewRef?.evaluateJavascript(
                "window.video3dSetQuality && window.video3dSetQuality($qualityJson);",
                null,
            )
        }
    }

    LaunchedEffect(pageLoaded, mapStyle) {
        if (pageLoaded) {
            val escaped = JSONObject.quote(mapStyle.mapboxStyleUrl)
            webViewRef?.evaluateJavascript(
                "window.video3dSetStyle && window.video3dSetStyle($escaped);",
                null,
            )
        }
    }

    LaunchedEffect(pageLoaded, colorsJson) {
        if (pageLoaded) {
            webViewRef?.evaluateJavascript(
                "window.video3dSetColors && window.video3dSetColors($colorsJson);",
                null,
            )
        }
    }

    LaunchedEffect(pageLoaded, photosJson) {
        if (pageLoaded) {
            webViewRef?.evaluateJavascript(
                "window.video3dSetPhotos && window.video3dSetPhotos($photosJson);",
                null,
            )
        }
    }

    LaunchedEffect(pageLoaded, isPlaying, followCamera, focusPhoto) {
        if (pageLoaded) {
            webViewRef?.evaluateJavascript(
                "window.video3dSetCameraState && window.video3dSetCameraState($isPlaying,$followCamera,$focusPhoto);",
                null,
            )
        }
    }

    LaunchedEffect(pageLoaded, flyoverSample?.pointIndex) {
        val pointIndex = flyoverSample?.pointIndex
        if (pageLoaded && pointIndex != null) {
            webViewRef?.evaluateJavascript(
                "window.video3dSetDoneIndex && window.video3dSetDoneIndex($pointIndex);",
                null,
            )
        }
    }

    LaunchedEffect(pageLoaded, flyoverSample) {
        if (pageLoaded && flyoverSample != null) {
            webViewRef?.evaluateJavascript(
                "window.video3dMoveMarker && window.video3dMoveMarker(${flyoverSample.latitude},${flyoverSample.longitude},${flyoverSample.smoothedBearingDeg});",
                null,
            )
        }
    }

    LaunchedEffect(pageLoaded, recenterNonce) {
        if (pageLoaded && recenterNonce > 0) {
            webViewRef?.evaluateJavascript(
                "window.video3dRecenter && window.video3dRecenter();",
                null,
            )
        }
    }

    LaunchedEffect(pageLoaded, snapshotRequestNonce) {
        if (snapshotRequestNonce > 0) {
            if (pageLoaded) {
                webViewRef?.evaluateJavascript(
                    "window.video3dCaptureFrame && window.video3dCaptureFrame();",
                    null,
                )
            } else {
                onSnapshotReady(null)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.apply {
                removeJavascriptInterface("AndroidBridge")
                stopLoading()
                destroy()
            }
            webViewRef = null
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            onStatusChanged(MapEngineStatus.Loading)
            val assetLoader = WebViewAssetLoader.Builder()
                .setDomain(MAP_ASSET_DOMAIN)
                .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
                .build()
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                setBackgroundColor(Color.parseColor("#0A172A"))
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    databaseEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    cacheMode = WebSettings.LOAD_DEFAULT
                    mediaPlaybackRequiresUserGesture = false
                    setSupportZoom(false)
                    builtInZoomControls = false
                    displayZoomControls = false
                }
                addJavascriptInterface(
                    object {
                        @JavascriptInterface
                        fun onReady() {
                            mainHandler.post {
                                mapReady = true
                                onStatusChanged(MapEngineStatus.Ready)
                            }
                        }

                        @JavascriptInterface
                        fun onError(message: String) {
                            mainHandler.post { onStatusChanged(MapEngineStatus.Error(message)) }
                        }

                        @JavascriptInterface
                        fun onUserMovedCamera() {
                            mainHandler.post { onUserMovedCamera() }
                        }

                        @JavascriptInterface
                        fun onSnapshot(dataUrl: String) {
                            val bmp = decodeDataUrl(dataUrl)
                            mainHandler.post { onSnapshotReady(bmp) }
                        }
                    },
                    "AndroidBridge",
                )
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean = true
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): WebResourceResponse? {
                        val url = request?.url ?: return null
                        return assetLoader.shouldInterceptRequest(url)
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): Boolean {
                        val uri = request?.url ?: return true
                        if (isAllowedMapAssetUrl(uri.scheme, uri.host, uri.path)) {
                            return false
                        }
                        if (uri.scheme == "https" || uri.scheme == "http") {
                            runCatching {
                                val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(intent)
                            }
                        }
                        return true
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        pageLoaded = true
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?,
                    ) {
                        super.onReceivedError(view, request, error)
                        if (request?.isForMainFrame == true) {
                            val msg = error?.description?.toString() ?: "Error al cargar el mapa"
                            onStatusChanged(MapEngineStatus.Error(msg))
                        }
                    }

                    override fun onReceivedHttpError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        errorResponse: WebResourceResponse?,
                    ) {
                        super.onReceivedHttpError(view, request, errorResponse)
                        val host = request?.url?.host.orEmpty()
                        val code = errorResponse?.statusCode ?: return
                        if (host.contains("mapbox.com") && (code == 401 || code == 403) && !mapReady) {
                            onStatusChanged(
                                MapEngineStatus.Error("Token de Mapbox no autorizado (HTTP $code)."),
                            )
                        }
                    }

                    override fun onRenderProcessGone(
                        view: WebView?,
                        detail: RenderProcessGoneDetail?,
                    ): Boolean {
                        mainHandler.post {
                            onStatusChanged(
                                MapEngineStatus.Error("El motor WebView se detuvo. Mostrando vista local."),
                            )
                        }
                        return true
                    }
                }
                loadUrl(MAP_ASSET_URL)
                webViewRef = this
            }
        },
        update = { view -> webViewRef = view },
    )
}

private fun decodeDataUrl(dataUrl: String): Bitmap? {
    if (dataUrl.isBlank() || !dataUrl.contains(",")) return null
    return try {
        val base64 = dataUrl.substringAfter(",")
        val bytes = Base64.decode(base64, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    } catch (_: Exception) {
        null
    }
}

private fun buildQualityJson(quality: QualityPreset): JSONObject = JSONObject().apply {
    put("pixelRatioCap", quality.pixelRatioCap)
    put("terrainExaggeration", quality.terrainExaggeration)
    put("enableAtmosphere", quality.enableAtmosphere)
}

private fun buildColorsJson(theme: RouteColorTheme): JSONObject = JSONObject().apply {
    put("start", theme.startHex)
    put("mid", theme.midHex)
    put("end", theme.endHex)
}

private fun buildPhotosJson(photos: List<RoutePhoto>, timeline: FlyoverTimeline): JSONArray {
    val arr = JSONArray()
    for (p in photos) {
        val rp = p.routeProgress ?: continue
        if (!p.isPlaced) continue
        val sample = timeline.sampleAt(rp)
        arr.put(
            JSONObject().apply {
                put("lat", sample.latitude)
                put("lng", sample.longitude)
            },
        )
    }
    return arr
}

private fun buildRouteJson(route: ImportedRoute): JSONObject {
    val coords = JSONArray()
    for (pt in route.mapPoints) {
        val pair = JSONArray()
        pair.put(pt.longitude)
        pair.put(pt.latitude)
        coords.put(pair)
    }
    return JSONObject().apply {
        put("routeId", route.activityId)
        put("coords", coords)
        put("minLon", route.minLon)
        put("maxLon", route.maxLon)
        put("minLat", route.minLat)
        put("maxLat", route.maxLat)
    }
}
