package com.cleo.cleos.ui.records

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.SereinPanel
import com.cleo.cleos.glass.GlassIconButton
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.glass.LocalWallpaperBackdrop
import com.cleo.cleos.ui.chat.MessageText
import com.cleo.cleos.ui.common.GlassPage
import com.cleo.cleos.ui.common.GlassSearchField
import com.cleo.cleos.ui.common.GlassTopBar
import com.cleo.cleos.ui.common.TopBarHeight
import com.cleo.cleos.ui.common.appContainer
import com.cleo.cleos.ui.common.fadeUnderTopBar
import com.cleo.cleos.ui.icons.MemoryIcons
import kotlinx.coroutines.launch

/**
 * The rooms of the memory library, mirroring the person's hand-drawn map. Each names the Serein
 * tool that actually holds its content; the panel never guesses with a keyword search.
 */
private enum class Room(
    val label: String,
    val hint: String,
    /** The line glyph, for the small tinted marks inside rows and headings. */
    val icon: ImageVector,
    val tint: Color,
    /** What an empty room should say: the library's own wording for "nothing here yet". */
    val empty: String,
) {
    Window("窗影", "每一窗留下的影子", MemoryIcons.Sparkles, Color(0xFF8FB4FF), "还没有窗影。聊满一窗就会留下一片。"),
    Dream("梦境", "夜里生成的梦", MemoryIcons.Cloud, Color(0xFFC9A8FF), "还没有梦境。"),
    Memory("记忆·星", "记住的事", MemoryIcons.Star, Color(0xFFFFD98A), "还没有记住的事。"),
    Mood("心绪", "偏好与心情", MemoryIcons.Heart, Color(0xFFFF9AB4), "还没有记下心情。"),
    Diary("日记", "一天一篇", MemoryIcons.NotebookPen, Color(0xFF8CE6C2), "还没有日记。"),
    Story("叙事卷", "串成长线的事", MemoryIcons.BookOpen, Color(0xFFFFCF94), "还没有叙事卷。"),
}

/**
 * The "细雨" tab. A live 3D diorama of the Rococo rain street hosts the six room entrances as
 * markers; tapping one opens its own screen backed by the Serein MCP tools.
 */
@Composable
fun MemoryRoomTab(bottomInset: Dp) {
    var room by remember { mutableStateOf<Room?>(null) }
    var showTheme by remember { mutableStateOf(false) }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val fadeBand = 64.dp
    Box(Modifier.fillMaxSize()) {
        // The street stays mounted while a room is open (paused and hidden) so coming back is
        // instant: no WebView rebuild, no second GLB parse.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = if (room == null) 1f else 0f },
        ) {
            SereinStreetScene(
                topFrost = statusTop + TopBarHeight,
                bottomFrost = bottomInset,
                band = fadeBand,
                active = room == null,
                showThemeDialog = showTheme && room == null,
                onDismissThemeDialog = { showTheme = false },
                onOpen = { key ->
                    showTheme = false
                    when (key) {
                        "dream" -> room = Room.Dream
                        "window" -> room = Room.Window
                        "diary" -> room = Room.Diary
                        "mood" -> room = Room.Mood
                        "memory" -> room = Room.Memory
                        "story" -> room = Room.Story
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        AnimatedContent(targetState = room, modifier = Modifier.fillMaxSize(), label = "memory-room") { target ->
            when (target) {
                null -> RoomOverview { showTheme = true }
                // 叙事卷和另外五个房间一样进独立子页：原生顶栏 + 返回，页内是 3D 书房书架与双页阅读。
                Room.Story -> StoryStudyPage(bottomInset) { room = null }
                Room.Dream -> {
                    var notes by remember { mutableStateOf(false) }
                    if (notes) RoomDetail(Room.Dream, bottomInset) { notes = false }
                    else DreamSalonPage(bottomInset, { room = null }, { notes = true })
                }
                Room.Window -> WindowBayPage(bottomInset, onExit = { room = null }) { entry, close ->
                    EntryScreen(entry, Room.Window, bottomInset, appContainer().sereinPanel, close)
                }
                // 心绪：独立的洛可可玻璃花房，3D 建模 + 360° 环绕，界面沿用原生磨砂玻璃组件。
                Room.Mood -> {
                    var notes by remember { mutableStateOf(false) }
                    if (notes) RoomDetail(Room.Mood, bottomInset) { notes = false }
                    else MoodSalonPage(bottomInset, { room = null }, { notes = true })
                }
                Room.Memory -> {
                    var wall by remember { mutableStateOf(false) }
                    if (wall) RoomDetail(Room.Memory, bottomInset) { wall = false }
                    else StarSalonPage(bottomInset, { room = null }, { wall = true })
                }
                else -> RoomDetail(target, bottomInset) { room = null }
            }
        }
    }
}

/**
 * The "细雨" tab's chrome when no room is open: just the floating title bar and the connection
 * dot. The live 3D diorama itself is hosted above the AnimatedContent so it survives opening
 * and closing a room. It fades into the app wallpaper (the same frosted backdrop the glass bars
 * sample) above the top bar and below the floating tab bar, with both gradient bands finished
 * before reaching the bars, so the bars only ever have clean wallpaper behind them.
 */
@Composable
private fun RoomOverview(onSettings: () -> Unit) {
    val c = appContainer()
    val p = LocalGlassPalette.current
    val ready by remember { c.sereinPanel.server }.collectAsStateWithLifecycle(null)
    val connected = ready?.let { it.enabled && it.url.isNotBlank() } == true
    val wallpaper = LocalWallpaperBackdrop.current
    Box(Modifier.fillMaxSize()) {
        GlassTopBar(
            title = "细雨",
            backdrop = wallpaper,
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlassIconButton(Icons.Rounded.Settings, "细雨设置", onSettings, wallpaper)
                    Box(Modifier.padding(start = 5.dp, end = 12.dp).size(9.dp).clip(CircleShape)
                        .background(if (connected) Color(0xFF7FE0A8) else p.error))
                }
            },
        )
    }
}

/** One room's content, read from the endpoint that holds it. */
@Composable
private fun RoomDetail(room: Room, bottomInset: Dp, onBack: () -> Unit) {
    val c = appContainer()
    val p = LocalGlassPalette.current
    val scope = rememberCoroutineScope()
    val appSettings by remember { c.settings.settings }.collectAsStateWithLifecycle(AppSettings())
    val notePositions = appSettings.notePositions
    var query by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf<SereinPanel.Domain?>(null) }
    var entries by remember { mutableStateOf<List<SereinPanel.Entry>>(emptyList()) }
    var note by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(true) }
    var opened by remember { mutableStateOf<SereinPanel.Entry?>(null) }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    fun load(q: String, d: SereinPanel.Domain? = domain) {
        busy = true
        problem = null
        scope.launch {
            try {
                val panel = c.sereinPanel
                val (list, extra) = when (room) {
                    Room.Window -> panel.windowShadows() to ""
                    Room.Dream -> panel.dreams() to ""
                    Room.Memory -> panel.scenes(domain = d) to if (d == null) "" else "只看${d.label}"
                    Room.Mood -> panel.moods(q).first to ""
                    Room.Diary -> panel.diaries(q) to ""
                    Room.Story -> panel.narratives(q).let { r ->
                        r.entries to when {
                            // 服务方明说「没有匹配的卷」：这是答复，不是读失败。
                            r.real && r.note.isNotBlank() -> r.note
                            r.real -> ""
                            // 没读到卷才拿记忆垫着，并说清这一次卡在哪。
                            else -> "库里还没有叙事卷，先给你看相关的记忆" +
                                r.note.takeIf(String::isNotBlank)?.let { "（$it）" }.orEmpty()
                        }
                    }
                }
                entries = list
                note = extra
            } catch (e: Exception) {
                entries = emptyList()
                problem = e.message ?: "读取失败"
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(room) { load("") }

    // Back walks out of one memory first, then out of the room.
    BackHandler {
        if (opened != null) opened = null else onBack()
    }

    val shown = opened
    // 记忆墙、心绪、梦境、日记、叙事卷点开是浮起的全文卡，底下这页留着；其它房间进整页详情。
    if (shown != null && room != Room.Dream && room != Room.Mood && room != Room.Diary && room != Room.Memory && room != Room.Story) {
        // The scene index lists cues, not bodies: opening one fetches the whole memory.
        EntryScreen(shown, room, bottomInset, c.sereinPanel) { opened = null }
        return
    }

    GlassPage(
        overlay = { page ->
            GlassTopBar(
                title = room.label,
                subtitle = if (room == Room.Diary && !busy && problem == null && query.isBlank()) "共 ${entries.size} 篇日记" else room.hint,
                backdrop = page,
                leading = { GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "返回", onBack, page) },
                trailing = { GlassIconButton(Icons.Rounded.Refresh, "重新读取", { load(query) }, page, enabled = !busy) },
            )
        },
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .fadeUnderTopBar(statusTop + TopBarHeight, bottom = bottomInset - 10.dp)
                .padding(top = statusTop + TopBarHeight + 6.dp),
        ) {
            // 记忆·星 browses by domain; the other rooms search their own text.
            if (room == Room.Memory) {
                DomainRow(domain) {
                    domain = it
                    load(query, it)
                }
            } else if (room != Room.Window && room != Room.Dream && room != Room.Diary) {
                GlassSearchField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = if (room == Room.Mood) "按日期看某天，如 2026-12-09" else "搜一搜${room.label}",
                    description = "搜索${room.label}",
                    containerModifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
                // A search is a deliberate act: it runs when the person finishes typing.
                LaunchedEffect(query) {
                    kotlinx.coroutines.delay(420)
                    load(query)
                }
            }
            if (note.isNotBlank()) {
                Text(
                    note,
                    color = p.contentSecondary,
                    fontSize = 11.5.sp,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
                )
            }
            when {
                busy && entries.isEmpty() -> Loading(bottomInset)
                problem != null -> Problem(problem!!, bottomInset) { load(query) }
                entries.isEmpty() -> Empty(room.empty, bottomInset)
                // 记忆墙：暖色灯串 + 木夹子 + 拍立得照片卡，错落景深，点开看全文。背景留空由用户自己换。
                room == Room.Memory -> MemoryWall(
                    entries = entries,
                    bottomInset = bottomInset,
                    panel = c.sereinPanel,
                    container = c,
                    settings = appSettings,
                )
                // 叙事卷：一卷卷故事像书立在书架上，高低错落，点开翻书看全文。
                room == Room.Story -> StoryShelf(
                    entries = entries,
                    bottomInset = bottomInset,
                )
                // 日记：一个月一本活页本，可翻页、可塞照片。
                room == Room.Diary -> DiaryWall(
                    entries = entries,
                    bottomInset = bottomInset,
                    container = c,
                    settings = appSettings,
                    onOpen = { opened = it },
                )
                // 心绪与梦境：像随手撒在桌上一样不规律地铺开，大小、角度、位置都散，彼此压叠。
                room == Room.Mood || room == Room.Dream -> ScatterNotes(
                    entries, room, bottomInset, notePositions,
                    onSave = { key, dx, dy, rot ->
                        scope.launch {
                            c.settings.update { s ->
                                s.copy(notePositions = s.notePositions + (key to "$dx|$dy|$rot"))
                            }
                        }
                    },
                ) { opened = it }
                else -> LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = bottomInset + 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(entries, key = { it.id + it.title + it.date }) { entry ->
                        EntryRow(entry, room) { opened = entry }
                    }
                }
            }
        }
    }

    // 心绪、梦境、日记：点开浮起一张全文卡，背后这页留着。
    val full = shown
    if ((room == Room.Dream || room == Room.Mood || room == Room.Diary) && full != null) {
        NoteFullCard(full, room, onDismiss = { opened = null })
    }
}

/** The domains Serein files memories under, as one row of capsules; the first is "all". */
@Composable
private fun DomainRow(selected: SereinPanel.Domain?, onPick: (SereinPanel.Domain?) -> Unit) {
    val p = LocalGlassPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DomainChip("全部", selected == null) { onPick(null) }
        SereinPanel.Domain.entries.forEach { d ->
            DomainChip(d.label, selected == d) { onPick(d) }
        }
    }
}

@Composable
private fun DomainChip(label: String, on: Boolean, onClick: () -> Unit) {
    val p = LocalGlassPalette.current
    Box(
        Modifier
            .clip(CircleShape)
            .background(if (on) p.accent.copy(alpha = 0.22f) else p.content.copy(alpha = 0.07f))
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Text(
            label,
            color = if (on) p.accentContent else p.contentSecondary,
            fontSize = 12.5.sp,
            fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
        )
    }
}

/** First couple of lines of a body, for a row that only needs a glance. */
private fun previewOf(body: String): String {
    val flat = body.replace(Regex("\\n{2,}"), "\n").trim()
    return if (flat.length <= 150) flat else flat.take(150).trimEnd() + "……"
}

/**
 * 从序号算出一个稳定的 0..1 伪随机数：同一张便签每次重组落点都一样，不会跳，
 * 但不同便签的大小、位置、角度看着是乱的——像随手撒在桌上的一叠。
 */
private fun noteHash(i: Int, salt: Int): Float {
    var x = (i * 374761393 + salt * 668265263) and 0x7fffffff
    x = (x xor (x shr 13)) * 1274126177
    x = x and 0x7fffffff
    return (x % 10000) / 10000f
}

/**
 * 用户手绘参考图的一屏排布：7 张便签错落铺满，角度各异、纸张边角互相压叠，
 * 但每张中间的文字区互不遮挡。cx/cy 为相对一屏的归一化中心位置。
 */
private data class NoteSlot(val cx: Float, val cy: Float, val tilt: Float, val scale: Float)
// 大小混搭：6 张大卡片当主体 + 4 张小卡片填空隙，彼此不压文字区。
// scale 为相对基准尺寸（见 ScatterNotes 里的 0.32f）的倍数。
private val NOTE_LAYOUT = listOf(
    NoteSlot(0.24f, 0.15f, -12f, 1.00f),
    NoteSlot(0.66f, 0.22f,   9f, 0.94f),
    NoteSlot(0.30f, 0.42f,  -6f, 1.06f),
    NoteSlot(0.70f, 0.52f,  14f, 0.88f),
    NoteSlot(0.22f, 0.68f,   7f, 1.00f),
    NoteSlot(0.64f, 0.80f,  -9f, 0.94f),
    // 小卡片填空隙（略放大，避免标签挤到换行）
    NoteSlot(0.50f, 0.31f,   8f, 0.66f),
    NoteSlot(0.86f, 0.40f, -10f, 0.64f),
    NoteSlot(0.48f, 0.61f,  -5f, 0.68f),
    NoteSlot(0.44f, 0.90f,  11f, 0.65f),
)

/**
 * 心绪与梦境的便签墙：照参考图排布，每张便签错落、压叠边角，但文字区露出来。
 * 内容比一屏长时按组往下滚，倒序由调用方的 [entries] 决定。
 */
@Composable
private fun ScatterNotes(
    entries: List<SereinPanel.Entry>,
    room: Room,
    bottomInset: Dp,
    positions: Map<String, String>,
    onSave: (String, Float, Float, Float) -> Unit,
    onOpen: (SereinPanel.Entry) -> Unit,
) {
    val scrollState = rememberScrollState()
    Box(Modifier.fillMaxSize()) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(bottom = bottomInset + 24.dp),
        ) {
            // 右侧留出滚动条的宽度，便签不会伸到滚动区下面，避免下滑误触便签。
            val barW = 26.dp
            val w = maxWidth - barW
        // 一屏高度按宽度推导（和预览一致）：BoxWithConstraints 在 verticalScroll 下
        // maxHeight 是 Infinity，而整屏高度又比内容区高，都会让坐标错位。用宽度最稳。
        val bandH = w * 1.5f
        // 组与组之间不要拼成一屏一屏的空白带：下一组往上咬进上一组的空隙。
        val groupStep = bandH * 0.84f
        val perScreen = NOTE_LAYOUT.size
        val groups = ((entries.size + perScreen - 1) / perScreen).coerceAtLeast(1)
        val totalH = groupStep * (groups - 1) + bandH

        Box(Modifier.fillMaxWidth().height(totalH)) {
            entries.forEachIndexed { i, entry ->
                val g = i / perScreen
                val slot = NOTE_LAYOUT[i % perScreen]
                val jx = w * ((noteHash(g, 11) - 0.5f) * 0.05f)
                val jy = bandH * ((noteHash(g, 12) - 0.5f) * 0.05f)
                val s = w * (0.32f * slot.scale)
                val baseX = (w * slot.cx + jx - s * 0.5f).coerceIn(4.dp, w - s - 4.dp)
                val baseY = (groupStep * g + bandH * slot.cy + jy - s * 0.5f)
                    .coerceIn(4.dp, totalH - s - 4.dp)
                val tilt = slot.tilt + (noteHash(i, 13) - 0.5f) * 4f
                val compact = slot.scale < 0.7f
                // 每张便签的稳定标识：房间 + 内容，重排/翻页后位置跟得住。
                val key = room.name + "|" + entry.id + entry.title.take(24) + entry.date
                val saved = positions[key]
                DraggableNote(
                    key = key,
                    baseX = baseX, baseY = baseY,
                    saved = saved,
                    size = s,
                    tilt = tilt,
                    tint = macaronColor(key),
                    compact = compact,
                    onSave = { dx, dy, rot -> onSave(key, dx, dy, rot) },
                    onOpen = { onOpen(entry) },
                ) {
                    when (room) {
                        Room.Mood -> MoodNoteBody(entry, compact)
                        Room.Dream -> DreamNoteBody(entry, compact)
                        else -> {}
                    }
                }
            }
        }
        }
        // 右侧专用滚动区：下滑滚页面，手指落在这里不会碰便签，解决误触。
        // 放在 BoxWithConstraints 外层，滚动条才不会跟着内容一起滚走。
        NoteScrollbar(scrollState, Modifier.align(Alignment.CenterEnd), bottomInset)
    }
}

/**
 * 右侧滚动条：一条半透明轨道 + 一个随滚动位置移动的滑块。
 * 整条区域都能拖动来滚动，且它盖在最上层、独立于便签，所以在上面滑不会误触便签。
 */
@Composable
private fun BoxScope.NoteScrollbar(scrollState: ScrollState, modifier: Modifier, bottomInset: Dp) {
    val p = LocalGlassPalette.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val maxScroll = scrollState.maxValue
    // 滑块高度按可视区/总内容比例，最小 36dp。
    val viewportPx = scrollState.viewportSize.coerceAtLeast(1)
    val totalPx = (maxScroll + viewportPx).coerceAtLeast(1)
    val thumbFrac = (viewportPx.toFloat() / totalPx).coerceIn(0.08f, 1f)
    val trackH = with(density) { (scrollState.viewportSize).toDp() } - bottomInset - 24.dp
    val thumbH = (trackH * thumbFrac).coerceAtLeast(36.dp)
    val travel = (trackH - thumbH).coerceAtLeast(0.dp)
    val progress = if (maxScroll > 0) scrollState.value.toFloat() / maxScroll else 0f
    val thumbY = travel * progress

    Box(
        modifier
            .fillMaxHeight()
            .width(26.dp)
            .padding(vertical = bottomInset + 12.dp)
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { pos ->
                        // 点按轨道：按比例跳到对应位置。
                        if (maxScroll > 0) {
                            val frac = (pos.y - with(density) { thumbH.toPx() } / 2f) /
                                with(density) { travel.toPx() }.coerceAtLeast(1f)
                            scope.launch { scrollState.scrollTo((frac.coerceIn(0f, 1f) * maxScroll).toInt()) }
                        }
                    },
                ) { change, amount ->
                    change.consume()
                    if (maxScroll > 0) {
                        val dyPx = with(density) { thumbY.toPx() + amount.y }
                        val frac = (dyPx / with(density) { travel.toPx() }.coerceAtLeast(1f)).coerceIn(0f, 1f)
                        scope.launch { scrollState.scrollTo((frac * maxScroll).toInt()) }
                    }
                }
            },
    ) {
        // 轨道
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(p.contentSecondary.copy(alpha = 0.10f)),
        )
        // 滑块
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .offset(y = thumbY)
                .width(5.dp)
                .height(thumbH)
                .clip(RoundedCornerShape(3.dp))
                .background(p.contentSecondary.copy(alpha = 0.32f)),
        )
    }
}

/** 低饱和马卡龙色系：按便签 key 稳定取色，纸面柔和、文字仍用调色板深色保证可读。 */
private val MACARON = listOf(
    0xFFF3EFEF.toInt(), // 淡粉
    0xFFEFF1F3.toInt(), // 淡蓝
    0xFFF0F2F0.toInt(), // 淡绿
    0xFFF4F2EE.toInt(), // 淡黄
    0xFFF1EFF3.toInt(), // 淡紫
    0xFFF3F1EF.toInt(), // 淡橙
    0xFFEFF2F3.toInt(), // 淡青
)
private fun macaronColor(key: String): Color {
    var h = 0
    for (ch in key) h = (h * 31 + ch.code) and 0x7fffffff
    return Color(MACARON[h % MACARON.size])
}

/**
 * 可拖动的便签：默认落在 [baseX]/[baseY]，用户拖动后把偏移 [saved] 叠加上去。
 * 偏移用局部状态维护，拖动时只重组这一张；松手才写回设置，避免整页卡顿。
 */
@Composable
private fun DraggableNote(
    key: String,
    baseX: Dp,
    baseY: Dp,
    saved: String?,
    size: Dp,
    tilt: Float,
    tint: Color,
    compact: Boolean,
    onSave: (Float, Float, Float) -> Unit,
    onOpen: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val savedParts = saved?.split("|")
    val initX = savedParts?.getOrNull(0)?.toFloatOrNull() ?: 0f
    val initY = savedParts?.getOrNull(1)?.toFloatOrNull() ?: 0f
    val initRot = savedParts?.getOrNull(2)?.toFloatOrNull() ?: 0f
    var dx by remember(key) { mutableStateOf(initX) }
    var dy by remember(key) { mutableStateOf(initY) }
    var rot by remember(key) { mutableStateOf(initRot) }
    // 手指抬起后延迟写盘，避免拖动过程中每一帧都读设置。用一个自增计数触发防抖。
    var editTick by remember(key) { mutableStateOf(0) }
    LaunchedEffect(editTick) {
        if (editTick > 0) {
            kotlinx.coroutines.delay(300)
            onSave(dx, dy, rot)
        }
    }
    val density = LocalDensity.current
    SquareNote(
        tilt = tilt + rot,
        tint = tint,
        compact = compact,
        modifier = Modifier
            .offset(x = baseX + dx.dp, y = baseY + dy.dp)
            .size(size)
            // 轻点弹卡：独立节点，之前已验证稳定。
            .pointerInput(key) {
                detectTapGestures(onTap = { onOpen() })
            }
            .pointerInput(key) {
                // 拖动和旋转合在同一个 detectTransformGestures 里：它的 pan 在单指时
                // 就是拖动位移，rotation 在双指时就是旋转角。这样不再出现“transform
                // 节点吞掉单指事件、drag 节点永远收不到位移”的问题（拖不动的根因）。
                detectTransformGestures { _, pan, _, rotation ->
                    val px = with(density) { pan.x.toDp().value }
                    val py = with(density) { pan.y.toDp().value }
                    dx += px
                    dy += py
                    rot += rotation
                    if (rotation != 0f || kotlin.math.abs(px) > 0.5f || kotlin.math.abs(py) > 0.5f) {
                        editTick++ // 触发延迟写盘
                    }
                }
            },
        content = content,
    )
}

/**
 * 一张正方形玻璃便签：顶部一条胶带，整体按 [tilt] 倾斜。
 * 位置与尺寸由外部的 [modifier] 给定（散布布局算好的落点）。
 */
@Composable
private fun SquareNote(
    tilt: Float,
    tint: Color,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val radius = if (compact) 11.dp else 16.dp
    // 轻量纸面：纯色背景 + 淡边框 + 小阴影。不用玻璃折射/模糊，滚动拖动才流畅。
    Box(
        modifier.graphicsLayer {
            rotationZ = tilt
            transformOrigin = TransformOrigin(0.5f, 0.06f)
        }
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .shadow(elevation = if (compact) 3.dp else 5.dp, shape = RoundedCornerShape(radius), clip = false)
                .background(tint, RoundedCornerShape(radius))
                .border(1.dp, Color.Black.copy(alpha = 0.06f), RoundedCornerShape(radius))
                .padding(
                    start = if (compact) 9.dp else 13.dp,
                    end = if (compact) 9.dp else 13.dp,
                    top = if (compact) 12.dp else 19.dp,
                    bottom = if (compact) 8.dp else 12.dp,
                ),
        ) {
            Column(Modifier.fillMaxSize(), content = content)
        }
        // 胶带压在纸面上沿：用同色稍深一点，保持马卡龙色调。
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .offset(y = if (compact) (-5).dp else (-7).dp)
                .width(if (compact) 30.dp else 44.dp)
                .height(if (compact) 10.dp else 14.dp)
                .graphicsLayer { rotationZ = 6f }
                .background(Color.White.copy(alpha = 0.55f), RoundedCornerShape(2.dp))
                .border(1.dp, Color.Black.copy(alpha = 0.05f), RoundedCornerShape(2.dp)),
        )
    }
}

/**
 * 心绪便签的内容：标签（心形 + mood_label）、正文、总结、时间四层，字号依次收小。
 * 正文与总结走 markdown；正方形空间有限，长文按行数收住，整条不点开。
 */
@Composable
private fun MoodNoteBody(entry: SereinPanel.Entry, compact: Boolean = false) {
    val p = LocalGlassPalette.current
    if (entry.badge.isNotBlank()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Icon(Room.Mood.icon, null, tint = p.contentSecondary, modifier = Modifier.size(if (compact) 11.dp else 12.dp))
            Spacer(Modifier.width(if (compact) 4.dp else 5.dp))
            Text(
                entry.badge,
                color = p.contentSecondary,
                fontSize = if (compact) 10.5.sp else 10.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (entry.title.isNotBlank()) {
        Spacer(Modifier.height(if (compact) 4.dp else 7.dp))
        if (compact) {
            // 小卡片空间小，纯文本限行，避免 markdown 溢出。
            Text(
                entry.title,
                color = p.content,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            // 大卡片正文走 markdown。
            MessageText(
                entry.title,
                color = p.content,
                style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    // 小卡片空间有限，只留正文；大卡片才展示总结和时间。
    if (!compact && entry.body.isNotBlank()) {
        Spacer(Modifier.height(6.dp))
        MessageText(
            entry.body,
            color = p.contentSecondary,
            style = TextStyle(fontSize = 11.sp, lineHeight = 15.sp),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (!compact && entry.date.isNotBlank()) {
        Spacer(Modifier.height(6.dp))
        Text(entry.date, color = p.contentSecondary.copy(alpha = 0.65f), fontSize = 9.sp)
    }
}

/** 梦境便签的内容：标题给主体，下面露两行正文，点一下看全文。 */
@Composable
private fun DreamNoteBody(entry: SereinPanel.Entry, compact: Boolean = false) {
    val p = LocalGlassPalette.current
    Column(Modifier.fillMaxSize()) {
        if (entry.badge.isNotBlank()) {
            Text(
                entry.badge,
                color = p.contentSecondary,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(if (compact) 4.dp else 6.dp))
        }
        Text(
            entry.title,
            color = p.content,
            fontSize = if (compact) 11.5.sp else 13.sp,
            lineHeight = if (compact) 15.sp else 18.sp,
            maxLines = if (compact) 5 else 4,
            overflow = TextOverflow.Ellipsis,
        )
        if (!compact && entry.body.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                previewOf(entry.body),
                color = p.contentSecondary,
                fontSize = 10.5.sp,
                lineHeight = 14.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 心绪、梦境点开后浮起的全文便签卡，背后页面保留，点卡片外或关闭即回。 */
@Composable
private fun NoteFullCard(entry: SereinPanel.Entry, room: Room, onDismiss: () -> Unit) {
    val p = LocalGlassPalette.current
    val tint = room.tint
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.35f))
                .clickable { onDismiss() }
                .padding(horizontal = 26.dp, vertical = 90.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .wrapContentHeight()
                    .clickable(enabled = false) {}
                    .graphicsLayer { rotationZ = -1.2f },
            ) {
                GlassSurface(
                    Modifier
                        .fillMaxWidth()
                        .shadow(elevation = 16.dp, shape = RoundedCornerShape(20.dp), clip = false),
                    shape = GlassShape.Rounded(20.dp),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 26.dp, bottom = 20.dp),
                ) {
                    Column(Modifier.fillMaxWidth().wrapContentHeight().verticalScroll(rememberScrollState())) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(room.icon, null, tint = tint, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(7.dp))
                            Text(room.label, color = tint, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.weight(1f))
                            Text("关闭", color = p.contentSecondary, fontSize = 12.sp, modifier = Modifier.clickable { onDismiss() })
                        }
                        Spacer(Modifier.height(14.dp))
                        if (room == Room.Mood && entry.badge.isNotBlank()) {
                            Text(entry.badge, color = tint, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(8.dp))
                        }
                        // 心绪：title=正文（markdown）、body=总结、date=时间；梦境：title=标题、body=正文。
                        Text(entry.title, color = p.content, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, lineHeight = 25.sp)
                        if (entry.date.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(entry.date, color = p.contentSecondary, fontSize = 11.sp)
                        }
                        Spacer(Modifier.height(16.dp))
                        if (entry.body.isNotBlank()) {
                            MessageText(
                                entry.body,
                                color = p.content,
                                style = TextStyle(fontSize = 14.sp, lineHeight = 22.sp),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .offset(y = (-8).dp)
                        .width(58.dp)
                        .height(16.dp)
                        .graphicsLayer { rotationZ = 6f }
                        .background(tint.copy(alpha = 0.28f), RoundedCornerShape(2.dp))
                        .border(1.dp, tint.copy(alpha = 0.2f), RoundedCornerShape(2.dp)),
                )
            }
        }
    }
}

@Composable
private fun EntryRow(entry: SereinPanel.Entry, room: Room, onOpen: () -> Unit) {
    val p = LocalGlassPalette.current
    GlassSurface(
        Modifier.fillMaxWidth().clickable { onOpen() },
        // Window rows grew a thin yellow fringe: the glass dispersion sampling past the card
        // edge pulls the warm wallpaper into a hard yellow cut. Turn off refraction/dispersion
        // (and the rim) for these rows so the edge samples stay clean.
        style = if (room == Room.Window) p.card.copy(
            highlight = 0f,
            rimWidth = 0.dp,
            refraction = 0.dp,
            dispersion = 0f,
        ) else p.card,
        shape = GlassShape.Rounded(22.dp),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 15.dp),
    ) {
        // A window shadow is a folder: on the list it is just its name, the contents live inside.
        if (room == Room.Window) {
            Box(Modifier.fillMaxWidth().heightIn(min = 80.dp), contentAlignment = Alignment.CenterStart) {
                Text(
                    entry.title,
                    color = p.content,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(28.dp).clip(CircleShape).background(room.tint.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(room.icon, null, tint = room.tint, modifier = Modifier.size(15.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        entry.title,
                        color = p.content,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (entry.date.isNotBlank()) {
                        Spacer(Modifier.width(8.dp))
                        Text(entry.date, color = p.contentSecondary, fontSize = 10.5.sp)
                    }
                }
                if (entry.body.isNotBlank()) {
                    Spacer(Modifier.height(9.dp))
                    val preview = remember(entry.body) { previewOf(entry.body) }
                    MessageText(
                        preview,
                        color = p.contentSecondary,
                        style = TextStyle(fontSize = 12.5.sp, lineHeight = 19.sp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (entry.badge.isNotBlank() && entry.badge != entry.date) {
                    Spacer(Modifier.height(8.dp))
                    Text(entry.badge, color = p.contentSecondary.copy(alpha = 0.75f), fontSize = 10.5.sp)
                }
            }
        }
    }
}

/**
 * One entry in full, with the room's colour on the heading. A scene's index row carries only
 * its cues, so opening one fetches the whole memory; a failure there still shows the cues.
 */
@Composable
private fun EntryScreen(
    entry: SereinPanel.Entry,
    room: Room,
    bottomInset: Dp,
    panel: SereinPanel,
    onBack: () -> Unit,
) {
    // A window shadow is three folded notes, not one block of text.
    if (room == Room.Window && entry.sections.isNotEmpty()) {
        WindowShadowScreen(entry, bottomInset, onBack)
        return
    }
    val p = LocalGlassPalette.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var full by remember(entry) { mutableStateOf(entry) }
    var loading by remember(entry) { mutableStateOf(entry.ref.isNotBlank() && room == Room.Memory) }

    LaunchedEffect(entry) {
        if (!loading) return@LaunchedEffect
        full = runCatching { panel.scene(entry.ref) }.getOrDefault(entry)
        loading = false
    }

    GlassPage(
        overlay = { page ->
            GlassTopBar(
                title = room.label,
                subtitle = full.date.ifBlank { null },
                backdrop = page,
                leading = { GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "返回", onBack, page) },
            )
        },
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .fadeUnderTopBar(statusTop + TopBarHeight, bottom = bottomInset - 10.dp)
                .verticalScroll(rememberScrollState())
                .padding(start = 18.dp, end = 18.dp, top = statusTop + TopBarHeight + 14.dp, bottom = bottomInset + 28.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(room.tint.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(room.icon, null, tint = room.tint, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(10.dp))
                if (full.badge.isNotBlank() && full.badge != full.date) {
                    Text(full.badge, color = p.contentSecondary, fontSize = 11.5.sp)
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(full.title, color = p.content, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, lineHeight = 27.sp)
            if (full.date.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(full.date, color = p.contentSecondary, fontSize = 12.sp)
            }
            Spacer(Modifier.height(16.dp))
            if (loading) {
                CircularProgressIndicator(color = p.accentContent, strokeWidth = 2.5.dp, modifier = Modifier.size(22.dp))
            } else if (room == Room.Diary) {
                // 日记正文按 Markdown 排版：标题、列表、引用、代码各归其位。
                DiaryMarkdown(
                    source = full.body.trim(),
                    color = p.content,
                    soft = p.contentSecondary,
                    accent = p.accentContent,
                    base = 14.sp,
                    line = 23.5.sp,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                MessageText(
                    full.body,
                    color = p.content,
                    style = TextStyle(fontSize = 14.sp, lineHeight = 23.sp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * A window shadow opens like a little paper folder. Two leaves sit mouth to mouth: the upper one
 * ("what I see in you") hangs its tab below itself, the lower one ("what I see in myself") raises
 * its tab above itself, and the two tabs meet in the middle. The events of the window follow as a
 * third leaf. Every leaf is frosted glass with a tab that sticks out past its edge.
 */
@Composable
private fun WindowShadowScreen(entry: SereinPanel.Entry, bottomInset: Dp, onBack: () -> Unit) {
    val p = LocalGlassPalette.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    GlassPage(
        overlay = { page ->
            GlassTopBar(
                title = "窗影",
                subtitle = entry.date.ifBlank { null },
                backdrop = page,
                leading = { GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "返回", onBack, page) },
            )
        },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // The three slips together are one page: four fifths of the display, with an even
            // margin on all four sides. The top margin never sits under the title bar.
            val sidePad = maxWidth * 0.05f
            val topPad = maxOf(maxHeight * 0.1f, statusTop + TopBarHeight + 10.dp)
            val bottomPad = maxOf(maxHeight * 0.1f, bottomInset + 10.dp)
            val page = maxHeight * 0.8f
            // Title and date sit inside the page too, so the slips split what is left of it.
            val titleBlock = 27.dp + 5.dp + 16.dp + 20.dp
            val gap = 14.dp
            val noteCount = listOf(
                entry.sections["user_view"].orEmpty(),
                entry.sections["self_view"].orEmpty(),
                entry.sections["recent_events"].orEmpty().ifBlank { entry.body },
            ).count { it.isNotBlank() }.coerceAtLeast(1)
            val noteMinHeight = ((page - titleBlock - gap * (noteCount - 1)) / noteCount).coerceAtLeast(120.dp)
            Column(
                Modifier
                    .fillMaxSize()
                    .fadeUnderTopBar(statusTop + TopBarHeight, bottom = bottomInset - 10.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(start = sidePad, end = sidePad, top = topPad, bottom = bottomPad),
            ) {
                Text(entry.title, color = p.content, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, lineHeight = 27.sp)
                if (entry.date.isNotBlank()) {
                    Spacer(Modifier.height(5.dp))
                    Text(entry.date, color = p.contentSecondary, fontSize = 12.sp)
                }
                Spacer(Modifier.height(20.dp))

                val userView = entry.sections["user_view"].orEmpty()
                val selfView = entry.sections["self_view"].orEmpty()
                val events = entry.sections["recent_events"].orEmpty().ifBlank { entry.body }

                if (userView.isNotBlank()) {
                    StickyNote("我眼中的你", userView, tilt = -4f, widthFrac = 0.94f, alignEnd = false, minHeight = noteMinHeight)
                }
                if (selfView.isNotBlank()) {
                    if (userView.isNotBlank()) Spacer(Modifier.height(14.dp))
                    StickyNote(
                        "我眼中的自己", selfView, tilt = 3f, widthFrac = 0.92f, alignEnd = true,
                        minHeight = noteMinHeight,
                        modifier = Modifier.offset(y = if (userView.isNotBlank()) (-10).dp else 0.dp),
                    )
                }
                if (events.isNotBlank()) {
                    // Just its top edge tucked under the note above, so the pile overlaps without
                    // covering any of the words on the note underneath.
                    StickyNote(
                        "这一窗发生的事", events, tilt = 1.5f, widthFrac = 0.97f, alignEnd = false,
                        minHeight = noteMinHeight,
                        modifier = Modifier.offset(y = (-7).dp),
                    )
                }
            }
        }
    }
}

/** Body type steps down as a note gets longer, so a long one stays comfortable instead of sprawling. */
private fun noteBodySize(text: String): TextUnit = when {
    text.length <= 160 -> 14.sp
    text.length <= 400 -> 13.sp
    text.length <= 800 -> 12.sp
    else -> 11.sp
}

/**
 * One frosted slip left at its own slight angle, so a handful of them read as notes dropped in
 * passing rather than a grid of cards. Same glass and the same palette as every other surface in
 * the app, so it follows the wallpaper and the user's glass tuning.
 *
 * [minHeight] is only a floor: the slip grows with its text, and the page scrolls, so nothing is
 * ever cut off.
 */
@Composable
private fun ColumnScope.StickyNote(
    heading: String,
    text: String,
    tilt: Float,
    widthFrac: Float,
    alignEnd: Boolean,
    minHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val p = LocalGlassPalette.current
    val shape = GlassShape.Rounded(18.dp)
    val bodySize = noteBodySize(text)
    Box(
        modifier
            .fillMaxWidth(widthFrac)
            .align(if (alignEnd) Alignment.End else Alignment.Start)
            .graphicsLayer {
                rotationZ = tilt
                transformOrigin = TransformOrigin(0.5f, 0.08f)
            },
    ) {
        GlassSurface(
            Modifier
                .fillMaxWidth()
                .heightIn(min = minHeight)
                .shadow(elevation = 9.dp, shape = RoundedCornerShape(18.dp), clip = false),
            shape = shape,
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 20.dp, bottom = 18.dp),
        ) {
            Column {
                Text(
                    heading,
                    color = p.accentContent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.3.sp,
                )
                Spacer(Modifier.height(7.dp))
                MessageText(
                    text,
                    color = p.content,
                    style = TextStyle(fontSize = bodySize, lineHeight = bodySize * 1.6f),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        // The tape is drawn after the slip, so it lies across the top edge instead of being
        // hidden underneath it.
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .offset(y = (-9).dp)
                .width(68.dp)
                .height(19.dp)
                .graphicsLayer { rotationZ = 7f }
                .background(p.accent.copy(alpha = 0.22f), RoundedCornerShape(2.dp))
                .border(1.dp, p.accent.copy(alpha = 0.18f), RoundedCornerShape(2.dp)),
        )
    }
}

@Composable
private fun Loading(bottomInset: Dp) {
    val p = LocalGlassPalette.current
    Column(
        Modifier.fillMaxSize().padding(bottom = bottomInset),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = p.accentContent, strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
        Spacer(Modifier.height(12.dp))
        Text("翻找中…", color = p.contentSecondary, fontSize = 12.5.sp)
    }
}

@Composable
private fun Problem(message: String, bottomInset: Dp, onRetry: () -> Unit) {
    val p = LocalGlassPalette.current
    Column(
        Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = bottomInset),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("没能读到", color = p.content, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(8.dp))
        Text(message, color = p.contentSecondary, fontSize = 12.5.sp, lineHeight = 19.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(14.dp))
        Text("点这里再试一次", color = p.accentContent, fontSize = 12.5.sp, modifier = Modifier.clickable { onRetry() })
    }
}

@Composable
private fun Empty(message: String, bottomInset: Dp) {
    val p = LocalGlassPalette.current
    Column(
        Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = bottomInset),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(message, color = p.contentSecondary, fontSize = 13.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
    }
}
