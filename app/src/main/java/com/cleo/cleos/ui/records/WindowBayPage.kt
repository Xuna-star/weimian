package com.cleo.cleos.ui.records

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.cleo.cleos.data.SereinPanel
import com.cleo.cleos.glass.GlassIconButton
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.glass.LocalWallpaperBackdrop
import com.cleo.cleos.ui.common.GlassTopBar
import com.cleo.cleos.ui.common.TopBarHeight
import com.cleo.cleos.ui.common.appContainer
import com.cleo.cleos.ui.theme.LocalSereinUi
import com.cleo.cleos.ui.theme.SereinThemeStore
import com.cleo.cleos.ui.theme.SereinUiThemes
import com.cleo.cleos.ui.theme.animatedGlass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun WindowBayPage(
    bottomInset: Dp,
    onExit: () -> Unit,
    detail: @Composable (SereinPanel.Entry, () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val panel = appContainer().sereinPanel
    val wallpaper = LocalWallpaperBackdrop.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val density = LocalDensity.current
    val topFadeStart = with(density) { (statusTop + 20.dp).toPx() }
    val topFadeEnd = with(density) { (statusTop + TopBarHeight + 8.dp).toPx() }
    val bottomOpaque = with(density) { (bottomInset + 112.dp).toPx() }
    val bottomClear = with(density) { (bottomInset + 18.dp).toPx() }
    var theme by remember { mutableIntStateOf(SereinThemeStore.current(context)) }
    val ui = SereinUiThemes.of(theme)
    val glass = ui.animatedGlass(LocalGlassPalette.current)
    var rows by remember { mutableStateOf<List<SereinPanel.Entry>>(emptyList()) }
    var entry by remember { mutableStateOf<SereinPanel.Entry?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var index by remember { mutableIntStateOf(0) }
    var lifted by remember { mutableStateOf(false) }
    var stage by remember { mutableStateOf<BayStageView?>(null) }
    val projection = remember(context) { loadBayProjection(context) }

    var scene by remember { mutableStateOf<BayScene?>(null) }
    var dew by remember { mutableStateOf<Bitmap?>(null) }
    var loadingScene by remember { mutableStateOf(true) }
    var sceneError by remember { mutableStateOf<String?>(null) }
    var sceneReload by remember { mutableIntStateOf(0) }

    var queryNo by remember { mutableIntStateOf(0) }
    var dataLoading by remember { mutableStateOf(false) }
    var dataError by remember { mutableStateOf(false) }

    fun refreshAll() {
        if (sceneError != null) sceneReload++
        if (!dataLoading) queryNo++
    }
    fun chooseScene(id: Int) {
        if (id !in 0..7) return
        val safe = SereinThemeStore.save(context, id)
        if (safe != theme) {
            theme = safe
            lifted = false
        }
        showSettings = false
    }
    fun openDetail() {
        rows.getOrNull(index)?.let { item ->
            entry = item
        } ?: run { lifted = false }
    }
    fun tap() {
        if (scene == null || entry != null) return
        if (!lifted) lifted = true else openDetail()
    }
    fun step(dir: Int) {
        if (scene == null || entry != null || rows.size < 2) return
        lifted = false
        val next = ((index + dir) % rows.size + rows.size) % rows.size
        if (next != index) {
            stage?.pageFlip(dir)
            index = next
        }
    }
    fun closeEntry() { entry = null }
    fun back() {
        when {
            entry != null -> closeEntry()
            lifted -> lifted = false
            else -> onExit()
        }
    }
    BackHandler(enabled = !showSettings) { back() }

    LaunchedEffect(theme, sceneReload) {
        loadingScene = true
        sceneError = null
        val existing = dew
        try {
            val loaded = withContext(Dispatchers.IO) {
                val d = existing ?: loadDew(context)
                val fresh = loadBayScene(context, theme, d)
                Triple(d, existing == null, fresh)
            }
            if (loaded.second) dew = loaded.first
            scene = loaded.third
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            sceneError = e.message ?: "无法读取窗景"
        } finally {
            loadingScene = false
        }
    }
    LaunchedEffect(queryNo) {
        dataLoading = true
        dataError = false
        val result = try {
            withContext(Dispatchers.IO) { panel.windowShadows() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (result == null) {
            dataError = true
        } else {
            rows = result
            if (index >= rows.size) index = 0
        }
        dataLoading = false
        if (lifted && rows.isEmpty()) lifted = false
    }
    DisposableEffect(Unit) {
        onDispose {
            stage?.release()
            dew?.recycle()
        }
    }

    CompositionLocalProvider(LocalSereinUi provides ui, LocalGlassPalette provides glass) {
        Box(Modifier.fillMaxSize()) {
            val currentRow = rows.getOrNull(index)
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                onRelease = { released ->
                    if (stage === released) stage = null
                    released.release()
                },
                factory = { ctx -> BayStageView(ctx).also { view ->
                    view.setProjection(projection)
                    view.onTapCard = { tap() }
                    view.onTapGlass = { tap() }
                    view.onTapLifted = { openDetail() }
                    view.onLower = { lifted = false }
                    view.onPage = { dir -> step(dir) }
                    stage = view
                } },
                update = { view ->
                    view.setProjection(projection)
                    view.setFade(topFadeStart, topFadeEnd, bottomOpaque, bottomClear)
                    view.setScene(scene)
                    view.setCard(
                        title = currentRow?.title.orEmpty(),
                        date = currentRow?.date.orEmpty(),
                        sub = if (rows.isEmpty()) "" else "${index + 1} / ${rows.size}",
                        key = "${currentRow?.id.orEmpty()}|${currentRow?.title.orEmpty()}|${currentRow?.date.orEmpty()}|$index",
                    )
                    view.setLifted(lifted)
                    view.setPaused(entry != null)
                },
            )

            val subtitle = when {
                sceneError != null -> "窗景加载失败，点刷新重试"
                loadingScene && scene == null -> "正在准备窗景…"
                loadingScene -> "正在换景…"
                dataLoading && rows.isEmpty() -> "正在读取窗影…"
                dataError && rows.isEmpty() -> "读取失败，点刷新重试"
                rows.isEmpty() -> "还没有窗影，聊满一窗就会留下一片"
                else -> "${index + 1}/${rows.size} · ${currentRow?.title.orEmpty()}"
            }
            GlassTopBar(
                title = "窗影",
                subtitle = subtitle,
                backdrop = wallpaper,
                leading = { GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "返回", { back() }, wallpaper) },
                trailing = {
                    GlassIconButton(
                        Icons.Rounded.Refresh,
                        if (sceneError != null) "重新加载窗景" else "刷新窗影",
                        { refreshAll() },
                        wallpaper,
                        enabled = sceneError != null || (!dataLoading && !loadingScene),
                    )
                    GlassIconButton(
                        Icons.Rounded.Settings,
                        "细雨设置",
                        { showSettings = true },
                        wallpaper,
                        enabled = scene != null && sceneError == null,
                    )
                },
            )

            if (scene == null && !loadingScene) {
                GlassSurface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = bottomInset + 24.dp)
                        .clickable { sceneReload++ },
                    style = glass.notice,
                    shape = GlassShape.Rounded(22.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text("窗景没有显示出来 · 点此重试", color = glass.content, fontSize = 12.sp)
                }
            }

            if (scene != null && sceneError == null) {
                Row(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = bottomInset + 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val sceneOnly = rows.size < 2
                    val busy = dataLoading
                    // Paging only walks the window-shadow records; themes are chosen only from
                    // the settings dialog, never as a side effect of prev/next.
                    val canFlip = rows.size > 1 && !busy
                    StudyButton(
                        if (sceneOnly) "上一景" else "上一张",
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        wallpaper,
                        enabled = canFlip,
                    ) { step(-1) }
                    if (rows.isNotEmpty()) {
                        StudyButton(
                            if (lifted) "阅读全文" else "查看画片",
                            Icons.Rounded.AutoStories,
                            wallpaper,
                            enabled = !busy,
                            primary = true,
                        ) { tap() }
                    }
                    StudyButton(
                        if (sceneOnly) "下一景" else "下一张",
                        Icons.AutoMirrored.Rounded.ArrowForward,
                        wallpaper,
                        enabled = canFlip,
                    ) { step(1) }
                }
            }

            if (showSettings) BayThemeDialog(theme, onDismiss = { showSettings = false }, onChoose = { chooseScene(it) })

            entry?.let { item ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color(0xFF342F30))
                        .pointerInput(Unit) {
                            // Keep taps on empty parts of the note from reaching the scene.
                            awaitPointerEventScope { while (true) awaitPointerEvent() }
                        },
                ) { detail(item) { closeEntry() } }
            }
        }
    }
}
