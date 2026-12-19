package com.cleo.cleos.ui.world

import com.cleo.cleos.ui.common.TabScrollColumn
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlin.math.abs
import coil3.compose.AsyncImage
import com.cleo.cleos.Opening
import com.cleo.cleos.data.MessageImage
import com.cleo.cleos.ui.chat.PhotoFanStack
import com.cleo.cleos.ai.ChatRepository
import com.cleo.cleos.data.MessageQuotes
import com.cleo.cleos.data.WorldAlbumData
import com.cleo.cleos.data.WorldAlbumConsent
import com.cleo.cleos.data.WorldReading
import com.cleo.cleos.data.db.*
import com.cleo.cleos.glass.*
import com.cleo.cleos.ui.common.GlassDialog
import com.cleo.cleos.ui.common.GlassMenu
import com.cleo.cleos.ui.common.GlassMenuRow
import com.cleo.cleos.ui.common.appContainer
import com.cleo.cleos.ui.common.fadeUnderTopBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.*
import java.time.format.DateTimeFormatter

@Composable
internal fun WorldAlbumPage(ta: CompanionEntity?, top: Dp, bottom: Dp, options: Boolean, onOptions: (Boolean) -> Unit, expanded: Long, onExpanded: (Long) -> Unit, navigation: WorldNavigationModel) {
    if (ta == null) return
    key(ta.id, ta.createdAt) {
        // The shelves come first: one album may hold several, and a picture belongs to one.
        // Plain values only, so nothing here depends on how a nullable state is saved.
        var open by rememberSaveable(ta.id, ta.createdAt) { mutableStateOf(false) }
        var albumId by rememberSaveable(ta.id, ta.createdAt) { mutableStateOf(WorldAlbumData.DEFAULT_ALBUM) }
        var albumName by rememberSaveable(ta.id, ta.createdAt) { mutableStateOf("") }
        if (!open) AlbumShelves(ta, top, bottom, navigation) { id, name -> albumId = id; albumName = name; open = true }
        else AlbumContents(ta, albumId, albumName, top, bottom, options, onOptions, expanded, onExpanded, navigation) { open = false }
    }
}

private fun albumDate(ts: Long): String = Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("M月d日 HH:mm"))

/**
 * The shelves of a TA's 共享相册, before any picture: a photo belongs to one shelf, and the
 * default shelf holds everything from before shelves existed. Picking one opens the photo
 * page; a shelf of the person's own can be renamed or removed, and removing it moves its
 * photos to the default shelf rather than deleting them.
 */
@Composable
private fun AlbumShelves(ta: CompanionEntity, top: Dp, bottom: Dp, navigation: WorldNavigationModel, onOpen: (Long, String) -> Unit) {
    val c = appContainer(); val p = LocalGlassPalette.current; val scope = rememberCoroutineScope()
    val revision = remember(ta.id, ta.createdAt) { c.worldAlbum.revision() }
    val shelfRows by remember(ta.id) { c.db.worldAlbum().observeAlbums(ta.id) }.collectAsStateWithLifecycle<List<WorldAlbumEntity>?>(null)
    val photoRows by remember(ta.id) { c.db.worldAlbum().observePhotos(ta.id) }.collectAsStateWithLifecycle<List<WorldAlbumPhotoEntity>?>(null)
    val shelves = shelfRows.orEmpty()
    val photos = photoRows.orEmpty()
    val name = ta.name.ifBlank { "TA" }
    val settings by c.settings.settings.collectAsStateWithLifecycle(null)
    // The default shelf has no row of its own, so its name is kept in the settings; until it
    // is renamed it is simply 默认相册.
    val defaultName = settings?.albumNames?.get(ta.id.toString()).orEmpty().ifBlank { "默认相册" }
    var creating by remember { mutableStateOf(false) }
    var typed by rememberSaveable { mutableStateOf("") }
    // The shelf being renamed: id 0 is the default shelf, which has no entity to hold on to.
    var renamingId by remember { mutableStateOf<Long?>(null) }
    var removing by remember { mutableStateOf<WorldAlbumEntity?>(null) }
    var notice by remember { mutableStateOf("") }
    val list = worldPageScroll(navigation, "album-shelves", ta.id, shelfRows != null && photoRows != null)
    Box(Modifier.fillMaxSize()) {
        TabScrollColumn(Modifier.fillMaxSize().fadeUnderTopBar(top, bottom = bottom - 10.dp), state = list,
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = top + 22.dp, bottom = bottom + 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item(key = "intro") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("共享相册", color = p.content, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    Text("你和$name 的照片分册放着。选一本进去看，也可以往里加照片。不同 TA 的相册互相看不到。",
                        color = p.contentSecondary, fontSize = 13.sp, lineHeight = 21.sp)
                    if (notice.isNotBlank()) Text(notice, color = p.contentSecondary, fontSize = 13.sp, lineHeight = 21.sp)
                }
            }
            item(key = "default") {
                ShelfCard(
                    title = defaultName,
                    count = photos.count { it.albumId == WorldAlbumData.DEFAULT_ALBUM },
                    cover = photos.firstOrNull { it.albumId == WorldAlbumData.DEFAULT_ALBUM }?.file,
                    hint = "以前的照片都在这里",
                    image = { c.images.file(it) },
                    onClick = { onOpen(WorldAlbumData.DEFAULT_ALBUM, defaultName) },
                    onRename = { typed = defaultName; renamingId = WorldAlbumData.DEFAULT_ALBUM },
                )
            }
            items(shelves, key = { "shelf:${it.id}" }) { shelf ->
                ShelfCard(
                    title = shelf.name,
                    count = photos.count { it.albumId == shelf.id },
                    cover = photos.firstOrNull { it.albumId == shelf.id }?.file,
                    image = { c.images.file(it) },
                    onClick = { onOpen(shelf.id, shelf.name) },
                    onRename = { typed = shelf.name; renamingId = shelf.id },
                    onRemove = { removing = shelf },
                )
            }
            item(key = "new") {
                TextButton(onClick = { typed = ""; creating = true }, enabled = shelves.size < WorldAlbumData.MAX_ALBUMS) {
                    Text(if (shelves.size >= WorldAlbumData.MAX_ALBUMS) "相册最多 ${WorldAlbumData.MAX_ALBUMS} 个" else "＋ 新建相册")
                }
            }
        }
    }
    if (creating) GlassDialog(
        onDismissRequest = { creating = false },
        title = "新建相册",
        confirmLabel = "建好",
        onConfirm = {
            val clean = WorldAlbumData.albumName(typed)
            if (clean == null) notice = "相册名要给一个，最多 ${WorldAlbumData.NAME_MAX} 字。"
            else {
                creating = false
                scope.launch {
                    try { c.worldAlbum.createAlbum(ta.id, ta.createdAt, revision, clean); notice = "已新建「$clean」。"; typed = "" }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { notice = e.message ?: "没能新建相册。" }
                }
            }
        },
    ) {
        NameField(typed) { typed = it.take(WorldAlbumData.NAME_MAX) }
    }
    renamingId?.let { id ->
        GlassDialog(
            onDismissRequest = { renamingId = null },
            title = "相册名字",
            confirmLabel = "保存",
            onConfirm = {
                val clean = WorldAlbumData.albumName(typed)
                if (clean == null) notice = "相册名要给一个，最多 ${WorldAlbumData.NAME_MAX} 字。"
                else {
                    renamingId = null
                    scope.launch {
                        try {
                            // The default shelf is album 0 and has no row: its name is a setting.
                            if (id == WorldAlbumData.DEFAULT_ALBUM) {
                                c.settings.update { st -> st.copy(albumNames = st.albumNames + (ta.id.toString() to clean)) }
                            } else {
                                c.worldAlbum.renameAlbum(ta.id, ta.createdAt, revision, id, clean)
                            }
                            notice = "相册改成了「$clean」。"
                        }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { notice = e.message ?: "没能改名。" }
                    }
                }
            },
        ) {
            NameField(typed) { typed = it.take(WorldAlbumData.NAME_MAX) }
        }
    }
    removing?.let { shelf ->
        GlassDialog(
            onDismissRequest = { removing = null },
            title = "删掉「${shelf.name}」？",
            confirmLabel = "删掉",
            danger = true,
            onConfirm = {
                removing = null
                scope.launch {
                    try { c.worldAlbum.removeAlbum(ta.id, ta.createdAt, revision, shelf.id); notice = "「${shelf.name}」删掉了，照片移到$defaultName。" }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { notice = e.message ?: "没能删掉相册。" }
                }
            },
        ) {
            Text("里面的照片会移到「$defaultName」，不会被删掉。", color = p.contentSecondary, fontSize = 14.sp, lineHeight = 21.sp)
        }
    }
}

/** One shelf as a row: its newest picture as the cover, its name, and how full it is. */
/** The one field both 新建 and 改名 ask for, so the two dialogs stay the same shape. */
@Composable
private fun NameField(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text("相册名字") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ShelfCard(title: String, count: Int, cover: String?, hint: String? = null,
    image: (String) -> Any, onClick: () -> Unit, onRename: (() -> Unit)? = null, onRemove: (() -> Unit)? = null) {
    val p = LocalGlassPalette.current
    var menu by remember { mutableStateOf(false) }
    GlassSurface(modifier = Modifier.fillMaxWidth().clickable(onClickLabel = "打开相册 $title", onClick = onClick),
        shape = GlassShape.Rounded(20.dp), contentPadding = PaddingValues(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(54.dp).clip(RoundedCornerShape(14.dp)).background(p.content.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
                if (cover != null) AsyncImage(model = image(cover), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Text("✧", color = p.contentSecondary, fontSize = 20.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = p.content, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (count == 0) (hint ?: "还空着") else if (hint != null) "$count 张 · $hint" else "$count 张",
                    color = p.contentSecondary, fontSize = 12.sp)
            }
            if (onRename != null || onRemove != null) {
                Box {
                    Text("⋯", color = p.contentSecondary, fontSize = 18.sp, modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClickLabel = "整理这个相册") { menu = true }
                        .padding(horizontal = 8.dp, vertical = 2.dp))
                    GlassMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        onRename?.let { rename -> GlassMenuRow("改名字") { menu = false; rename() } }
                        onRemove?.let { remove -> GlassMenuRow("删掉相册", danger = true) { menu = false; remove() } }
                    }
                }
                Spacer(Modifier.width(4.dp))
            }
            Text("›", color = p.contentSecondary, fontSize = 20.sp)
        }
    }
}

@Composable
private fun AlbumContents(ta: CompanionEntity, albumId: Long, albumName: String, top: Dp, bottom: Dp, options: Boolean, onOptions: (Boolean) -> Unit, expanded: Long, onExpanded: (Long) -> Unit, navigation: WorldNavigationModel, onBack: () -> Unit) {
    val c = appContainer(); val p = LocalGlassPalette.current; val scope = rememberCoroutineScope()
    val revision = remember(ta.id, ta.createdAt) { c.worldAlbum.revision() }
    val shelfName = albumName.ifBlank { "默认相册" }
    val photoRows by remember(ta.id, albumId) { c.db.worldAlbum().observePhotos(ta.id, albumId) }.collectAsStateWithLifecycle<List<WorldAlbumPhotoEntity>?>(null)
    val photos = photoRows.orEmpty()
    val schedule by remember(ta.id) { c.db.worldAlbum().observeSchedule(ta.id) }.collectAsStateWithLifecycle(null)
    val lookRows by remember(ta.id) { c.db.worldAlbum().observeLooks(ta.id) }.collectAsStateWithLifecycle<List<WorldAlbumLookEntity>?>(null)
    val looks = lookRows.orEmpty()
    val photoHistory = remember(photos, looks) { photos.associate { it.id to WorldAlbumConsent.history(it, looks) } }
    val unseenCount = photos.count { photoHistory[it.id].isNullOrEmpty() }
    val galleryState by c.worldAlbumGallery.state.collectAsStateWithLifecycle()
    val linked = galleryState.links.any { it.owner == ta.id && it.ownerCreatedAt == ta.createdAt && it.active }
    val state by remember(ta.id) { c.db.world().observeState(ta.id) }.collectAsStateWithLifecycle(null)
    val busy by c.world.busy.collectAsStateWithLifecycle()
    var importing by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<WorldAlbumPhotoEntity?>(null) }
    var removing by remember { mutableStateOf<WorldAlbumPhotoEntity?>(null) }
    var sending by remember { mutableStateOf<WorldAlbumPhotoEntity?>(null) }
    var viewing by remember { mutableStateOf<Long?>(null) }
    var caption by rememberSaveable { mutableStateOf("") }
    // Back from one shelf returns to the shelves; the full-screen viewer, when open, has its
    // own handler and takes the press first.
    BackHandler(enabled = viewing == null) { onBack() }
    fun replyTo(photo: WorldAlbumPhotoEntity, record: WorldAlbumLookEntity) {
        scope.launch {
            try {
                c.worldAlbum.permit(ta.id, ta.createdAt, revision) {
                    val album = c.db.worldAlbum()
                    val currentPhoto = checkNotNull(album.photo(photo.id))
                    val currentLook = album.look(record.id)
                    check(currentPhoto.companionId == ta.id && currentPhoto.sha256 == photo.sha256 && currentLook == record)
                    check(WorldAlbumConsent.history(currentPhoto, listOf(record)).isNotEmpty())
                    val quote = checkNotNull(MessageQuotes.fromAlbum(record))
                    val conversation = c.chat.resolveConversation(c.settings.currentConversation.first(), ta.id)
                    if (c.companions.current.first().id != ta.id) c.companions.select(ta.id)
                    c.settings.setCurrentConversation(conversation)
                    c.chat.albumReplyDraft.value = ChatRepository.AlbumReplyDraft(conversation, quote)
                    c.opening.value = Opening.Chat(conversation)
                }
                viewing = null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notice = "没能打开聊天，请重新打开相册再试。"
            }
        }
    }
    // Capture the owner and restore generation before opening the picker, not when it returns.
    var pickerTa by rememberSaveable { mutableStateOf(0L) }
    var pickerCreated by rememberSaveable { mutableStateOf(0L) }
    var pickerRevision by rememberSaveable { mutableStateOf(-1L) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null && pickerTa == ta.id && pickerCreated == ta.createdAt) {
            val owner = pickerTa; val incarnation = pickerCreated; val generation = pickerRevision
            scope.launch {
                importing = true
                try { c.worldAlbum.add(owner, incarnation, generation, uri, albumId = albumId); notice = if (schedule == null) "照片已添加，仅保存在这位 TA 的相册；还没有发给模型。" else "照片已添加，这位 TA 可在后续自主翻看机会选择它。" }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { notice = "照片未添加。相册可能已变化、已满，或文件无法读取；可以重新选择。" }
                finally { importing = false }
            }
        }
        pickerTa = 0L
    }
    val used = state?.takeIf { it.day == LocalDate.now().toEpochDay() }?.let { (it.attempts - if (it.token != null) 1 else 0).coerceAtLeast(0) } ?: 0
    val list = worldPageScroll(navigation, "album", ta.id, photoRows != null && lookRows != null)
    Box(Modifier.fillMaxSize()) {
        TabScrollColumn(Modifier.fillMaxSize().fadeUnderTopBar(top, bottom = bottom - 10.dp), state = list,
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = top + 22.dp, bottom = bottom + 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item(key = "intro") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Back to the shelves, not out of the album: this page is one of them.
                        Text("‹", color = p.contentSecondary, fontSize = 24.sp, modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClickLabel = "返回相册列表", onClick = onBack)
                            .padding(horizontal = 8.dp))
                        Text(shelfName, color = p.content, fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(if (schedule == null) "添加后先留在本机。点「让 TA 看」并确认后，才发送这一张照片和说明。" else "自主翻看已开启，也包括以后为这位 TA 新添加的照片；翻看时会发给当前模型。", color = p.contentSecondary, fontSize = 13.sp, lineHeight = 21.sp)
                    Text("${photos.size} / ${WorldAlbumData.MAX_PHOTOS} 张", color = p.contentSecondary, fontSize = 12.sp)
                    TextButton(onClick = {
                        pickerTa = ta.id; pickerCreated = ta.createdAt; pickerRevision = revision
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }, enabled = !importing && photos.size < WorldAlbumData.MAX_PHOTOS) { Text(if (importing) "正在保存照片…" else "选择一张照片") }
                    if (notice.isNotBlank()) Text(notice, color = p.contentSecondary, fontSize = 13.sp, lineHeight = 21.sp)
                }
            }
            if (photos.isNotEmpty()) item(key = "stack") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("给${ta.name.ifBlank { "TA" }}的照片", color = p.content, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                        Text("${photos.size} 张", color = p.contentSecondary, fontSize = 13.sp)
                    }
                    // The chat's own photo stack with a larger card: the front one upright, two
                    // folded away beside it, dragged sideways to walk the album.
                    PhotoFanStack(
                        photos = photos.map { MessageImage(it.file, it.width, it.height) },
                        startIndex = 0,
                        onOpen = { index -> photos.getOrNull(index)?.let { viewing = it.id } },
                    )
                    Text("左右拖动翻牌 · 点开看大图、说明和 TA 的感想", color = p.contentSecondary, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                }
            }
            item(key = "gallery") { AlbumGalleryPanel(ta, photos.size) }
            item(key = "arrangements") { WorldAlbumAutonomy(ta, revision, photos.isNotEmpty() || linked, unseenCount, state, options, onOptions, hasLinkedAlbum = linked) }
            if (photos.isEmpty()) item { Text("这本相册还空着。不同 TA 的照片分别选择，互相不会看到。", color = p.contentSecondary, fontSize = 15.sp, modifier = Modifier.padding(12.dp)) }
        }

        viewing?.let { id ->
            key(id) {
                val start = photos.indexOfFirst { it.id == id }.coerceAtLeast(0)
                if (photos.isNotEmpty()) AlbumViewer(
                    photos = photos, startIndex = start, history = photoHistory,
                    taName = ta.name.ifBlank { "TA" },
                    image = { file -> c.images.file(file) },
                    onClose = { viewing = null },
                    onLook = { sending = it },
                    onCaption = { editing = it; caption = it.caption },
                    onRemove = { removing = it },
                    onReply = { photo, record -> replyTo(photo, record) },
                ) else viewing = null
            }
        }
    }
    sending?.let { photo ->
        GlassDialog(
            onDismissRequest = { sending = null },
            title = "让${ta.name.ifBlank { "TA" }}看看这张？",
            confirmLabel = "发送这张照片",
            onConfirm = {
                sending = null
                scope.launch {
                    try { c.worldAlbum.look(ta.id, ta.createdAt, revision, photo) { c.world.startAlbum(ta.id, ta.createdAt, photo) } }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { notice = "相册已变化，请重新打开后再看。" }
                }
            },
        ) {
            Text("这一张照片、你写的说明、TA 的角色设定和它对同一张照片最近的少量感想会发送到 TA 当前配置的模型接口，需要支持看图。感想保存在相册，与阅读共用每天 ${WorldReading.DAILY} 次机会，今天已用 $used 次。失败或停止会退回。",
                color = p.contentSecondary, fontSize = 14.sp, lineHeight = 21.sp)
        }
    }
    editing?.let { photo ->
        GlassDialog(
            onDismissRequest = { editing = null },
            title = "照片说明",
            confirmLabel = "保存",
            onConfirm = {
                editing = null
                scope.launch {
                    try { c.worldAlbum.caption(ta.id, ta.createdAt, revision, photo, caption); notice = "说明已保存，未发送模型。" }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { notice = "说明未保存，请重新打开相册。" }
                }
            },
        ) {
            OutlinedTextField(caption, { caption = it.take(500) }, label = { Text("想告诉 TA 的事") }, minLines = 3,
                modifier = Modifier.fillMaxWidth())
        }
    }
    removing?.let { photo ->
        GlassDialog(
            onDismissRequest = { removing = null },
            title = "移除这张照片？",
            confirmLabel = "移除",
            danger = true,
            onConfirm = {
                removing = null; viewing = null
                scope.launch {
                    try { c.worldAlbum.remove(ta.id, ta.createdAt, revision, photo); notice = "已从这位 TA 的相册移除。" }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { notice = "相册已变化，请重新打开后操作。" }
                }
            },
        ) {
            Text("这位 TA 相册里的照片和相关感想会一起移除，正在进行的看图会停止。手机原照片保留。",
                color = p.contentSecondary, fontSize = 14.sp, lineHeight = 21.sp)
        }
    }
}

/** Full-screen album preview in a window of its own, so nothing of the page behind it shows —
 * not even the tab bar. The gestures match a picture message: swipe sideways for the next
 * photograph, pinch to zoom, pull down to close, and tap the picture to hide every piece of
 * chrome. Back returns to the album grid, never out of the album. */
@Composable
private fun AlbumViewer(
    photos: List<WorldAlbumPhotoEntity>,
    startIndex: Int,
    history: Map<Long, List<WorldAlbumLookEntity>>,
    taName: String,
    image: (String) -> Any,
    onClose: () -> Unit,
    onLook: (WorldAlbumPhotoEntity) -> Unit,
    onCaption: (WorldAlbumPhotoEntity) -> Unit,
    onRemove: (WorldAlbumPhotoEntity) -> Unit,
    onReply: (WorldAlbumPhotoEntity, WorldAlbumLookEntity) -> Unit,
) {
    val pager = rememberPagerState(initialPage = startIndex.coerceIn(0, photos.lastIndex)) { photos.size }
    var chrome by remember { mutableStateOf(true) }
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var pull by remember { mutableFloatStateOf(0f) }
    val closeAt = with(LocalDensity.current) { 110.dp.toPx() }
    val backdrop = 1f - (abs(pull) / (closeAt * 3f)).coerceIn(0f, 0.6f)
    LaunchedEffect(pager.currentPage) { scale = 1f; pan = Offset.Zero }
    LaunchedEffect(chrome, pager.currentPage) {
        if (chrome) { delay(1500); chrome = false }
    }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false),
    ) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = backdrop))
                .pointerInput(scale) {
                    if (scale > 1f) return@pointerInput
                    detectVerticalDragGestures(
                        onDragEnd = { if (abs(pull) > closeAt) onClose() else pull = 0f },
                        onDragCancel = { pull = 0f },
                    ) { _, delta -> pull += delta }
                },
        ) {
            HorizontalPager(
                state = pager, userScrollEnabled = scale <= 1f, beyondViewportPageCount = 1,
                modifier = Modifier.fillMaxSize().graphicsLayer { translationY = pull },
            ) { page ->
                val photo = photos[page]
                val records = history[photo.id].orEmpty()
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        var failed by remember(photo.file, photo.sha256) { mutableStateOf(false) }
                        if (!failed) AsyncImage(
                            model = image(photo.file), contentDescription = "给${taName}的相册照片，第${page + 1}张",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                                .pointerInput(photo.id) {
                                    detectTransformGestures { _, delta, factor, _ ->
                                        scale = (scale * factor).coerceIn(1f, 4f)
                                        pan = if (scale <= 1f) Offset.Zero else pan + delta
                                    }
                                }
                                .pointerInput(photo.id) {
                                    detectTapGestures(
                                        onTap = { chrome = !chrome },
                                        onDoubleTap = {
                                            if (scale > 1f) { scale = 1f; pan = Offset.Zero } else scale = 2.5f
                                        },
                                    )
                                }
                                .graphicsLayer { scaleX = scale; scaleY = scale; translationX = pan.x; translationY = pan.y },
                            onError = { failed = true },
                        ) else Text("照片暂时无法显示", color = Color.White.copy(alpha = 0.7f), fontSize = 14.sp)
                    }
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState())
                            .background(Color(0xFF0E0E12)).windowInsetsPadding(WindowInsets.navigationBars)
                            .padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 22.dp),
                        verticalArrangement = Arrangement.spacedBy(11.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("第 ${page + 1} / ${photos.size} 张 · ${albumDate(photo.createdAt)}", color = Color.White.copy(alpha = 0.62f), fontSize = 12.5.sp)
                            Text(if (records.isEmpty()) "TA 尚未看过" else "看过 ${records.size} 次", color = Color.White.copy(alpha = 0.62f), fontSize = 12.5.sp)
                        }
                        if (photo.caption.isNotBlank()) {
                            Text("你写的说明", color = Color.White.copy(alpha = 0.4f), fontSize = 11.5.sp)
                            SelectionContainer { Text(photo.caption, color = Color.White, fontSize = 15.sp, lineHeight = 23.sp) }
                        }
                        if (records.isEmpty()) {
                            Text("TA 看过后留下的感想会出现在这里。", color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp, lineHeight = 20.sp)
                        } else {
                            records.forEach { record ->
                                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text(albumDate(record.createdAt), color = Color.White.copy(alpha = 0.38f), fontSize = 11.sp)
                                    val thought = record.content.ifBlank { "" }
                                    val question = record.question
                                    if (thought.isNotBlank()) SelectionContainer { Text(thought, color = Color.White.copy(alpha = 0.94f), fontSize = 15.sp, lineHeight = 24.sp) }
                                    if (question.isNotBlank()) SelectionContainer { Text(question, color = Color.White.copy(alpha = 0.78f), fontSize = 14.5.sp, lineHeight = 23.sp) }
                                    if (thought.isBlank() && question.isBlank()) Text("看过了，没有留下感想。", color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp)
                                    if (thought.isNotBlank() || question.isNotBlank()) {
                                        TextButton(onClick = { onReply(photo, record) }, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp)) {
                                            Text("回复 TA", fontSize = 12.5.sp)
                                        }
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            TextButton(onClick = { onLook(photo) }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("让 TA 看", fontSize = 12.5.sp) }
                            TextButton(onClick = { onCaption(photo) }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("写说明", fontSize = 12.5.sp) }
                            TextButton(onClick = { onRemove(photo) }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("移除", color = Color(0xFFFF8A80), fontSize = 12.5.sp) }
                        }
                    }
                }
            }
            AnimatedVisibility(
                visible = chrome,
                enter = fadeIn(), exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Row(
                    Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars)
                        .padding(start = 12.dp, end = 12.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.38f)).clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) { Text("←", color = Color.White, fontSize = 17.sp) }
                    Spacer(Modifier.width(10.dp))
                    Column(
                        Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.34f))
                            .padding(horizontal = 15.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Text("共享相册", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text("${taName}向世界", color = Color.White.copy(alpha = 0.62f), fontSize = 10.5.sp)
                    }
                    Spacer(Modifier.weight(1f))
                    Text("${pager.currentPage + 1}/${photos.size}", color = Color.White.copy(alpha = 0.9f), fontSize = 13.sp)
                    Spacer(Modifier.width(10.dp))
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.38f)).clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) { Text("✕", color = Color.White, fontSize = 15.sp) }
                }
            }
        }
    }
}

@Composable
internal fun AlbumCard(content: @Composable ColumnScope.() -> Unit) {
    GlassSurface(Modifier.fillMaxWidth(), shape = GlassShape.Rounded(28.dp), contentPadding = PaddingValues(22.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}
