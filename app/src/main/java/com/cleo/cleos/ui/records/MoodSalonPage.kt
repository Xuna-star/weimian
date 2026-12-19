package com.cleo.cleos.ui.records

import android.annotation.SuppressLint
import android.graphics.Color as AColor
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.cleo.cleos.glass.*
import com.cleo.cleos.ui.chat.MessageText
import com.cleo.cleos.ui.common.GlassSearchField
import com.cleo.cleos.ui.common.GlassTopBar
import com.cleo.cleos.ui.common.TopBarHeight
import com.cleo.cleos.ui.common.appContainer
import com.cleo.cleos.ui.theme.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

private val periods = listOf("全部", "近日", "一周", "一月", "旧藏", "珍藏")

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun MoodSalonPage(bottomInset: Dp, exit: () -> Unit, notes: () -> Unit) {
    val context = LocalContext.current
    val panel = appContainer().sereinPanel
    val wallpaper = LocalWallpaperBackdrop.current
    val density = LocalDensity.current
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + TopBarHeight
    var controls by remember { mutableStateOf(48.dp) }
    val bottom = bottomInset + 12.dp + controls
    var theme by remember { mutableIntStateOf(SereinThemeStore.current(context)) }
    val topPx = with(density) { top.roundToPx() }
    val bottomPx = with(density) { bottom.roundToPx() }
    var viewport by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val ui = SereinUiThemes.of(theme)
    val glass = ui.animatedGlass(LocalGlassPalette.current)
    val prefs = remember { context.getSharedPreferences("serein_mood_stars", 0) }
    var stars by remember { mutableStateOf(prefs.getStringSet("keys", emptySet()).orEmpty().toSet()) }
    var settingsOpen by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var ready by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var period by remember { mutableIntStateOf(0) }
    var hue by remember { mutableIntStateOf(0) }
    var searching by remember { mutableStateOf(false) }
    var page by remember { mutableIntStateOf(0) }
    var reload by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf(false) }
    var items by remember { mutableStateOf(emptyList<MoodItem>()) }
    var arrival by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<MoodItem?>(null) }
    var shown by remember { mutableStateOf(emptyList<MoodItem?>()) }
    var stamp by remember { mutableIntStateOf(0) }
    fun runJs(code: String) { if (ready) web?.evaluateJavascript("window.Mood?.$code", null) }
    fun back() {
        when {
            selected != null -> runJs("fold()")
            searching -> searching = false
            else -> exit()
        }
    }
    BackHandler(!settingsOpen) { back() }
    LaunchedEffect(reload) {
        busy = true
        try {
            val fresh = withContext(Dispatchers.IO) {
                val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
                panel.moods(limit = 500).first.filter { it.title.isNotBlank() || it.body.isNotBlank() }.map { moodItem(it, today) }
            }
            arrival = fresh.firstOrNull()?.takeIf { new -> reload > 0 && new.zone == 0 && items.none { it.key == new.key } }?.key
            items = fresh
            error = false
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = true }
        finally { busy = false }
    }
    val filtered = remember(items, query, period, hue, stars) {
        val word = query.trim()
        items.filter { row ->
            (period == 0 || (period == 5 && row.key in stars) || row.zone == period - 1) &&
                (hue == 0 || row.hue == hue - 1) && with(row.entry) {
                    word.isBlank() || listOf(title, body, badge, date).any { it.contains(word, ignoreCase = true) }
                }
        }.sortedByDescending { it.key in stars }
    }
    val pages = maxOf(1, (filtered.size + 47) / 48)
    val current = page.coerceIn(0, pages - 1)
    val isFiltered = period != 0 || query.isNotBlank() || hue != 0
    val slots = remember(filtered, current, stars, isFiltered) {
        moodSlots(filtered.drop(current * 48).take(48), stars, isFiltered)
    }
    fun clearFilters() { page = 0; period = 0; hue = 0; query = ""; searching = false; runJs("reset()") }
    fun failScene() {
        selected = null; ready = false
        if (attempt == 0) attempt++ else failed = true
    }
    LaunchedEffect(web, attempt, ready) {
        val view = web ?: return@LaunchedEffect
        if (!ready) { delay(30000); if (web === view && !ready) failScene() }
    }
    LaunchedEffect(web, ready, theme) { runJs("select($theme)") }
    LaunchedEffect(web, ready, topPx, bottomPx, viewport) {
        if (viewport.width > 0 && viewport.height > 0) runJs("frameInsets($topPx,$bottomPx,${viewport.width},${viewport.height})")
    }
    LaunchedEffect(web, ready, slots, selected, stars, isFiltered) {
        if (!ready || selected != null) return@LaunchedEffect
        val payload = JSONArray()
        for (item in slots) payload.put(if (item == null) JSONObject.NULL else JSONObject()
            .put("zone", item.zone).put("hue", item.hue).put("fav", item.key in stars))
        val arrive = arrival != null && slots[5]?.key == arrival && !isFiltered && current == 0
        arrival = null
        shown = slots; stamp++
        runJs("populate($stamp,$payload,$isFiltered,$arrive)")
    }
    CompositionLocalProvider(LocalSereinUi provides ui, LocalGlassPalette provides glass) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val cardHeight = maxOf(96.dp, (maxHeight - top - bottomInset) * .39f)
            if (!failed) key(attempt) {
                val generation = attempt
                AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(AColor.TRANSPARENT)
                        settings.apply {
                            javaScriptEnabled = true
                            allowFileAccess = false; allowContentAccess = false; domStorageEnabled = false
                            setSupportZoom(false); builtInZoomControls = false; displayZoomControls = false
                            useWideViewPort = true; loadWithOverviewMode = true
                            cacheMode = WebSettings.LOAD_NO_CACHE
                        }
                        // Let the hardware-accelerated window composite the live surface directly.
                        setLayerType(View.LAYER_TYPE_NONE, null)
                        isVerticalScrollBarEnabled = false; isHorizontalScrollBarEnabled = false
                        overScrollMode = View.OVER_SCROLL_NEVER
                        webViewClient = StreetClient(ctx, "/index.html", MOOD_HOST, "serein/mood")
                        webChromeClient = object : WebChromeClient() {
                            override fun onConsoleMessage(message: android.webkit.ConsoleMessage): Boolean {
                                val text = message.message()
                                if (text.startsWith("MoodStage:") || text.startsWith("MoodPixel ")) android.util.Log.i("MoodConsole", text.take(160))
                                return true
                            }
                            override fun onReceivedTitle(view: WebView, title: String?) {
                                if (view !== web || generation != attempt || failed) return
                                when (title) {
                                    "ready" -> {
                                        ready = true; selected = null
                                        view.postVisualStateCallback(generation.toLong(), object : WebView.VisualStateCallback() {
                                            override fun onComplete(requestId: Long) {
                                                if (web === view) view.postInvalidateOnAnimation()
                                            }
                                        })
                                    }
                                    "failed" -> failScene()
                                    else -> if (ready && title?.startsWith("bottle:") == true) {
                                        val hit = moodHit(title, stamp)?.let { shown.getOrNull(it) }
                                        if (hit == null) runJs("fold()") else { selected = hit; searching = false }
                                    }
                                }
                            }
                        }
                        web = this
                        val quality = if (generation == 0) "" else "&lite=1"
                        var started = false
                        addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
                            val w = r - l; val h = b - t
                            if (w > 0 && h > 0 && generation == attempt && web === this) {
                                viewport = androidx.compose.ui.unit.IntSize(w, h)
                                if (!started) {
                                    started = true
                                    loadUrl("https://$MOOD_HOST/index.html?theme=$theme&w=$w&h=$h&top=$topPx&bottom=$bottomPx$quality")
                                }
                            }
                        }
                    }
                }, onRelease = { view ->
                    if (web === view) web = null
                    view.webChromeClient = null; view.stopLoading(); view.destroy()
                })
            }
            val status = when {
                failed -> "花房未加载，可打开便签"
                !ready -> if (attempt == 0) "正在布置花房…" else "正在轻量加载…"
                selected != null -> "拖动转瓶 · 返回收起"
                error -> if (items.isEmpty()) "心绪读取失败 · 点刷新重试" else "更新失败 · 保留上次内容"
                busy -> "正在读取心绪…"
                items.isEmpty() -> "还没有心绪"
                filtered.isEmpty() -> "没有匹配的心绪"
                else -> "${filtered.size} 条 · ${current+1}/$pages 簇"
            }
            GlassTopBar(title = "心绪", subtitle = status, backdrop = wallpaper,
                leading = { GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "返回", { back() }, wallpaper) },
                trailing = {
                    GlassIconButton(Icons.Rounded.Refresh, "刷新心绪", {
                        if (failed) { failed = false; ready = false; attempt++ }
                        if (!busy) reload++
                    }, wallpaper, enabled = selected == null && (failed || !busy))
                    GlassIconButton(Icons.Rounded.Settings, "心绪主题", { settingsOpen = true }, wallpaper)
                })
            if (!ready) GlassSurface(Modifier.align(Alignment.Center), shape = GlassShape.Rounded(22.dp),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp)) {
                Text(status, color = glass.content, fontSize = 13.sp)
            }
            if (selected == null) {
                Row(Modifier.align(Alignment.BottomCenter).padding(bottom = bottomInset + 12.dp)
                    .onSizeChanged { controls = with(density) { it.height.toDp() } }
                    .horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    StudyButton("便签", Icons.Rounded.AutoStories, wallpaper) { notes() }
                    if (pages > 1) GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "上一簇", { page = current - 1 }, wallpaper, enabled = ready && current > 0)
                    StudyButton(if (searching) "收起" else "筛选", Icons.Rounded.Search, wallpaper, enabled = ready, active = searching || isFiltered) { searching = !searching }
                    if (pages > 1) GlassIconButton(Icons.AutoMirrored.Rounded.ArrowForward, "下一簇", { page = current + 1 }, wallpaper, enabled = ready && current + 1 < pages)
                    StudyButton("复位", Icons.Rounded.Refresh, wallpaper, enabled = ready) { clearFilters() }
                }
                if (searching) GlassSurface(modifier = Modifier.align(Alignment.TopCenter).padding(top = top + 6.dp, start = 12.dp, end = 12.dp).fillMaxWidth(),
                    shape = GlassShape.Rounded(22.dp), contentPadding = PaddingValues(10.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        GlassSearchField(query, { query = it; page = 0 }, "搜心绪、标签或日期", "搜索心绪")
                        MoodChoices(periods, period) { period = it; page = 0 }
                        MoodChoices(listOf("全部颜色", "粉 · 亲昵", "蓝 · 想念", "绿 · 平静"), hue) { hue = it; page = 0 }
                        Text("近日 0–2 天 · 一周 3–6 天 · 一月 7–29 天 · 旧藏 30 天以上", color = glass.contentSecondary, fontSize = 10.sp)
                    }
                }
            }
            selected?.let { item ->
                val entry = item.entry
                GlassSurface(modifier = Modifier.align(Alignment.BottomCenter).padding(start = 20.dp, end = 20.dp, bottom = bottomInset + 14.dp)
                    .widthIn(max = 420.dp).fillMaxWidth().heightIn(max = cardHeight), style = glass.card,
                    shape = GlassShape.Rounded(24.dp), contentPadding = PaddingValues(16.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(listOf(entry.badge, moodDate(entry.date)).filter { it.isNotBlank() }.joinToString(" · "), color = glass.contentSecondary, fontSize = 12.sp)
                        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                            if (entry.title.isNotBlank()) MessageText(entry.title, color = glass.content, style = TextStyle(fontSize = 15.sp, lineHeight = 22.sp), modifier = Modifier.fillMaxWidth())
                            if (entry.body.isNotBlank() && entry.body != entry.title) MessageText(entry.body, color = glass.contentSecondary, style = TextStyle(fontSize = 12.sp, lineHeight = 18.sp), modifier = Modifier.fillMaxWidth())
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            StudyButton(if (item.key in stars) "取消珍藏" else "珍藏", Icons.Rounded.Favorite, wallpaper, active = item.key in stars) {
                                stars = if (item.key in stars) stars - item.key else stars + item.key
                                prefs.edit().putStringSet("keys", stars).apply()
                            }
                            StudyButton("收起", Icons.Rounded.Close, wallpaper) { back() }
                        }
                    }
                }
            }
            if (settingsOpen) BayThemeDialog(theme, { settingsOpen = false }, {
                theme = SereinThemeStore.save(context, it); settingsOpen = false
            }, mood = true)
        }
    }
}

@Composable
private fun MoodChoices(labels: List<String>, selected: Int, choose: (Int) -> Unit) {
    val p = LocalGlassPalette.current
    val wallpaper = LocalWallpaperBackdrop.current
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        labels.forEachIndexed { index, label ->
            GlassButton(onClick = { choose(index) }, backdrop = wallpaper, shape = GlassShape.Capsule,
                style = if (selected == index) p.topBarTitle else p.topBar,
                contentColor = if (selected == index) p.accentContent else p.content,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) { Text(label, fontSize = 12.sp) }
        }
    }
}
