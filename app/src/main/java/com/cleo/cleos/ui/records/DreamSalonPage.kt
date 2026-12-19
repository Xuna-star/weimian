package com.cleo.cleos.ui.records

import android.annotation.SuppressLint
import android.graphics.Color as AColor
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.cleo.cleos.data.SereinPanel
import com.cleo.cleos.glass.*
import com.cleo.cleos.ui.common.GlassTopBar
import com.cleo.cleos.ui.common.appContainer
import com.cleo.cleos.ui.theme.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun DreamSalonPage(bottomInset: Dp, exit: () -> Unit, notes: () -> Unit) {
    val panel = appContainer().sereinPanel
    val context = LocalContext.current
    val wallpaper = LocalWallpaperBackdrop.current
    var theme by remember { mutableIntStateOf(SereinThemeStore.current(context).coerceIn(0, 7)) }
    val ui = SereinUiThemes.of(theme)
    val glass = ui.animatedGlass(LocalGlassPalette.current)
    var settingsOpen by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var state by remember { mutableStateOf("loading") }
    var readingEntry by remember { mutableStateOf<SereinPanel.Entry?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var query by remember { mutableIntStateOf(0) }
    var rows by remember { mutableStateOf<List<SereinPanel.Entry>>(emptyList()) }
    var shownRows by remember { mutableStateOf<List<SereinPanel.Entry>>(emptyList()) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf(false) }
    val active = state == "opening" || state == "reading" || state == "closing"
    val reading = state == "reading"
    val ready = state == "ready" || active
    fun fold() { web?.evaluateJavascript("window.foldDream?.()", null) }
    fun back() { if (active) fold() else exit() }
    BackHandler(!settingsOpen) { back() }
    LaunchedEffect(query) {
        busy = true
        try {
            rows = withContext(Dispatchers.IO) { panel.dreams(12).filter { it.body.isNotBlank() }.take(12) }
            error = false
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = true }
        finally { busy = false }
    }
    LaunchedEffect(web, reload) {
        delay(30000)
        if (web != null && state == "loading") state = "failed"
    }
    LaunchedEffect(web, ready, theme) {
        if (ready) web?.evaluateJavascript("window.dreamTheme($theme)", null)
    }
    LaunchedEffect(web, ready, rows) {
        if (ready) {
            val json = JSONArray()
            rows.forEach { json.put(JSONObject().put("title", it.title).put("body", it.body).put("date", it.date)) }
            shownRows = rows
            web?.evaluateJavascript("window.dreamRows($json)", null)
        }
    }
    CompositionLocalProvider(LocalSereinUi provides ui, LocalGlassPalette provides glass) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Reader sits inside the opened parchment panel (about 76% wide, 102% of its width tall).
            val readerW = minOf(maxWidth.value * .76f, maxHeight.value * .50f).dp
            val readerH = minOf(maxWidth.value * 1.02f, maxHeight.value * .70f).dp
            Box(Modifier.fillMaxSize()) {
                key(reload) {
                    AndroidView(modifier = Modifier.fillMaxSize(),
                        factory = { ctx -> WebView(ctx).apply {
                            setBackgroundColor(AColor.TRANSPARENT)
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                databaseEnabled = false
                                allowFileAccess = false
                                allowContentAccess = false
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                cacheMode = WebSettings.LOAD_NO_CACHE
                            }
                            setLayerType(View.LAYER_TYPE_HARDWARE, null)
                            isVerticalScrollBarEnabled = false
                            isHorizontalScrollBarEnabled = false
                            overScrollMode = View.OVER_SCROLL_NEVER
                            webViewClient = StreetClient(ctx, "/dream/index.html")
                            webChromeClient = object : WebChromeClient() {
                                override fun onReceivedTitle(view: WebView, title: String?) {
                                    if (web !== view) return
                                    val parsed = parseDreamTitle(title) ?: return
                                    if (parsed.phase == "opening" || parsed.phase == "reading") {
                                        readingEntry = shownRows.getOrNull(parsed.index) ?: shownRows.firstOrNull()
                                        if (parsed.phase == "reading" && readingEntry == null) readingEntry = rows.firstOrNull()
                                    }
                                    state = parsed.phase
                                }
                            }
                            web = this
                            loadUrl("https://$STREET_HOST/dream/index.html?theme=$theme")
                        } }, onRelease = { if (web === it) web = null; it.stopLoading(); it.destroy() })
                }
                if (reading) readingEntry?.let { entry ->
                    DreamReader(entry, readerW, readerH, { fold() }, Modifier.align(Alignment.Center))
                }
                val status = when {
                    state == "failed" -> "场景未加载，点刷新或打开便签"
                    state == "opening" -> "正在展开长卷…"
                    state == "reading" -> "轻滑长卷 · 返回收起"
                    state == "closing" -> "正在收起长卷…"
                    state == "loading" -> "正在布置梦境…"
                    busy -> "正在读取梦境…"
                    error -> "未能更新梦境，点刷新重试"
                    rows.isEmpty() -> "还没有梦境"
                    else -> "${rows.size} 篇 · 点亮泡阅读 · 拖动环绕 · 双指缩放"
                }
                GlassTopBar(title = "梦境", subtitle = status, backdrop = wallpaper,
                    leading = { GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "返回", { back() }, wallpaper) },
                    trailing = {
                        GlassIconButton(Icons.Rounded.Refresh, "刷新梦境", {
                            if (state == "failed") { state = "loading"; reload++ }
                            if (!busy) query++
                        }, wallpaper, enabled = !active && (!busy || state == "failed"))
                        GlassIconButton(Icons.Rounded.Settings, "细雨设置", { settingsOpen = true }, wallpaper, enabled = !active)
                    })
                if (!active) Row(Modifier.align(Alignment.BottomCenter).padding(bottom = bottomInset + 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StudyButton("便签", Icons.Rounded.AutoStories, wallpaper) { notes() }
                    StudyButton("复位", Icons.Rounded.Refresh, wallpaper, enabled = ready) { web?.evaluateJavascript("window.resetDream()", null) }
                    StudyButton("读最新", Icons.Rounded.AutoStories, wallpaper, enabled = ready && rows.isNotEmpty(), primary = true) { web?.evaluateJavascript("window.readDream(0)", null) }
                }
                if (settingsOpen) BayThemeDialog(theme, { settingsOpen = false }, { theme = SereinThemeStore.save(context, it); settingsOpen = false }, dream = true)
            }
        }
    }
}
