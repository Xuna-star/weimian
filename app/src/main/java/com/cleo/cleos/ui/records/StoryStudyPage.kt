package com.cleo.cleos.ui.records

import android.annotation.SuppressLint
import android.graphics.Color as AColor
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.cleo.cleos.glass.Backdrop
import com.cleo.cleos.glass.GlassButton
import com.cleo.cleos.glass.GlassIconButton
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.glass.LocalWallpaperBackdrop
import com.cleo.cleos.ui.common.GlassSearchField
import com.cleo.cleos.ui.common.GlassTopBar
import com.cleo.cleos.ui.common.TopBarHeight
import com.cleo.cleos.ui.theme.LocalSereinUi
import com.cleo.cleos.ui.theme.SereinThemeStore
import com.cleo.cleos.ui.theme.SereinUiColors
import com.cleo.cleos.ui.theme.SereinUiThemes
import com.cleo.cleos.ui.theme.animatedGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 叙事卷子页面：与另外五个房间一致的原生独立子页（磨砂顶栏 + 返回箭头 + 整页内容）。
 * 页面主体是一台独立 WebView，载入同一套查看器的 `?study=1` 三维书房：雕花洛可可书架、
 * 立体契约书与摊开的双页阅读。所有按钮——顶栏查找/刷新/设置、书架翻页、归架/展开、
 * 上卷/收藏/编辑/下卷/归架、保存/取消——全部是软件自带的原生磨砂玻璃控件，
 * 通过页面回报的状态驱动，网页本身不再绘制任何按钮。
 */
@Composable
internal fun StoryStudyPage(bottomInset: Dp, onExit: () -> Unit) {
    val context = LocalContext.current
    val main = remember { Handler(Looper.getMainLooper()) }
    var attempt by remember { mutableStateOf(0) }
    val bridge = remember(attempt) { StreetBridge(main) }
    val exit by rememberUpdatedState(onExit)
    var webReady by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var loadingSlow by remember { mutableStateOf(false) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var showTheme by remember { mutableStateOf(false) }
    var st by remember { mutableStateOf(StudyState()) }
    // 原生 UI 色板只认当前主题号（含原版·初雨 7）；每次从桥接/状态更新时重算，不保留上一版。
    var themeId by remember { mutableStateOf(SereinThemeStore.current(context)) }
    val ui = SereinUiThemes.of(themeId)
    var dismissedNote by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val searchFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val panel = com.cleo.cleos.ui.common.appContainer().sereinPanel
    var exhibit by remember { mutableStateOf("") }
    var queryTag by remember { mutableStateOf("") }
    val generation = attempt
    bridge.onExhibit = { exhibit = it; queryTag = "" }
    bridge.onQuery = { queryTag = it }
    bridge.onExitStory = { exit() }
    bridge.onTheme = { id -> themeId = SereinThemeStore.save(context, id) }
    bridge.onState = { json ->
        parseStudyState(json)?.let { snapshot ->
            st = snapshot
            if (snapshot.theme != themeId) themeId = SereinThemeStore.save(context, snapshot.theme)
        }
    }
    bridge.onReady = { if (generation == attempt && !failed) webReady = true }
    bridge.onFail = {
        if (generation == attempt) {
            failed = true
            webReady = false
            exhibit = ""
            queryTag = ""
            st = StudyState()
            showSearch = false
            webView = null
        }
    }

    // 叙事卷列表：沿用街景页同一路数据源，交给书房 WebView 分页立书与阅读。
    LaunchedEffect(exhibit, queryTag, webView) {
        val wv = webView ?: return@LaunchedEffect
        if (exhibit.isEmpty() || queryTag.isEmpty()) return@LaunchedEffect
        val tag = JSONObject.quote(queryTag)
        val payload = try {
            withContext(Dispatchers.IO) {
                val rows = panel.narratives(limit = 200).entries
                val arr = JSONArray()
                for (e in rows) {
                    arr.put(
                        JSONObject().put("id", e.id).put("title", e.title).put("content", e.body)
                            .put("date", e.date).put("ref", e.ref).put("coverColor", e.coverColor)
                            .put("gemColor", e.gemColor).put("badge", e.badge),
                    )
                }
                arr.toString()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            "null"
        }
        wv.evaluateJavascript("window.galleryRows?.($tag,$payload)", null)
    }

    LaunchedEffect(webView, webReady, failed) {
        loadingSlow = false
        if (!webReady && !failed && webView != null) {
            kotlinx.coroutines.delay(15000)
            loadingSlow = true
        }
    }
    LaunchedEffect(showSearch) {
        if (showSearch) runCatching { searchFocus.requestFocus() } else keyboard?.hide()
    }
    // 模式切换离开阅读/搜索时收起面板
    LaunchedEffect(st.mode) {
        if (st.mode == "shelf" || st.mode == "loading") {
            // 保持查找面板由用户自己开关；仅清空提示
        }
    }

    val wallpaper = LocalWallpaperBackdrop.current
    // 原生玻璃色板按当前主题纸/墨/旧金染色；不改成自绘按钮，也不保留上一版主题色。
    val baseGlass = LocalGlassPalette.current
    val glass = ui.animatedGlass(baseGlass)
    val p = glass
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val topCss = (statusTop + TopBarHeight).value
    val bottomCss = bottomInset.value
    val bandCss = 64.dp.value

    fun js(code: String) {
        webView?.evaluateJavascript(code, null)
    }

    fun back() {
        if (showSearch) {
            showSearch = false
            return
        }
        val wv = webView
        // 书房已就绪就交给页面自己收尾：取消编辑/先关面板，再把书归架，最后才退出子页；
        // 还在载入或载入失败时直接退回街景。
        if (wv != null && webReady && !failed) {
            wv.evaluateJavascript("window.galleryBack?.()", null)
        } else {
            exit()
        }
    }

    fun findNext() {
        if (!webReady) return
        val quoted = JSONObject.quote(query.trim())
        js("window.galleryFind&&window.galleryFind($quoted)")
    }

    BackHandler { back() }

    // 把原生顶栏与底栏的安全高度交给书房页面：书架子页内容落在顶栏之下、导航栏之上。
    LaunchedEffect(webView, webReady, topCss, bottomCss, bandCss) {
        val wv = webView ?: return@LaunchedEffect
        if (!webReady) return@LaunchedEffect
        wv.evaluateJavascript(
            "window.SereinViewer&&SereinViewer.setFrame($topCss,$bottomCss,$bandCss)",
            null,
        )
    }

    CompositionLocalProvider(LocalSereinUi provides ui, LocalGlassPalette provides glass) {
    Box(Modifier.fillMaxSize()) {
        if (!failed) key(attempt) {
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
                        loadUrl("https://$STREET_HOST/index.html?study=1")
                        webView = this
                    }
                },
            )
        }
        GlassTopBar(
            title = "叙事卷",
            subtitle = "串成长线的事",
            backdrop = wallpaper,
            leading = {
                GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "返回", { back() }, wallpaper)
            },
            // trailing 本身是带 8dp 间距的 Row：不要再套一层无间距的 Row，否则三个圆按钮会贴在一起。
            trailing = {
                GlassIconButton(
                    Icons.Rounded.Search, "在本馆查找",
                    {
                        showSearch = !showSearch
                        if (!showSearch) query = ""
                    }, wallpaper,
                    enabled = webReady && st.mode != "loading",
                    tint = if (showSearch) p.accentContent else p.content,
                )
                GlassIconButton(
                    Icons.Rounded.Refresh, "重新读取",
                    { js("window.galleryRefresh&&window.galleryRefresh()") }, wallpaper,
                    enabled = webReady,
                )
                GlassIconButton(
                    Icons.Rounded.Settings, "细雨设置",
                    { showTheme = true }, wallpaper,
                    enabled = webReady,
                )
            },
        )
        // 原生查找条：磨砂输入框 + 下一处按钮，结果通过 state.message 以提示胶囊回报
        if (showSearch && webReady && !failed) {
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(top = statusTop + TopBarHeight + 8.dp)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GlassSearchField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "查找本馆标题或正文",
                    description = "查找记忆",
                    fieldModifier = Modifier.focusRequester(searchFocus),
                    containerModifier = Modifier.weight(1f),
                )
                GlassButton(
                    onClick = { findNext() },
                    backdrop = wallpaper,
                    style = p.topBarTitle,
                    shape = GlassShape.Capsule,
                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 11.dp),
                ) {
                    Text("下一处", fontSize = 12.5.sp, color = p.content, maxLines = 1)
                }
            }
        }
        if (!webReady) {
            val retry = failed || loadingSlow
            GlassSurface(
                Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = bottomInset + 28.dp)
                    .clickable(enabled = retry) {
                        attempt++
                        webView = null
                        failed = false
                        loadingSlow = false
                    },
                shape = GlassShape.Rounded(24.dp),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
            ) {
                Text(
                    when {
                        failed -> "书房加载失败 · 点此重试"
                        loadingSlow -> "加载较慢 · 点此重试"
                        attempt > 0 -> "正在加载 3D 书房…"
                        else -> "正在打开 3D 书房…"
                    },
                )
            }
        } else if (!failed) {
            // 全部使用软件原生磨砂玻璃组件（GlassButton / GlassSurface），
            // 颜色只由当前主题的玻璃色板决定（含原版·初雨第 8 套）。
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = bottomInset + 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val note = when {
                    st.editing -> st.message.ifBlank { "编辑中" }
                    else -> st.message
                }
                // 轻量提示：两秒多自动消失，不长期挡住书页。
                LaunchedEffect(note) {
                    if (note.isBlank()) dismissedNote = ""
                    else {
                        kotlinx.coroutines.delay(2400)
                        dismissedNote = note
                    }
                }
                if (note.isNotBlank() && dismissedNote != note) {
                    GlassSurface(
                        style = p.notice,
                        shape = GlassShape.Rounded(22.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(
                            note,
                            color = p.content,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                when (st.mode) {
                    "shelf" -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StudyButton("上一页", Icons.AutoMirrored.Rounded.ArrowBack, wallpaper, enabled = st.pageNo > 0 && !st.busy) {
                            js("window.galleryGo&&window.galleryGo(${st.pageNo - 1})")
                        }
                        GlassSurface(
                            style = p.topBarTitle,
                            shape = GlassShape.Capsule,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                        ) {
                            Text(
                                if (st.count == 0) "书架空空" else "第 ${st.pageNo + 1} / ${st.pages} 页 · ${st.count} 卷",
                                color = p.content,
                                fontSize = 12.sp,
                                maxLines = 1,
                            )
                        }
                        StudyButton("下一页", Icons.AutoMirrored.Rounded.ArrowForward, wallpaper, enabled = st.pageNo + 1 < st.pages && !st.busy) {
                            js("window.galleryGo&&window.galleryGo(${st.pageNo + 1})")
                        }
                    }
                    "inspect" -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        StudyButton("归架", Icons.Rounded.Inventory2, wallpaper) {
                            js("window.galleryPut&&window.galleryPut()")
                        }
                        StudyButton("展开阅读", Icons.Rounded.AutoStories, wallpaper, primary = true, enabled = st.canUnfold) {
                            js("window.galleryUnfold&&window.galleryUnfold()")
                        }
                    }
                    "read" -> {
                        if (st.editing) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                StudyButton("保存", Icons.Rounded.Check, wallpaper, primary = true) {
                                    js("window.galleryEdit&&window.galleryEdit()")
                                }
                                StudyButton("取消", Icons.Rounded.Close, wallpaper) {
                                    js("window.galleryCancelEdit&&window.galleryCancelEdit()")
                                }
                            }
                        } else {
                            GlassSurface(
                                style = p.topBarTitle,
                                shape = GlassShape.Capsule,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("${st.progress}%", color = p.contentSecondary, fontSize = 10.5.sp)
                                    Spacer(Modifier.width(8.dp))
                                    Box(
                                        Modifier
                                            .width(118.dp)
                                            .height(3.dp)
                                            .clip(CircleShape)
                                            .background(p.content.copy(alpha = 0.14f)),
                                    ) {
                                        Box(
                                            Modifier
                                                .fillMaxHeight()
                                                .fillMaxWidth((st.progress / 100f).coerceIn(0.001f, 1f))
                                                .clip(CircleShape)
                                                .background(p.accentContent),
                                        )
                                    }
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                StudyButton("上卷", Icons.AutoMirrored.Rounded.ArrowBack, wallpaper, enabled = st.canOlder) {
                                    js("window.galleryOlder&&window.galleryOlder()")
                                }
                                StudyButton(
                                    if (st.fav) "已藏" else "收藏",
                                    if (st.fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                    wallpaper,
                                    active = st.fav,
                                ) { js("window.galleryFav&&window.galleryFav()") }
                                StudyButton("编辑", Icons.Rounded.Edit, wallpaper, enabled = st.canEdit) {
                                    js("window.galleryEdit&&window.galleryEdit()")
                                }
                                StudyButton("下卷", Icons.AutoMirrored.Rounded.ArrowForward, wallpaper, enabled = st.canNewer) {
                                    js("window.galleryNewer&&window.galleryNewer()")
                                }
                                StudyButton("归架", Icons.Rounded.Inventory2, wallpaper) {
                                    js("window.galleryPut&&window.galleryPut()")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (showTheme) SereinThemeDialog(webView, onDismiss = { showTheme = false })
    }
}

/** 书房页面回报的界面状态（?study=1 内 gallery.pushState 的 JSON）。 */
internal data class StudyState(
    val mode: String = "loading",
    val pageNo: Int = 0,
    val pages: Int = 1,
    val count: Int = 0,
    val index: Int = -1,
    val busy: Boolean = false,
    val canOlder: Boolean = false,
    val canNewer: Boolean = false,
    val fav: Boolean = false,
    val editing: Boolean = false,
    val canEdit: Boolean = false,
    val canUnfold: Boolean = false,
    val progress: Int = 0,
    val message: String = "",
    val theme: Int = 0,
)

internal fun parseStudyState(json: String): StudyState? = runCatching {
    val o = JSONObject(json)
    if (o.optString("page") != "study") null else StudyState(
        mode = o.optString("mode", "loading"),
        pageNo = o.optInt("pageNo", 0),
        pages = o.optInt("pages", 1).coerceAtLeast(1),
        count = o.optInt("count", 0),
        index = o.optInt("index", -1),
        busy = o.optBoolean("busy", false),
        canOlder = o.optBoolean("canOlder", false),
        canNewer = o.optBoolean("canNewer", false),
        fav = o.optBoolean("fav", false),
        editing = o.optBoolean("editing", false),
        canEdit = o.optBoolean("canEdit", false),
        canUnfold = o.optBoolean("canUnfold", false),
        progress = o.optInt("progress", 0).coerceIn(0, 100),
        message = o.optString("message", ""),
        theme = o.optInt("theme", 0),
    )
}.getOrNull()

/** 原生磨砂玻璃胶囊操作按钮：随主题玻璃色板换色，主/选中用主题墨色玻璃底反白。 */
@Composable
internal fun StudyButton(
    label: String,
    icon: ImageVector,
    backdrop: Backdrop,
    enabled: Boolean = true,
    primary: Boolean = false,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val p = LocalGlassPalette.current
    val highlight = primary || active
    GlassButton(
        onClick = onClick,
        backdrop = backdrop,
        enabled = enabled,
        style = p.topBar,
        contentColor = if (highlight) p.accentContent else p.content,
        shape = GlassShape.Capsule,
        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(15.dp))
            Spacer(Modifier.width(4.dp))
            Text(label, fontSize = 12.sp, maxLines = 1)
        }
    }
}
