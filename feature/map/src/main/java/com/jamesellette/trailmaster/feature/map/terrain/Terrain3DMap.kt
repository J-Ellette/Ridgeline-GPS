/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map.terrain

import android.annotation.SuppressLint
import android.content.pm.ApplicationInfo
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.feature.map.CameraSnapshot
import java.io.ByteArrayInputStream
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

private const val ASSET_HOST = "appassets.androidplatform.net"
private const val PAGE_URL = "https://$ASSET_HOST/assets/terrain3d/index.html"

/** Compose-side handle on the 3D page: what it reports, and the calls into it. */
@Stable
class Terrain3DController internal constructor() {
    internal var webView: WebView? = null

    /** The page's script has loaded and accepts calls. */
    var isReady by mutableStateOf(false)
        private set

    /** The map and its style have loaded. */
    var isMapLoaded by mutableStateOf(false)
        private set

    var flyoverProgress by mutableFloatStateOf(0f)
        private set
    var isFlying by mutableStateOf(false)
        private set
    var isFlyoverFinished by mutableStateOf(false)
        private set
    var lastError by mutableStateOf<String?>(null)
        private set

    private var styleJson: String? = null
    private var initialCamera: CameraSnapshot? = null

    /** Called on every composition: only a changed style is sent to the page. */
    internal fun configure(style: String, camera: CameraSnapshot) {
        if (initialCamera == null) initialCamera = camera
        if (style != styleJson) setStyle(style)
    }

    fun setStyle(style: String) {
        styleJson = style
        if (isReady) call("setStyle(${JSONObject.quote(style)})")
    }

    fun setRoute(points: List<GeoPoint>) {
        isFlyoverFinished = false
        flyoverProgress = 0f
        val coords = points.joinToString(",", "[", "]") { "[${it.longitude},${it.latitude}]" }
        call("setRoute(${JSONObject.quote(coords)})")
    }

    fun clearRoute() {
        isFlyoverFinished = false
        flyoverProgress = 0f
        call("clearRoute()")
    }

    fun play(speed: Float) {
        isFlyoverFinished = false
        call("play(${js(speed)})")
    }

    fun pause() = call("pause()")

    fun setSpeed(speed: Float) = call("setSpeed(${js(speed)})")

    /** A number as JavaScript reads it (never "0,25", whatever the phone's language). */
    private fun js(value: Float) = java.lang.String.format(java.util.Locale.US, "%.2f", value)

    private fun call(js: String) {
        webView?.evaluateJavascript("window.ridgeline && window.ridgeline.$js", null)
    }

    // --- From the page (main thread) ---

    internal fun onReady() {
        isReady = true
        val style = styleJson ?: return
        val camera = initialCamera ?: return
        val cameraJson = JSONObject()
            .put("lat", camera.lat)
            .put("lon", camera.lon)
            .put("zoom", camera.zoom)
            .put("bearing", camera.bearing)
            .put("pitch", 60)
        call("init(${JSONObject.quote(style)}, $cameraJson)")
    }

    internal fun onMapLoaded() {
        isMapLoaded = true
    }

    internal fun onFlyover(progress: Float, playing: Boolean) {
        flyoverProgress = progress.coerceIn(0f, 1f)
        isFlying = playing
    }

    internal fun onFlyoverFinished() {
        isFlying = false
        flyoverProgress = 1f
        isFlyoverFinished = true
    }

    internal fun onError(message: String) {
        lastError = message
    }

    internal fun detach() {
        webView = null
        isReady = false
        isMapLoaded = false
        isFlying = false
    }
}

@Composable
fun rememberTerrain3DController(): Terrain3DController = remember { Terrain3DController() }

/** Receives the page's calls on a WebView thread and hands them to the controller on the main thread. */
private class Bridge(private val controller: Terrain3DController) {
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface fun onReady() = post { controller.onReady() }

    @JavascriptInterface fun onMapLoaded() = post { controller.onMapLoaded() }

    @JavascriptInterface fun onFlyover(progress: Double, playing: Boolean) = post { controller.onFlyover(progress.toFloat(), playing) }

    @JavascriptInterface fun onFlyoverFinished() = post { controller.onFlyoverFinished() }

    @JavascriptInterface fun onError(message: String) = post { controller.onError(message.take(500)) }

    private fun post(block: () -> Unit) {
        main.post(block)
    }
}

/**
 * The 3D map: our bundled page running MapLibre GL JS in a WebView. The page loads only from the
 * app's assets; every tile request goes through [MapHttp], so the slope tiles, the shared cache
 * and the CORS headers WebGL needs all come from the app.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun Terrain3DMap(
    controller: Terrain3DController,
    styleJson: String,
    initialCamera: CameraSnapshot,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val webView = remember {
        val http = MapHttp.client(context)
        val assets = WebViewAssetLoader.Builder()
            .setDomain(ASSET_HOST)
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
            .build()
        WebView(context).apply {
            // AndroidView's default wrap-content height collapses the page's 100% heights to zero.
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.setSupportZoom(false)
            settings.mediaPlaybackRequiresUserGesture = true
            setBackgroundColor(0xFFE8F1F8.toInt())
            addJavascriptInterface(Bridge(controller), "RidgelineBridge")
            if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
                // Debug builds: page errors in logcat and chrome://inspect.
                WebView.setWebContentsDebuggingEnabled(true)
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                        Log.d("Terrain3D", "${message.messageLevel()} ${message.message()} (${message.sourceId()}:${message.lineNumber()})")
                        return true
                    }
                }
            }
            webViewClient = object : WebViewClientCompat() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    if (request.url.host == ASSET_HOST) {
                        val response = assets.shouldInterceptRequest(request.url) ?: return null
                        // Module scripts must be served as JavaScript; .mjs isn't in every MIME table.
                        if (request.url.path.orEmpty().endsWith(".mjs")) response.mimeType = "text/javascript"
                        return response
                    }
                    return proxy(http, request)
                }

                // The page never navigates anywhere.
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true
            }
        }
    }
    controller.webView = webView
    controller.configure(styleJson, initialCamera)

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, webView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> webView.onResume()
                Lifecycle.Event.ON_PAUSE -> {
                    controller.pause()
                    webView.onPause()
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        webView.loadUrl(PAGE_URL)
        onDispose {
            lifecycle.removeObserver(observer)
            controller.detach()
            webView.removeJavascriptInterface("RidgelineBridge")
            webView.destroy()
        }
    }

    AndroidView(factory = { webView }, modifier = modifier)
}

/** Fetches a GET request with the app's client and adds the CORS header WebGL textures need. */
private fun proxy(http: OkHttpClient, request: WebResourceRequest): WebResourceResponse {
    val headers = mapOf("Access-Control-Allow-Origin" to "*")
    if (request.method != "GET" || request.url.scheme != "https") {
        return WebResourceResponse("text/plain", null, 403, "Forbidden", headers, ByteArrayInputStream(ByteArray(0)))
    }
    return try {
        http.newCall(Request.Builder().url(request.url.toString()).build()).execute().use { response ->
            val body = response.body?.bytes() ?: ByteArray(0)
            val type = response.header("Content-Type")?.substringBefore(';')?.trim() ?: "application/octet-stream"
            val reason = response.message.ifBlank { if (response.isSuccessful) "OK" else "Error" }
            WebResourceResponse(type, null, response.code, reason, headers, ByteArrayInputStream(body))
        }
    } catch (e: java.io.IOException) {
        WebResourceResponse("text/plain", null, 504, "Unavailable", headers, ByteArrayInputStream(ByteArray(0)))
    }
}
