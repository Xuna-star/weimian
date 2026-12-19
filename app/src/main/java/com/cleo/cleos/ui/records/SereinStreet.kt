package com.cleo.cleos.ui.records

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color as AColor
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.glass.Backdrop
import com.cleo.cleos.glass.GlassButton
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.glass.LocalWallpaperBackdrop
import kotlin.math.roundToInt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import com.cleo.cleos.R
import com.cleo.cleos.ui.common.fadingEdges
import com.cleo.cleos.ui.theme.SereinThemeStore
import com.cleo.cleos.ui.theme.SereinUiThemes
import com.cleo.cleos.ui.theme.animatedGlass
import com.cleo.cleos.ui.theme.LocalSereinUi
import java.io.InputStream

internal const val STREET_HOST = "serein.local"
internal const val MOOD_HOST = "mood.local"

/**
 * 细雨's backdrop: the Blender-built Rococo rain street diorama (an L-shaped corner block with
 * rotunda, fountain plaza and six shop fronts), rendered live from the baked mobile GLB
 * (`assets/serein/`) inside a WebView with three.js. The page renders on a transparent canvas
 * over the app wallpaper: drag orbits the camera 360°, pinch / wheel zooms, double-tap resets,
 * six room markers ride the model, a thin drizzle canvas keeps it raining, and the whole stage
 * is masked transparent above [topFrost] and below the tab bar, so what sits behind the floating
 * bars is always the app's wallpaper.
 *
 * The rendered 1080×2400 poster (`R.drawable.serein_poster`, RGBA) covers the first paint while
 * the GLB parses and warms its shaders, then cross-fades out; it stays as the fallback when a
 * device has no usable WebGL. [active] pauses the render loop while a room page covers the scene
 * (the WebView is kept alive by the caller, so coming back needs no reload).
 */
@Composable
internal fun SereinStreetScene(
    topFrost: Dp,
    bottomFrost: Dp,
    band: Dp,
    active: Boolean,
    showThemeDialog: Boolean,
    onDismissThemeDialog: () -> Unit,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val main = remember { Handler(Looper.getMainLooper()) }
    var attempt by remember { mutableStateOf(0) }
    val bridge = remember(attempt) { StreetBridge(main) }
    val open by rememberUpdatedState(onOpen)
    var webReady by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var streetMarkers by remember { mutableStateOf<List<StreetMarker>>(emptyList()) }
    var near by remember { mutableStateOf(false) }
    var hintOn by remember { mutableStateOf(true) }
    var themeId by remember { mutableStateOf(SereinThemeStore.current(context)) }
    val ui = SereinUiThemes.of(themeId)
    // 原生玻璃组件按当前主题纸/墨/旧金染色；不绘制任何自绘按钮，也不保留上一版主题色。
    val baseGlass = LocalGlassPalette.current
    val glass = ui.animatedGlass(baseGlass)
    bridge.onTheme = { id -> themeId = SereinThemeStore.save(context, id) }

    // 原生磨砂入口牌与视角按钮的数据都由页面投影后经桥接回报；网页本身不再绘制任何按钮。
    bridge.onState = { json ->
        runCatching { org.json.JSONObject(json) }.getOrNull()?.let { o ->
            if (o.optString("page") == "street") {
                near = o.optBoolean("near", false)
                hintOn = o.optBoolean("hint", true)
                if (near) streetMarkers = emptyList()
            }
        }
    }
    bridge.onMarkers = { json ->
        streetMarkers = runCatching {
            val arr = org.json.JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    add(
                        StreetMarker(
                            key = m.optString("key"),
                            label = m.optString("label"),
                            x = m.optDouble("x", 0.0).toFloat(),
                            y = m.optDouble("y", 0.0).toFloat(),
                            tint = m.optString("tint"),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    val panel = com.cleo.cleos.ui.common.appContainer().sereinPanel
    var exhibit by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    bridge.onExhibit = { exhibit = it; query = "" }
    bridge.onQuery = { query = it }
    androidx.activity.compose.BackHandler(active && exhibit.isNotEmpty()) {
        webView?.evaluateJavascript("window.galleryBack?.()", null)
    }
    LaunchedEffect(exhibit, query, active, webView) {
        val wv = webView ?: return@LaunchedEffect
        if (!active || exhibit.isEmpty() || query.isEmpty()) return@LaunchedEffect
        val tag = org.json.JSONObject.quote(query)
        val payload = try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val rows = when (exhibit) {
                    "dream" -> panel.dreams(50)
                    "window" -> panel.windowShadows(200)
                    "memory" -> panel.scenes(limit = 500)
                    "mood" -> panel.moods(limit = 200).first
                    "diary" -> panel.diaries(limit = 200)
                    "story" -> panel.narratives(limit = 200).entries
                    else -> emptyList()
                }
                val arr = org.json.JSONArray()
                for (e in rows) arr.put(org.json.JSONObject().put("id",e.id).put("title",e.title).put("content",e.body).put("date",e.date).put("ref",e.ref).put("coverColor",e.coverColor).put("gemColor",e.gemColor).put("badge",e.badge))
                arr.toString()
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { "null" }
        wv.evaluateJavascript("window.galleryRows?.($tag,$payload)", null)
    }
    var detail by remember { mutableStateOf("") }
    bridge.onDetail = { detail = it }
    LaunchedEffect(detail,exhibit) {
        if (exhibit != "memory" || detail.isEmpty()) return@LaunchedEffect
        val token = detail.substringBefore('|')
        val ref = detail.substringAfter('|')
        val body = runCatching { panel.scene(ref).body }.getOrNull()
        webView?.evaluateJavascript("window.galleryBody?.(${org.json.JSONObject.quote(token)},${body?.let { org.json.JSONObject.quote(it) } ?: "null"})",null)
    }
    var loadingSlow by remember { mutableStateOf(false) }
    LaunchedEffect(webView, webReady, failed, active) {
        loadingSlow = false
        if (!webReady && !failed && active && webView != null) {
            kotlinx.coroutines.delay(15000)
            loadingSlow = true
        }
    }
    bridge.onOpen = { key -> open(key) }
    val generation = attempt
    bridge.onReady = { if (generation == attempt && !failed) webReady = true }
    bridge.onFail = {
        if (generation == attempt) {
            failed = true
            webReady = false
            exhibit = ""
            query = ""
            webView = null
        }
    }

    // CSS pixels inside the WebView equal dp (viewport meta is width=device-width), while
    // Compose `toPx()` is physical device px — passing physical px would multiply both fade bands
    // by the screen density on 2.75x/3x phones and wash the whole street out.
    val topCss = topFrost.value
    val bottomCss = bottomFrost.value
    val bandCss = band.value
    val posterAlpha by animateFloatAsState(
        targetValue = if (webReady) 0f else 1f,
        animationSpec = tween(durationMillis = 380),
        label = "serein-poster",
    )

    CompositionLocalProvider(LocalSereinUi provides ui, LocalGlassPalette provides glass) {
    Box(modifier.fillMaxSize()) {
        if (!failed) androidx.compose.runtime.key(attempt) {
            AndroidView(
                onReset = null,
                onRelease = { released ->
                    released.removeJavascriptInterface("SereinBridge")
                    released.stopLoading()
                    released.destroy()
                },
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(AColor.TRANSPARENT)
                        @SuppressLint("SetJavaScriptEnabled")
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = false
                            allowFileAccess = false
                            allowContentAccess = false
                            mediaPlaybackRequiresUserGesture = false
                            setSupportZoom(false)
                            builtInZoomControls = false
                            displayZoomControls = false
                            useWideViewPort = true
                            loadWithOverviewMode = true
                            cacheMode = WebSettings.LOAD_NO_CACHE
                        }
                        setLayerType(View.LAYER_TYPE_HARDWARE, null)
                        isVerticalScrollBarEnabled = false
                        isHorizontalScrollBarEnabled = false
                        overScrollMode = View.OVER_SCROLL_NEVER
                        webViewClient = StreetClient(ctx)
                        addJavascriptInterface(bridge, "SereinBridge")
                        loadUrl("https://$STREET_HOST/index.html" + (if (attempt > 0) "?lite=1" else ""))
                        webView = this
                    }
                },
            )
        }
        if (posterAlpha > 0.001f) {
            // Still / first paint / fallback: the same 9:20 diorama with the WebGL framing,
            // fades out over the same two bands as the live stage once the first frame is up.
            Image(
                painter = painterResource(R.drawable.serein_poster),
                contentDescription = null,
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = posterAlpha }
                    .fadingEdges(top = topFrost + band, bottom = bottomFrost + band, fade = band, bottomFade = band),
            )
        }
        if (!webReady) {
            val retry = failed || loadingSlow
            GlassSurface(
                Modifier.align(Alignment.BottomCenter).padding(bottom = bottomFrost + 22.dp)
                    .clickable(enabled = retry) {
                        attempt++
                        webView = null
                        failed = false
                        loadingSlow = false
                    },
                shape = GlassShape.Rounded(24.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 18.dp, vertical = 12.dp),
            ) {
                androidx.compose.material3.Text(when {
                    failed -> "街景加载失败 · 点此轻量重试"
                    loadingSlow -> "加载较慢 · 点此轻量重试"
                    attempt > 0 -> "正在加载轻量街景…"
                    else -> "正在加载 3D 街景…"
                })
            }
        }

        val wallpaper = LocalWallpaperBackdrop.current
        val p = LocalGlassPalette.current
        if (active && webReady && !failed) {
            // 六个记忆入口：原生磨砂小牌钉在页面投影坐标上
            if (!near) {
                streetMarkers.forEach { m ->
                    key(m.key) {
                        StreetMarkerButton(m, wallpaper) {
                            val quoted = org.json.JSONObject.quote(m.key)
                            webView?.evaluateJavascript("window.SereinViewer&&SereinViewer.open($quoted)", null)
                        }
                    }
                }
            }
            // 视角切换：全景 / 近看（主题纸色胶囊）
            Row(
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomFrost + 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassButton(
                    onClick = { webView?.evaluateJavascript("window.SereinViewer&&SereinViewer.resetView()", null) },
                    backdrop = wallpaper,
                    style = p.topBar,
                    contentColor = if (!near) p.accentContent else p.content,
                    shape = GlassShape.Capsule,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Explore, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("全景", fontSize = 12.5.sp)
                    }
                }
                GlassButton(
                    onClick = { webView?.evaluateJavascript("window.SereinViewer&&SereinViewer.setDoorView()", null) },
                    backdrop = wallpaper,
                    style = p.topBar,
                    contentColor = if (near) p.accentContent else p.content,
                    shape = GlassShape.Capsule,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Visibility, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("近看", fontSize = 12.5.sp)
                    }
                }
            }
            // 操作提示：原生磨砂提示胶囊，首次触摸或五秒后自动隐去
            if (hintOn) {
                GlassSurface(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomFrost + 66.dp),
                    style = p.notice,
                    shape = GlassShape.Rounded(22.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text("单指旋转 · 双指平移缩放 · 双击看细节", color = p.content, fontSize = 11.sp, maxLines = 1)
                }
            }
        }
    }

    LaunchedEffect(webView, webReady, topCss, bottomCss, bandCss) {
        val wv = webView ?: return@LaunchedEffect
        wv.evaluateJavascript(
            "window.SereinViewer&&SereinViewer.setFrame($topCss,$bottomCss,$bandCss)",
            null,
        )
    }
    LaunchedEffect(webView, webReady, active) {
        val wv = webView ?: return@LaunchedEffect
        wv.evaluateJavascript(
            "window.SereinViewer&&SereinViewer.setActive(${if (active) "true" else "false"})",
            null,
        )
    }
    // A child room can change the shared theme while the street is paused.
    LaunchedEffect(active, webReady, webView) {
        if (active && webReady) {
            val selected = SereinThemeStore.current(context)
            if (selected != themeId) webView?.evaluateJavascript("window.storyChoose?.($selected)", null)
        }
    }
    if (showThemeDialog) SereinThemeDialog(webView, onDismissThemeDialog)
    }
}

/** 街景入口牌的位置与文字：x/y 是 WebView 的 CSS 像素，和 Compose 的 dp 1:1 对应。 */
internal data class StreetMarker(val key: String, val label: String, val x: Float, val y: Float, val tint: String)

@Composable
private fun StreetMarkerButton(m: StreetMarker, backdrop: Backdrop, onClick: () -> Unit) {
    val p = LocalGlassPalette.current
    val density = LocalDensity.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    val tone = runCatching { androidx.compose.ui.graphics.Color(android.graphics.Color.parseColor(m.tint)) }
        .getOrDefault(p.accentContent)
    GlassButton(
        onClick = onClick,
        backdrop = backdrop,
        modifier = Modifier
            .onSizeChanged { size = it }
            .offset {
                IntOffset(
                    (with(density) { m.x.dp.toPx() } - size.width / 2f).roundToInt(),
                    (with(density) { m.y.dp.toPx() } - size.height / 2f).roundToInt(),
                )
            },
        style = p.topBar,
        contentColor = p.content,
        shape = GlassShape.Capsule,
        contentPadding = PaddingValues(horizontal = 13.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(tone))
            Spacer(Modifier.width(6.dp))
            Text(m.label, fontSize = 12.5.sp, maxLines = 1)
        }
    }
}

/** JS → Kotlin callbacks, always re-posted to the main thread. */
internal class StreetBridge(private val main: Handler) {
    @Volatile var onExhibit: (String) -> Unit = {}
    @Volatile var onQuery: (String) -> Unit = {}
    @Volatile var onDetail: (String) -> Unit = {}
    @Volatile var onExitStory: () -> Unit = {}
    @JavascriptInterface fun exhibit(key:String) { main.post { onExhibit(key) } }
    @JavascriptInterface fun query(tag:String) { main.post { onQuery(tag) } }
    @JavascriptInterface fun detail(tag:String) { main.post { onDetail(tag) } }
    @JavascriptInterface fun exitStory() { val cb = onExitStory; main.post { cb() } }
    @Volatile var onState: (String) -> Unit = {}
    @Volatile var onMarkers: (String) -> Unit = {}
    @Volatile var onTheme: (Int) -> Unit = {}
    @JavascriptInterface fun state(json: String) { val cb = onState; main.post { cb(json) } }
    @JavascriptInterface fun markers(json: String) { val cb = onMarkers; main.post { cb(json) } }
    @JavascriptInterface fun theme(index: Int) { val cb = onTheme; main.post { cb(index) } }
    @Volatile var onOpen: (String) -> Unit = {}
    @Volatile var onReady: () -> Unit = {}
    @Volatile var onFail: (String) -> Unit = {}

    @JavascriptInterface
    fun openRoom(key: String) {
        val cb = onOpen
        main.post { cb(key) }
    }

    @JavascriptInterface
    fun ready() {
        val cb = onReady
        main.post { cb() }
    }

    @JavascriptInterface
    fun error(message: String) {
        val cb = onFail
        main.post { cb(message) }
    }
}

/**
 * Serves `assets/serein/` under https://serein.local/ so the page is same-origin and the GLB
 * can be fetched (with Range support) without any extra dependency like WebViewAssetLoader.
 */
internal class StreetClient(private val context: Context, private val entryPath: String = "/index.html", private val host: String = STREET_HOST, private val assetRoot: String = "serein") : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
        request.url.scheme != "https" || request.url.host != host || request.url.path != entryPath
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val uri = request.url ?: return null
        if (!host.equals(uri.host, ignoreCase = true)) return null
        val path = (uri.path ?: "/").trimStart('/')
        if (path.isEmpty() || path.contains("..")) return null
        return try {
            serve(path, request)
        } catch (_: Exception) {
            null
        }
    }

    private fun serve(path: String, request: WebResourceRequest): WebResourceResponse? {
        val asset = "$assetRoot/$path"
        if (path.endsWith(".glb")) {
            val afd = context.assets.openFd(asset)
            val total = afd.length
            val headers = mutableMapOf("Accept-Ranges" to "bytes", "Cache-Control" to "no-store")
            val range = request.requestHeaders?.get("Range")
            if (range != null && range.startsWith("bytes=")) {
                val spec = range.removePrefix("bytes=").split("-", limit = 2)
                val start = (spec[0].toLongOrNull() ?: 0L).coerceIn(0L, (total - 1).coerceAtLeast(0L))
                val end = (spec.getOrNull(1)?.toLongOrNull() ?: (total - 1)).coerceIn(start, (total - 1).coerceAtLeast(start))
                val len = end - start + 1
                val stream = afd.createInputStream().also { skipFully(it, start) }
                headers["Content-Length"] = len.toString()
                headers["Content-Range"] = "bytes $start-$end/$total"
                return WebResourceResponse("model/gltf-binary", null, 206, "Partial Content", headers, stream)
            }
            headers["Content-Length"] = total.toString()
            return WebResourceResponse("model/gltf-binary", null, 200, "OK", headers, afd.createInputStream())
        }
        val mime = when {
            path.endsWith(".html") -> "text/html"
            path.endsWith(".js") -> "application/javascript"
            path.endsWith(".css") -> "text/css"
            path.endsWith(".webp") -> "image/webp"
            path.endsWith(".jpg") || path.endsWith(".jpeg") -> "image/jpeg"
            path.endsWith(".json") -> "application/json"
            else -> "application/octet-stream"
        }
        return WebResourceResponse(mime, if (mime.startsWith("image/")) null else "utf-8", context.assets.open(asset))
    }

    private fun skipFully(stream: InputStream, n: Long) {
        var left = n
        while (left > 0) {
            val skipped = stream.skip(left)
            if (skipped > 0) left -= skipped else if (stream.read() < 0) return else left -= 1
        }
    }
}
