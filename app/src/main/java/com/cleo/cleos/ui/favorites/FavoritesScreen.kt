package com.cleo.cleos.ui.favorites

import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.cleo.cleos.data.*
import com.cleo.cleos.data.db.CallRecordingEntity
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.data.db.FavoriteEntity
import com.cleo.cleos.glass.*
import com.cleo.cleos.ui.common.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import com.cleo.cleos.ui.common.AlertDialog

/**
 * The two shelves of 收藏: what was said in a chat, and how a call sounded. They share one
 * page and one top bar; the switch in the middle of that bar moves between them.
 */
private enum class Shelf(val label: String) {
    Words("消息"),
    Voices("通话"),
}

/**
 * 收藏 is one place with two halves. Before, the words lived here and the recordings were a
 * page reached from 细雨; both are the same thing kept to be returned to, so they sit side
 * by side now, each keeping its own scroll, search and open player while the other is away.
 */
@Composable
fun FavoritesScreen(
    onBack: () -> Unit,
    onOpen: (Long) -> Unit,
    onBackToChat: () -> Unit,
    onOpenCallText: (Long) -> Unit,
) {
    val c = appContainer()
    val scope = rememberCoroutineScope()
    val ta by c.companions.current.collectAsStateWithLifecycle(null)
    val settings by c.settings.settings.collectAsStateWithLifecycle(AppSettings())
    val snack = remember { SnackbarHostState() }
    var shelf by rememberSaveable { mutableStateOf(Shelf.Words) }
    val holder = rememberSaveableStateHolder()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    // A file taken out long ago is of no use to anyone: cleared when the page is opened.
    LaunchedEffect(Unit) { runCatching { c.callRecordings.purge() } }

    GlassPage(overlay = { page ->
        ShelfTopBar(
            shelf = shelf,
            onShelf = { shelf = it },
            backdrop = page,
            onBack = onBack,
            autoRecord = settings.callRecording,
            onToggleAutoRecord = { scope.launch { c.settings.update { it.copy(callRecording = !it.callRecording) } } },
        )
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = bottom))
    }) {
        holder.SaveableStateProvider(shelf.name) {
            when (shelf) {
                Shelf.Words -> WordsPane(ta?.id, snack, onOpen)
                Shelf.Voices -> VoicesPane(snack, onBackToChat, onOpenCallText)
            }
        }
    }
}

/**
 * The top bar with a two-part switch in place of a title: the half that is open is filled,
 * the other one is only a word. The recording menu rides on the right, and only on 通话.
 */
@Composable
private fun ShelfTopBar(
    shelf: Shelf,
    onShelf: (Shelf) -> Unit,
    backdrop: Backdrop,
    onBack: () -> Unit,
    autoRecord: Boolean,
    onToggleAutoRecord: () -> Unit,
) {
    val p = LocalGlassPalette.current
    var menu by remember { mutableStateOf(false) }
    CompositionLocalProvider(LocalGlassChrome provides p.topBar) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().height(TopBarHeight).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "返回", onBack, backdrop)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                Row(
                    Modifier.liquidGlass(backdrop, p.topBarTitle, GlassShape.Capsule)
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                        .selectableGroup(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Shelf.entries.forEach { choice ->
                        val on = choice == shelf
                        Text(
                            choice.label,
                            color = if (on) p.content else p.contentSecondary,
                            fontSize = 15.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .then(if (on) Modifier.background(p.content.copy(alpha = 0.14f)) else Modifier)
                                .selectable(selected = on, role = Role.Tab, onClick = { if (!on) onShelf(choice) })
                                .padding(horizontal = 18.dp, vertical = 7.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.width(10.dp))
            if (shelf == Shelf.Voices) {
                Box {
                    GlassIconButton(Icons.Rounded.MoreVert, "更多", { menu = true }, backdrop)
                    GlassMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        GlassMenuRow(if (autoRecord) "自动录音：开" else "自动录音：关") {
                            menu = false
                            onToggleAutoRecord()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WordsPane(companionId: Long?, snack: SnackbarHostState, onOpen: (Long) -> Unit) {
    val c = appContainer()
    val p = LocalGlassPalette.current
    val scope = rememberCoroutineScope()
    val entries by remember(companionId) {
        companionId?.let { c.db.favorites().observeFor(it) } ?: flowOf(emptyList())
    }.collectAsStateWithLifecycle(emptyList())
    var query by rememberSaveable(companionId) { mutableStateOf("") }
    val shown = remember(entries, query) { entries.filter { FavoriteContent.matches(it, query) } }
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + TopBarHeight
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LazyColumn(Modifier.fillMaxSize().fadeUnderTopBar(top),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = top + 10.dp, bottom = bottom + 80.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item("search") {
            GlassSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "搜索原文和备注",
                description = "搜索收藏",
            )
        }
        if (shown.isEmpty()) item("empty") {
            GlassSurface(Modifier.fillMaxWidth(), contentPadding = PaddingValues(24.dp)) {
                Text(if (entries.isEmpty()) "还没有收藏。\n聊天里长按一句话，可以留下文字和语音；多选可以收起一段对话。"
                    else "没有找到，换个词试试。", color = p.contentSecondary, lineHeight = 24.sp)
            }
        }
        items(shown, key = { it.id }) { entry ->
            FavoriteCard(entry, onOpen = { onOpen(entry.id) }, onRemove = {
                scope.launch {
                    c.favorites.remove(entry.id)
                    if (snack.showSnackbar("已取消收藏", "撤销", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
                        c.favorites.undo(entry.id)
                    }
                }
            })
        }
    }
}

@Composable
private fun VoicesPane(snack: SnackbarHostState, onBackToChat: () -> Unit, onOpenText: (Long) -> Unit) {
    val c = appContainer()
    val p = LocalGlassPalette.current
    val scope = rememberCoroutineScope()
    val settings by c.settings.settings.collectAsStateWithLifecycle(AppSettings())
    val entries by remember { c.callRecordings.observe() }.collectAsStateWithLifecycle(emptyList())
    val companions by remember { c.companions.all }.collectAsStateWithLifecycle(emptyList())
    val byId = remember(companions) { companions.associateBy { it.id } }
    var askFor by remember { mutableStateOf<CallRecordingEntity?>(null) }

    val player = remember { arrayOfNulls<MediaPlayer>(1) }
    var playing by remember { mutableStateOf<Long?>(null) }
    var progress by remember { mutableStateOf(0f) }
    fun stop() {
        player[0]?.let { runCatching { it.release() } }
        player[0] = null
        playing = null
        progress = 0f
    }
    fun play(entry: CallRecordingEntity) {
        val same = playing == entry.id
        stop()
        if (same) return
        try {
            val audio = MediaPlayer()
            player[0] = audio
            audio.setDataSource(c.callRecordings.file(entry.file).path)
            audio.setOnPreparedListener {
                playing = entry.id
                progress = 0f
                it.start()
            }
            audio.setOnCompletionListener { stop() }
            audio.setOnErrorListener { _, _, _ ->
                stop()
                scope.launch { snack.showSnackbar("这段录音暂时播不了") }
                true
            }
            audio.prepareAsync()
        } catch (_: Exception) {
            stop()
            scope.launch { snack.showSnackbar("录音文件已丢失") }
        }
    }
    DisposableEffect(Unit) { onDispose { stop() } }
    LaunchedEffect(playing) {
        while (playing != null) {
            val audio = player[0]
            if (audio != null) {
                runCatching {
                    val total = audio.duration
                    if (total > 0) progress = (audio.currentPosition.toFloat() / total).coerceIn(0f, 1f)
                }
            }
            delay(150)
        }
    }

    val rows = remember(entries) { grouped(entries) }
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + TopBarHeight
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LazyColumn(
        Modifier.fillMaxSize().fadeUnderTopBar(top),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = top + 10.dp, bottom = bottom + 90.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (entries.isEmpty()) item("empty") {
            GlassSurface(Modifier.fillMaxWidth(), contentPadding = PaddingValues(24.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("还没有录音", color = p.content, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(
                        if (settings.callRecording) "和 TA 通电话时，声音会自己留下来，回到这里听。"
                        else "通话录音现在是关着的。点右上角的菜单打开，下次通话就会留下声音。",
                        color = p.contentSecondary, fontSize = 13.sp, lineHeight = 21.sp,
                    )
                }
            }
        }
        items(rows, key = { row -> when (row) { is Row.Day -> "d:${row.label}"; is Row.One -> "r:${row.entry.id}" } }) { row ->
            when (row) {
                is Row.Day -> Text(row.label, color = p.contentSecondary, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp, top = 6.dp))
                is Row.One -> {
                    val entry = row.entry
                    RecordingRow(
                        entry = entry,
                        ta = byId[entry.companionId],
                        playing = playing == entry.id,
                        progress = if (playing == entry.id) progress else 0f,
                        onPlay = { play(entry) },
                        onText = { onOpenText(entry.id) },
                        onChat = {
                            scope.launch {
                                try {
                                    c.settings.setCurrentCompanion(entry.companionId)
                                    c.opening.value = com.cleo.cleos.Opening.Chat(entry.conversationId)
                                    onBackToChat()
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    snack.showSnackbar("找不到这段对话了")
                                }
                            }
                        },
                        onRemove = { askFor = entry },
                    )
                }
            }
        }
    }

    askFor?.let { entry ->
        AlertDialog(
            onDismissRequest = { askFor = null },
            title = { Text("移出收藏夹？") },
            text = { Text("这段录音会从列表里拿掉，一周内还可以撤销；之后文件也一并删掉。") },
            confirmButton = {
                TextButton(onClick = {
                    askFor = null
                    if (playing == entry.id) stop()
                    scope.launch {
                        c.callRecordings.remove(entry.id)
                        val done = snack.showSnackbar("已移出收藏夹", "撤销", duration = SnackbarDuration.Long)
                        if (done == SnackbarResult.ActionPerformed) c.callRecordings.restore(entry.id)
                    }
                }) { Text("移出", color = p.error) }
            },
            dismissButton = { TextButton(onClick = { askFor = null }) { Text("留着") } },
        )
    }
}

@Composable
fun FavoritesHomeCard(companionId: Long, onOpen: () -> Unit) {
    val c = appContainer()
    val p = LocalGlassPalette.current
    val entries by remember(companionId) { c.db.favorites().observeFor(companionId) }.collectAsStateWithLifecycle(emptyList())
    val calls by remember { c.callRecordings.observe() }.collectAsStateWithLifecycle(emptyList())
    val words = entries.size
    val voices = calls.size
    GlassSurface(Modifier.fillMaxWidth().clickable(onClickLabel = "打开收藏", onClick = onOpen),
        shape = GlassShape.Rounded(24.dp), contentPadding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.BookmarkBorder, null, tint = p.contentSecondary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("收藏", color = p.content, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(
                    when {
                        words == 0 && voices == 0 -> "想留下的话和声音"
                        words > 0 && voices > 0 -> "消息 $words 段 · 通话 $voices 段"
                        words > 0 -> "留下了 $words 段消息"
                        else -> "留下了 $voices 段通话"
                    },
                    color = p.contentSecondary, fontSize = 12.sp,
                )
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = p.contentSecondary)
        }
    }
}

@Composable
private fun FavoriteCard(entry: FavoriteEntity, onOpen: () -> Unit, onRemove: () -> Unit) {
    val p = LocalGlassPalette.current
    val parts = remember(entry.parts) { FavoriteContent.decode(entry.parts) }
    var menu by remember { mutableStateOf(false) }
    GlassSurface(Modifier.fillMaxWidth().clickable(onClick = onOpen), shape = GlassShape.Rounded(24.dp), contentPadding = PaddingValues(18.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(parts.firstOrNull()?.let { Dates.chatStamp(it.at) }.orEmpty(), Modifier.weight(1f), color = p.contentSecondary, fontSize = 12.sp)
                Box {
                    IconButton(onClick = { menu = true }, modifier = Modifier.size(32.dp)) { Icon(Icons.Rounded.MoreVert, "收藏选项", tint = p.contentSecondary) }
                    GlassMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        GlassMenuRow("取消收藏") { menu = false; onRemove() }
                    }
                }
            }
            for (part in parts.take(3)) {
                if (part.gapBefore) Text("···", color = p.contentSecondary)
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(part.name, color = p.accentContent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text(preview(part), color = p.content, fontSize = 15.sp, lineHeight = 23.sp, maxLines = if (parts.size == 1) 5 else 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (parts.size > 1 || parts.any { it.audio != null }) {
                Text("共 ${parts.size} 条" + if (parts.any { it.audio != null }) " · 含语音" else "", color = p.contentSecondary, fontSize = 12.sp)
            }
            if (entry.note.isNotBlank()) Text(entry.note, color = p.contentSecondary, fontSize = 13.sp, lineHeight = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun preview(part: FavoritePart): String = buildString {
    part.audio?.let { append("语音 · ${(it.ms / 1000).coerceAtLeast(1)} 秒  ") }
    if (part.images.isNotEmpty()) append("[图片] ")
    append(StickerText.plain(part.text))
}

@Composable
fun FavoriteScreen(id: Long, onBack: () -> Unit, onFound: () -> Unit, onImage: (String) -> Unit) {
    val c = appContainer()
    val p = LocalGlassPalette.current
    val scope = rememberCoroutineScope()
    val entry by remember(id) { c.db.favorites().observe(id) }.collectAsStateWithLifecycle(null)
    val settings by c.settings.settings.collectAsStateWithLifecycle(AppSettings())
    val companions by remember { c.companions.all }.collectAsStateWithLifecycle(emptyList())
    val ta=companions.firstOrNull { it.id==entry?.companionId }
    val parts = remember(entry?.parts) { entry?.let { FavoriteContent.decode(it.parts) }.orEmpty() }
    var editing by rememberSaveable { mutableStateOf(false) }
    var note by rememberSaveable { mutableStateOf("") }
    val snack = remember { SnackbarHostState() }
    val player = remember { arrayOfNulls<MediaPlayer>(1) }
    var playing by remember { mutableStateOf<String?>(null) }
    fun stop() { player[0]?.release(); player[0] = null; playing = null }
    LifecycleResumeEffect(id) { onPauseOrDispose { stop() } }
    fun play(file: String) {
        val same = playing == file
        stop()
        if (same) return
        try {
            val audio = MediaPlayer()
            player[0] = audio
            audio.setDataSource(c.images.file(file).path)
            audio.setOnPreparedListener { playing = file; it.start() }
            audio.setOnCompletionListener { stop() }
            audio.setOnErrorListener { _, _, _ -> stop(); scope.launch { snack.showSnackbar("这段声音暂时播不了") }; true }
            audio.prepareAsync()
        } catch (_: Exception) { stop(); scope.launch { snack.showSnackbar("声音文件已丢失，暂时播不了") } }
    }
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + TopBarHeight
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    GlassPage(overlay = { page ->
        GlassTopBar("留下的对话", page,
            leading = { GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "返回", onBack, page) },
            trailing = { TextButton(onClick = { note = entry?.note.orEmpty(); editing = true }, enabled = entry != null) { Text("备注", color = p.content) } })
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = bottom))
    }) {
        LazyColumn(Modifier.fillMaxSize().fadeUnderTopBar(top),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = top + 16.dp, bottom = bottom + 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item("date") {
                Text(parts.firstOrNull()?.let { Dates.chatStamp(it.at) }.orEmpty(), color = p.contentSecondary, fontSize = 12.sp)
            }
            items(parts, key = { it.messageId }) { part ->
                Column {
                    if (part.gapBefore) Text("···", Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp), color = p.contentSecondary)
                    val mine = part.role == "user"
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                        if (settings.chatAvatars && !mine) {
                            Avatar(ta?.avatar, ta?.avatarEmoji ?: avatarLetter(part.name, "TA"), 32.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Column(Modifier.fillMaxWidth(0.78f), horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
                            verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(part.name, color = p.contentSecondary, fontSize = 11.sp)
                            GlassSurface(shape = GlassShape.Rounded(20.dp), style = if (mine) p.bubbleMine else p.bubble,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    part.audio?.let { audio ->
                                        Row(Modifier.fillMaxWidth().clickable(onClickLabel = "播放收藏语音") { play(audio.file) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Icon(if (playing == audio.file) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                                if (playing == audio.file) "停止" else "播放", tint = if (mine) p.mineContent else p.content)
                                            Text("${(audio.ms / 1000).coerceAtLeast(1)} 秒", color = if (mine) p.mineContent else p.content)
                                        }
                                    }
                                    part.images.forEach { pic ->
                                        AsyncImage(c.images.file(pic.file), "收藏的图片", contentScale = ContentScale.Fit,
                                            modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp).clip(RoundedCornerShape(12.dp)).clickable { onImage(pic.file) })
                                    }
                                    if (part.text.isNotBlank()) Text(StickerText.plain(part.text), color = if (mine) p.mineContent else p.content, fontSize = 15.sp, lineHeight = 24.sp)
                                }
                            }
                        }
                        if (settings.chatAvatars && mine) {
                            Spacer(Modifier.width(8.dp))
                            Avatar(com.cleo.cleos.data.UserAvatars.effective(settings,ta), avatarLetter(part.name, "我"), 32.dp)
                        }
                    }
                }
            }
            entry?.let { e ->
                item("note") {
                    GlassSurface(Modifier.fillMaxWidth().clickable { note = e.note; editing = true }, contentPadding = PaddingValues(18.dp)) {
                        Text(e.note.ifBlank { "写一句备注，记下为什么想留下它" }, color = p.contentSecondary, fontSize = 14.sp, lineHeight = 22.sp)
                    }
                }
                item("source") {
                    TextButton(onClick = {
                        scope.launch {
                            val conversation = c.db.conversations().get(e.conversationId)
                            val source = if (conversation?.companionId == e.companionId) parts.firstNotNullOfOrNull { part ->
                                c.db.messages().get(part.messageId)?.takeIf { it.conversationId == e.conversationId && it.createdAt == part.at }
                            } else null
                            if (source == null) snack.showSnackbar("原对话已不存在，收藏仍然留在这里") else {
                                c.settings.setCurrentCompanion(e.companionId)
                                c.chat.show(source)
                                c.opening.value = com.cleo.cleos.Opening.Chat(source.conversationId)
                                onFound()
                            }
                        }
                    }) { Text("回到原对话", color = p.accentContent) }
                }
            }
        }
    }
    if (editing) AlertDialog(onDismissRequest = { editing = false }, title = { Text("写一句备注") },
        text = { OutlinedTextField(note, { note = it }, minLines = 3, maxLines = 6, placeholder = { Text("为什么想留下这段对话") }) },
        confirmButton = { TextButton(onClick = {
            c.appScope.launch { c.favorites.note(id, note) }
            editing = false
        }) { Text("保存") } }, dismissButton = { TextButton(onClick = { editing = false }) { Text("取消") } })
}

@Composable
private fun RecordingRow(
    entry: CallRecordingEntity,
    ta: CompanionEntity?,
    playing: Boolean,
    progress: Float,
    onPlay: () -> Unit,
    onText: () -> Unit,
    onChat: () -> Unit,
    onRemove: () -> Unit,
) {
    val p = LocalGlassPalette.current
    val c = appContainer()
    var menu by remember { mutableStateOf(false) }
    // The call's lines, written down while it went on: two of them are shown under the length,
    // so a recording can be known by its words before it is played.
    val lines by remember(entry.callId) {
        if (entry.callId > 0) c.db.messages().observeCallLines(entry.callId) else flowOf(emptyList())
    }.collectAsStateWithLifecycle(emptyList())
    val gist = remember(lines, entry.name) {
        lines.joinToString(" ") { line ->
            (if (line.role == "user") "我" else entry.name.ifBlank { "TA" }) + "：" + StickerText.plain(line.content)
        }
    }
    GlassSurface(
        Modifier.fillMaxWidth().clickable(onClickLabel = if (playing) "停止播放" else "播放录音", onClick = onPlay),
        shape = GlassShape.Rounded(20.dp),
    ) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(ta?.avatar, avatarLetter(entry.name, "TA"), 42.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(entry.name.ifBlank { "TA" }, color = p.content, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${Dates.chatStamp(entry.startedAt)} · ${length(entry.durationMs)}", color = p.contentSecondary, fontSize = 12.sp)
                    if (gist.isNotBlank()) {
                        Text(
                            gist,
                            color = p.contentSecondary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clickable(onClickLabel = "看通话文字", onClick = onText)
                                .padding(top = 2.dp),
                        )
                    }
                }
                IconButton(onClick = onPlay) {
                    Icon(
                        if (playing) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                        if (playing) "停止" else "播放",
                        tint = p.content,
                    )
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "录音选项", tint = p.contentSecondary) }
                    GlassMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        if (gist.isNotBlank()) GlassMenuRow("看通话文字") { menu = false; onText() }
                        GlassMenuRow("回到对话") { menu = false; onChat() }
                        GlassMenuRow("移出收藏夹", danger = true) { menu = false; onRemove() }
                    }
                }
            }
            // How far along, drawn along the bottom edge of the glass.
            if (playing) {
                Box(Modifier.fillMaxWidth().height(2.dp).padding(horizontal = 14.dp)) {
                    Box(
                        Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight()
                            .clip(RoundedCornerShape(1.dp))
                            .background(p.accentContent),
                    )
                }
            }
        }
    }
}

/** The list as it is shown: a day's name, then that day's recordings. */
private sealed interface Row {
    data class Day(val label: String) : Row
    data class One(val entry: CallRecordingEntity) : Row
}

private fun grouped(entries: List<CallRecordingEntity>): List<Row> {
    val out = ArrayList<Row>(entries.size + 4)
    var day: java.time.LocalDate? = null
    for (entry in entries) {
        val d = Dates.dateOf(entry.startedAt)
        if (d != day) {
            out += Row.Day(label(entry.startedAt))
            day = d
        }
        out += Row.One(entry)
    }
    return out
}

private fun label(at: Long): String {
    val d = Dates.dateOf(at)
    val today = Dates.today()
    return when (d) {
        today -> "今天"
        today.minusDays(1) -> "昨天"
        else -> Dates.full(d)
    }
}

private fun length(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(1)
    val m = s / 60
    return if (m > 0) "${m} 分 ${s % 60} 秒" else "${s} 秒"
}
