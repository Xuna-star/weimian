package com.cleo.cleos.ui.favorites

import android.media.MediaPlayer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.data.*
import com.cleo.cleos.data.db.CallRecordingEntity
import com.cleo.cleos.glass.*
import com.cleo.cleos.ui.common.*
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * One call, read rather than heard: the same lines the chat's call card holds, laid out the way
 * 留下的对话 lays out a favourite — name over a bubble, my own on the right, the TA's on the
 * left — because a mumble in the recording is often better read than replayed.
 *
 * The sound is here too, one tap away in the top bar, so the reading and the hearing stay the
 * same call. The page is keyed by the recording, so it still opens when the conversation it came
 * from is gone; the lines then no longer exist and the page says so.
 */
@Composable
fun CallTranscriptScreen(recordingId: Long, onBack: () -> Unit, onChat: (Long) -> Unit) {
    val c = appContainer()
    val p = LocalGlassPalette.current
    val scope = rememberCoroutineScope()
    val settings by c.settings.settings.collectAsStateWithLifecycle(AppSettings())
    val entry by remember(recordingId) { c.callRecordings.observeOne(recordingId) }.collectAsStateWithLifecycle(null)
    val companions by remember { c.companions.all }.collectAsStateWithLifecycle(emptyList())
    val ta = companions.firstOrNull { it.id == entry?.companionId }
    val callId = entry?.callId ?: 0L
    val lines by remember(callId) {
        if (callId > 0) c.db.messages().observeCallLines(callId) else flowOf(emptyList())
    }.collectAsStateWithLifecycle(emptyList())

    // The recording's own sound, played from here: reading a line and hearing it are the same act.
    val player = remember { arrayOfNulls<MediaPlayer>(1) }
    var playing by remember { mutableStateOf(false) }
    fun stop() {
        player[0]?.let { runCatching { it.release() } }
        player[0] = null
        playing = false
    }
    fun play(file: String) {
        if (playing) return stop()
        try {
            val audio = MediaPlayer()
            player[0] = audio
            audio.setDataSource(c.callRecordings.file(file).path)
            audio.setOnPreparedListener { playing = true; it.start() }
            audio.setOnCompletionListener { stop() }
            audio.setOnErrorListener { _, _, _ -> stop(); true }
            audio.prepareAsync()
        } catch (_: Exception) {
            stop()
        }
    }
    DisposableEffect(Unit) { onDispose { stop() } }

    val mine = settings.userName.ifBlank { "我" }
    val theirs = entry?.name?.ifBlank { "TA" } ?: ta?.name?.ifBlank { "TA" } ?: "TA"
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + TopBarHeight
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    GlassPage(overlay = { page ->
        GlassTopBar(
            title = "留下的通话",
            backdrop = page,
            subtitle = entry?.let { "${Dates.chatStamp(it.startedAt)} · ${spokenLength(it.durationMs)}" },
            leading = { GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "返回", onBack, page) },
            trailing = {
                entry?.let { e ->
                    GlassIconButton(
                        if (playing) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                        if (playing) "停止播放" else "听这段录音",
                        { play(e.file) },
                        page,
                    )
                }
            },
        )
    }) {
        LazyColumn(
            Modifier.fillMaxSize().fadeUnderTopBar(top),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = top + 16.dp, bottom = bottom + 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (lines.isEmpty()) {
                item("empty") {
                    GlassSurface(Modifier.fillMaxWidth(), contentPadding = PaddingValues(24.dp)) {
                        Text(
                            if (entry == null) "这段录音已经不在了。" else "这场通话没有留下文字。声音还在，上面那个按钮可以听。",
                            color = p.contentSecondary, fontSize = 14.sp, lineHeight = 24.sp,
                        )
                    }
                }
            } else {
                item("date") {
                    Text(Dates.chatStamp(lines.first().createdAt), color = p.contentSecondary, fontSize = 12.sp)
                }
                items(lines, key = { it.id }) { line ->
                    val isMine = line.role == "user"
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start) {
                        if (settings.chatAvatars && !isMine) {
                            Avatar(ta?.avatar, ta?.avatarEmoji ?: avatarLetter(theirs, "TA"), 32.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Column(
                            Modifier.fillMaxWidth(0.78f),
                            horizontalAlignment = if (isMine) Alignment.End else Alignment.Start,
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(if (isMine) mine else theirs, color = p.contentSecondary, fontSize = 11.sp)
                            GlassSurface(
                                shape = GlassShape.Rounded(20.dp),
                                style = if (isMine) p.bubbleMine else p.bubble,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    StickerText.plain(line.content),
                                    color = if (isMine) p.mineContent else p.content,
                                    fontSize = 15.sp,
                                    lineHeight = 24.sp,
                                )
                            }
                        }
                        if (settings.chatAvatars && isMine) {
                            Spacer(Modifier.width(8.dp))
                            Avatar(UserAvatars.effective(settings, ta), avatarLetter(mine, "我"), 32.dp)
                        }
                    }
                }
                item("source") {
                    TextButton(onClick = {
                        val e = entry ?: return@TextButton
                        scope.launch {
                            c.settings.setCurrentCompanion(e.companionId)
                            c.opening.value = com.cleo.cleos.Opening.Chat(e.conversationId)
                            onChat(e.conversationId)
                        }
                    }, enabled = entry != null) { Text("回到对话", color = p.accentContent) }
                }
            }
        }
    }
}

private fun spokenLength(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(1)
    val m = s / 60
    return if (m > 0) "${m} 分 ${s % 60} 秒" else "${s} 秒"
}
