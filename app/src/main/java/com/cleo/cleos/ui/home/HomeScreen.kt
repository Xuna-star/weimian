package com.cleo.cleos.ui.home

import com.cleo.cleos.ui.common.tabBarScroll
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.MailOutline
import androidx.compose.material.icons.rounded.MarkEmailUnread
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.AppContainer
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.data.db.LetterEntity
import com.cleo.cleos.data.db.TodoEntity
import com.cleo.cleos.ui.letters.Mailbox
import com.cleo.cleos.ui.letters.rememberNow
import com.cleo.cleos.glass.GlassIconButton
import com.cleo.cleos.ui.common.GlassDialog
import com.cleo.cleos.ui.common.GlassMenu
import com.cleo.cleos.ui.common.GlassMenuRow
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.Avatar
import com.cleo.cleos.ui.common.Dates
import com.cleo.cleos.ui.common.GlassPage
import com.cleo.cleos.ui.common.GlassTopBar
import com.cleo.cleos.ui.common.TopBarHeight
import com.cleo.cleos.ui.common.appContainer
import com.cleo.cleos.ui.common.avatarLetter
import com.cleo.cleos.ui.common.circularPressFeedback
import com.cleo.cleos.ui.common.fadeUnderTopBar
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

private enum class Who { Me, MeForTa, Ai }
private data class AvatarRequest(val who: Who,val taId: Long,val createdAt: Long,val previous: String?)
private fun avatarRequest(who: Who,ta: CompanionEntity,default: String?) = AvatarRequest(who,ta.id,ta.createdAt,
    when(who) { Who.Me -> default; Who.MeForTa -> ta.userAvatar; Who.Ai -> ta.avatar })

/**
 * The person and the TA being talked to: their pictures and names, and how long they have
 * known each other. A row at the top switches between TAs and adds one. The wording stays
 * out of saying what they are to each other; the app doesn't decide that.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeTab(bottomInset: Dp, onOpenSettings: () -> Unit, onOpenLetters: () -> Unit, onOpenFavorites: () -> Unit, onOpenTodos: () -> Unit = {}) {
    val c = appContainer()
    val palette = LocalGlassPalette.current
    val scope = rememberCoroutineScope()
    val settings by c.settings.settings.collectAsStateWithLifecycle(null)
    val companions by remember { c.companions.all }.collectAsStateWithLifecycle(emptyList())
    val current by remember { c.companions.current }.collectAsStateWithLifecycle(null)
    val taId = current?.id
    val firstSaid by remember(taId) { taId?.let { c.db.messages().observeFirstSaid(it) } ?: flowOf(null) }
        .collectAsStateWithLifecycle(null)
    val said by remember(taId) { taId?.let { c.db.messages().observeSaidCount(it) } ?: flowOf(0) }.collectAsStateWithLifecycle(0)
    val panel = c.sereinPanel
    val library by remember(panel) { panel.server }.collectAsStateWithLifecycle(null)
    val written by androidx.compose.runtime.key(library) {
        remember(panel, library) {
            kotlinx.coroutines.flow.flow<Int?> {
                emit(null)
                if (library?.let { it.enabled && it.url.isNotBlank() } == true) {
                    val count = try { panel.diaries().size }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (_: Exception) { null }
                    emit(count)
                }
            }
        }.collectAsStateWithLifecycle(null, minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
    }
    val done by remember { c.db.todos().observeDoneCount() }.collectAsStateWithLifecycle(0)
    val letters by remember(taId) { taId?.let { c.db.letters().observeFor(it) } ?: flowOf(emptyList()) }
        .collectAsStateWithLifecycle(emptyList())
    val now by rememberNow()
    val pageScroll = rememberScrollState()
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    var pickingFor by remember { mutableStateOf<AvatarRequest?>(null) }
    var cropping by remember { mutableStateOf<Pair<AvatarRequest, Uri>?>(null) }
    var avatarProblem by remember { mutableStateOf<String?>(null) }
    var menuFor by remember { mutableStateOf<Who?>(null) }
    var naming by remember { mutableStateOf<Who?>(null) }
    var dating by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val who = pickingFor
        pickingFor = null
        if (uri != null && who != null) cropping = who to uri
    }
    fun pick(who: Who,ta: CompanionEntity,default: String?) {
        pickingFor = avatarRequest(who,ta,default)
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    fun saveAvatar(request: AvatarRequest,file: String?) {
        c.appScope.launch {
            try { setAvatar(c,request,file) }
            catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(e:Exception){ c.companions.discardAvatar(file); avatarProblem=e.message ?: "头像没能保存，请重新选择" }
        }
    }

    GlassPage(
        overlay = { page ->
            GlassTopBar(
                title = "主页",
                backdrop = page,
                trailing = { GlassIconButton(Icons.Rounded.Settings, "设置", onOpenSettings, page) },
            )
        },
    ) {
        val s = settings ?: return@GlassPage
        val ta = current ?: return@GlassPage
        val me = s.userName.trim().ifEmpty { "我" }
        val ai = ta.name.trim().ifEmpty { "TA" }
        val since = ta.knownSince?.let(LocalDate::ofEpochDay) ?: firstSaid?.let(Dates::dateOf)
        Column(
            Modifier
                .fillMaxSize()
                .fadeUnderTopBar(statusTop + TopBarHeight, bottom = bottomInset - 10.dp)
                .tabBarScroll(pageScroll)
                .verticalScroll(pageScroll)
                .padding(start = 14.dp, end = 14.dp, top = statusTop + TopBarHeight + 8.dp, bottom = bottomInset + 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            TaRow(
                tas = companions,
                currentId = ta.id,
                onSelect = { id -> scope.launch { c.companions.select(id) } },
                // A new TA opens straight into their settings, to be named and given a model.
                onAdd = {
                    scope.launch {
                        c.companions.add()
                        onOpenSettings()
                    }
                },
            )

            GlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = GlassShape.Rounded(28.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 28.dp),
            ) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    // Couple avatars are one picture cut in two, and the halves only line up
                    // one way round: the ornament between them swaps the two sides, per TA.
                    val swapped = ta.id.toString() in s.avatarSwapped
                    val swap: () -> Unit = {
                        val key = ta.id.toString()
                        scope.launch {
                            c.settings.update { st ->
                                st.copy(avatarSwapped = if (key in st.avatarSwapped) st.avatarSwapped - key else st.avatarSwapped + key)
                            }
                        }
                    }
                    val meBlock: @Composable () -> Unit = {
                        Person(
                            file = com.cleo.cleos.data.UserAvatars.effective(s,ta),
                            name = me,
                            letter = avatarLetter(s.userName, "我"),
                            label = if (ta.userAvatar!=null) "我 · 专属头像" else "我 · 默认头像",
                            menuOpen = menuFor == Who.Me,
                            onAvatar = { menuFor = Who.Me },
                            onName = { naming = Who.Me },
                            onChange = { menuFor = null; pick(Who.MeForTa,ta,s.userAvatar) },
                            onReset = { menuFor = null; saveAvatar(avatarRequest(Who.MeForTa,ta,s.userAvatar),null) },
                            onMenuDismiss = { menuFor = null },
                            changeLabel = "仅在这位 TA 这里更换",
                            resetLabel = "使用默认头像",
                            resetEnabled = ta.userAvatar!=null,
                            extraMenu = {
                                GlassMenuRow("更换默认头像") { menuFor=null;pick(Who.Me,ta,s.userAvatar) }
                                if(s.userAvatar!=null) GlassMenuRow("默认头像用回首字") {
                                    menuFor=null;saveAvatar(avatarRequest(Who.Me,ta,s.userAvatar),null)
                                }
                            },
                        )
                    }
                    val taBlock: @Composable () -> Unit = {
                        Person(
                            file = ta.avatar,
                            name = ai,
                            letter = ta.avatarEmoji ?: avatarLetter(ta.name, "TA"),
                            label = if (ta.name.isBlank()) null else "TA",
                            menuOpen = menuFor == Who.Ai,
                            onAvatar = { if (ta.avatar == null && ta.avatarEmoji == null) pick(Who.Ai,ta,s.userAvatar) else menuFor = Who.Ai },
                            onName = { naming = Who.Ai },
                            onChange = { menuFor = null; pick(Who.Ai,ta,s.userAvatar) },
                            onReset = { menuFor = null; saveAvatar(avatarRequest(Who.Ai,ta,s.userAvatar),null) },
                            onMenuDismiss = { menuFor = null },
                        )
                    }
                    Row(verticalAlignment = Alignment.Top) {
                        if (swapped) { taBlock(); Ornament(true, swap) } else { meBlock(); Ornament(false, swap) }
                        if (swapped) meBlock() else taBlock()
                    }
                    Spacer(Modifier.height(22.dp))
                    Column(
                        Modifier.clickable(interactionSource = null, indication = null) { dating = true },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            since?.let { "认识的第 ${Home.dayNumber(it, Dates.today())} 天" } ?: "还没开始聊",
                            color = palette.accentContent,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            (since?.let { "从 ${Dates.full(it)} 算起" } ?: "从第一句话算起") + " · 点这里改",
                            color = palette.contentSecondary,
                            fontSize = 12.sp,
                        )
                    }
                    Spacer(Modifier.height(20.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        Stat(said, "句话")
                        Stat(written, "篇日记")
                        Stat(done, "件做完的事")
                    }
                }
            }

            LetterCard(ai, letters, now, onOpenLetters)
            com.cleo.cleos.ui.favorites.FavoritesHomeCard(ta.id, onOpenFavorites)
            TodoEntryCard(onOpenTodos)
        }

        cropping?.let { (request, uri) ->
            AvatarCropDialog(
                uri = uri,
                onDismiss = { cropping = null },
                onCropped = { bitmap ->
                    cropping = null
                    c.appScope.launch {
                        var file: String? = null
                        try {
                            file = c.images.save(bitmap, prefix = "avatar-")
                            setAvatar(c, request, file)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            c.companions.discardAvatar(file)
                            avatarProblem = e.message ?: "头像没能保存，请重新选择"
                        }
                    }
                },
            )
        }

        avatarProblem?.let { problem -> GlassDialog(
            onDismissRequest = { avatarProblem = null },
            title = "头像未保存",
            message = problem,
            confirmLabel = "知道了",
            dismissLabel = null,
            onConfirm = { avatarProblem = null },
        ) }

        naming?.let { who ->
            NameDialog(
                title = if (who == Who.Me) "你的名字" else "TA 的名字",
                initial = if (who == Who.Me) s.userName else ta.name,
                onDismiss = { naming = null },
                onSave = { name ->
                    naming = null
                    c.appScope.launch {
                        if (who == Who.Me) c.settings.update { it.copy(userName = name) } else c.companions.update(ta.id) { it.copy(name = name) }
                    }
                },
            )
        }

        if (dating) {
            val today = Dates.today()
            val state = rememberDatePickerState(
                initialSelectedDateMillis = (since ?: today).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
                selectableDates = object : SelectableDates {
                    override fun isSelectableDate(utcTimeMillis: Long) =
                        !Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate().isAfter(today)
                },
            )
            DatePickerDialog(
                onDismissRequest = { dating = false },
                confirmButton = {
                    TextButton(onClick = {
                        dating = false
                        state.selectedDateMillis?.let { millis ->
                            val day = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()
                            c.appScope.launch { c.companions.update(ta.id) { it.copy(knownSince = day) } }
                        }
                    }) { Text("确定") }
                },
                dismissButton = {
                    Row {
                        if (ta.knownSince != null) {
                            TextButton(onClick = {
                                dating = false
                                c.appScope.launch { c.companions.update(ta.id) { it.copy(knownSince = null) } }
                            }) { Text("按第一句话算") }
                        }
                        TextButton(onClick = { dating = false }) { Text("取消") }
                    }
                },
            ) { DatePicker(state) }
        }
    }
}

/** The mailbox with this TA: what is new in it, in one line. */
@Composable
private fun LetterCard(ai: String, letters: List<LetterEntity>, now: Long, onOpen: () -> Unit) {
    val palette = LocalGlassPalette.current
    val unread = Mailbox.unread(letters, now)
    val shown = Mailbox.shown(letters, now)
    val line = when {
        unread > 0 -> if (unread == 1) "${ai}给你写了一封信" else "${ai}给你写了 $unread 封信"
        Mailbox.replyOnTheWay(letters, now) -> "你的信寄出了，回信在路上"
        shown.isEmpty() -> "还没有信。写一封给$ai？"
        else -> "${shown.size} 封信"
    }
    GlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "打开信箱", onClick = onOpen),
        shape = GlassShape.Rounded(24.dp),
        contentPadding = PaddingValues(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (unread > 0) Icons.Rounded.MarkEmailUnread else Icons.Rounded.MailOutline,
                contentDescription = null,
                tint = if (unread > 0) palette.accentContent else palette.contentSecondary,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("信", color = palette.content, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(line, color = if (unread > 0) palette.accentContent else palette.contentSecondary, fontSize = 12.sp)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = palette.contentSecondary)
        }
    }
}

/** Every TA, the current one ringed; the last circle adds one. */
@Composable
private fun TaRow(tas: List<CompanionEntity>, currentId: Long, onSelect: (Long) -> Unit, onAdd: () -> Unit) {
    val palette = LocalGlassPalette.current
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = GlassShape.Rounded(24.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
    ) {
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            tas.forEach { t ->
                val here = t.id == currentId
                val interaction = remember(t.id) { MutableInteractionSource() }
                Column(
                    Modifier
                        .width(58.dp)
                        .clickable(interactionSource = interaction, indication = null,
                            onClickLabel = "和${t.name.ifBlank { "TA" }}聊", onClick = { onSelect(t.id) }),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier
                            .size(54.dp)
                            .circularPressFeedback(interaction)
                            .then(if (here) Modifier.border(2.dp, palette.accent, CircleShape) else Modifier)
                            .padding(4.dp),
                    ) {
                        Avatar(t.avatar, t.avatarEmoji ?: avatarLetter(t.name, "TA"), 46.dp)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        t.name.ifBlank { "TA" },
                        color = if (here) palette.accentContent else palette.contentSecondary,
                        fontSize = 12.sp,
                        fontWeight = if (here) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val addInteraction = remember { MutableInteractionSource() }
            Column(
                Modifier
                    .width(58.dp)
                    .clickable(interactionSource = addInteraction, indication = null, onClick = onAdd),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .size(54.dp)
                        .circularPressFeedback(addInteraction)
                        .padding(4.dp)
                        .background(palette.content.copy(alpha = 0.08f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "添加一个 TA", tint = palette.contentSecondary)
                }
                Spacer(Modifier.height(4.dp))
                Text("添加", color = palette.contentSecondary, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun Person(
    file: String?,
    name: String,
    letter: String,
    label: String?,
    menuOpen: Boolean,
    onAvatar: () -> Unit,
    onName: () -> Unit,
    onChange: () -> Unit,
    onReset: () -> Unit,
    onMenuDismiss: () -> Unit,
    changeLabel: String = "换一张",
    resetLabel: String = "用回默认",
    resetEnabled: Boolean = true,
    extraMenu: @Composable () -> Unit = {},
) {
    val palette = LocalGlassPalette.current
    Column(Modifier.width(112.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            Avatar(
                file,
                letter,
                96.dp,
                Modifier
                    .clickable(onClickLabel = "换头像", onClick = onAvatar)
                    .semantics { contentDescription = "${name}的头像" },
            )
            GlassMenu(expanded = menuOpen, onDismissRequest = onMenuDismiss) {
                GlassMenuRow(changeLabel, onClick = onChange)
                GlassMenuRow(resetLabel, enabled = resetEnabled, onClick = onReset)
                extraMenu()
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            name,
            color = palette.content,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clickable(onClickLabel = "改名字", onClick = onName),
        )
        if (label != null) Text(label, color = palette.contentSecondary, fontSize = 12.sp)
    }
}

@Composable
private fun Stat(count: Int?, unit: String) {
    val palette = LocalGlassPalette.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(count?.let { "%,d".format(it) } ?: "—", color = palette.content, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Text(unit, color = palette.contentSecondary, fontSize = 12.sp)
    }
}

/**
 * The todo list as a way in, not as the list itself: one line of how much is left, and the
 * page behind it (日历、打勾、改日期、专注) is where the work is done. It was all here first,
 * which made the home page long to scroll past.
 */
@Composable
private fun TodoEntryCard(onOpen: () -> Unit) {
    val c = appContainer()
    val p = LocalGlassPalette.current
    val all by remember { c.db.todos().observeAll() }.collectAsStateWithLifecycle(emptyList())
    val today = Dates.today()
    val open = remember(all) { all.count { !it.done } }
    val overdue = remember(all, today) {
        all.count { !it.done && it.dueDay != null && it.dueDay < today.toEpochDay() }
    }
    GlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "打开待办", onClick = onOpen),
        shape = GlassShape.Rounded(24.dp),
        contentPadding = PaddingValues(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(com.cleo.cleos.ui.icons.MemoryIcons.NotebookPen, null, tint = p.contentSecondary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("待办", color = p.content, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(
                    when {
                        open == 0 -> "都做完啦"
                        overdue > 0 -> "还有 $open 件没做 · $overdue 件过期"
                        else -> "还有 $open 件没做"
                    },
                    color = if (overdue > 0) p.error else p.contentSecondary,
                    fontSize = 12.sp,
                )
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = p.contentSecondary)
        }
    }
}

/**
 * The mark between the two avatars is the switch itself: tap ✧ and the two sides trade places,
 * so 情头 line up. No extra arrow — the mark alone, sitting at the height of the avatars.
 */
@Composable
private fun Ornament(swapped: Boolean, onSwap: () -> Unit) {
    val palette = LocalGlassPalette.current
    Box(
        Modifier
            .padding(horizontal = 2.dp, vertical = 32.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClickLabel = "互换两人的头像位置", onClick = onSwap)
            .semantics {
                contentDescription = if (swapped) "两人的头像已左右互换，点一下换回去" else "互换两人的头像位置，点一下左右对调"
            }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text("✧", color = palette.accentContent, fontSize = 22.sp)
    }
}

@Composable
private fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    GlassDialog(
        onDismissRequest = onDismiss,
        title = title,
        confirmLabel = "好",
        onConfirm = { onSave(text.trim()) },
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { if (it.length <= 24) text = it },
            singleLine = true,
            placeholder = { Text("可以不写") },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Apply to the captured owner, never whichever TA happens to be selected after a picker. */
private suspend fun setAvatar(c: AppContainer, request: AvatarRequest, file: String?) {
    when(request.who) {
        Who.Ai -> c.companions.setAvatar(request.taId,file,emoji=null,expectedCreatedAt=request.createdAt)
        Who.Me -> c.companions.setDefaultUserAvatar(request.previous,file)
        Who.MeForTa -> c.companions.setUserAvatar(com.cleo.cleos.data.UserAvatars.Target(request.taId,request.createdAt,request.previous),file)
    }
}

/** Plain arithmetic for the home page, kept apart for testing. */
internal object Home {
    /** The day they met is day 1. */
    fun dayNumber(since: LocalDate, today: LocalDate): Long = ChronoUnit.DAYS.between(since, today).coerceAtLeast(0) + 1
}
