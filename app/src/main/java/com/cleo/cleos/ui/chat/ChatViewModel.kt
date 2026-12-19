package com.cleo.cleos.ui.chat

import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cleo.cleos.AppContainer
import com.cleo.cleos.ai.ChatRepository
import com.cleo.cleos.ai.Recap
import com.cleo.cleos.ai.Recaps
import com.cleo.cleos.data.MessageAudio
import com.cleo.cleos.ai.Prompt
import com.cleo.cleos.ai.Speech
import com.cleo.cleos.ai.StreamingReply
import com.cleo.cleos.data.MessageImage
import com.cleo.cleos.data.MessageQuote
import com.cleo.cleos.data.MessageQuotes
import com.cleo.cleos.data.Pats
import com.cleo.cleos.data.PickedSticker
import com.cleo.cleos.data.PickedImageTooLarge
import com.cleo.cleos.data.ResumeLine
import com.cleo.cleos.data.StickerException
import com.cleo.cleos.data.UserThought
import com.cleo.cleos.data.UserThoughts
import com.cleo.cleos.data.db.MessageEntity
import com.cleo.cleos.data.db.StickerEntity
import java.io.FileNotFoundException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ChatUiState(
    val conversationId: Long? = null,
    val messages: List<MessageEntity> = emptyList(),
    val versions: List<com.cleo.cleos.data.db.ChatVersionEntity> = emptyList(),
    /** What to draw live below the stored messages; text already stored is blanked out. */
    val streaming: StreamingReply? = null,
    /** A reply is under way here (the stop button), including while its tools run. */
    val replying: Boolean = false,
    val hasApiKey: Boolean = true,
    /** The TA this conversation is with. */
    val companionId: Long = 0,
    val aiName: String = "",
    val userName: String = "",
    val aiAvatar: String? = null,
    val aiAvatarEmoji: String? = null,
    val userAvatar: String? = null,
    /** 头像框: a picture drawn around the TA's avatar, and around mine. */
    val aiFrame: String? = null,
    val userFrame: String? = null,
    val chatAvatars: Boolean = false,
    val avatarEachMessage: Boolean = false,
    /** How big the chat's text is (ChatType). */
    val chatTextSize: Int = ChatType.DEFAULT,
    /** 拍一拍 (Pats): the verb, what follows the TA's name, and whether the phone buzzes. */
    val patVerb: String = Pats.VERB,
    val patSuffix: String = "",
    val patBuzz: Boolean = true,
    val model: String = "",
    /** What the TA keeps of the messages no longer sent verbatim. */
    val recap: String? = null,
    /** The last message folded into [recap]: its time and id. */
    val recapUntil: Pair<Long, Long>? = null,
    /** 前情提要之前的部分是否被点开：打开后才会把这些消息查回来。 */
    val foldedShown: Boolean = false,
    /** 折进前情提要的有多少条；不打开也能说清，因为它只是数出来的。 */
    val foldedCount: Int = 0,
    /** Voice messages being turned into text. */
    val transcribing: Set<Long> = emptySet(),
    /** A transcription service is set up, so the microphone can be used. */
    val voiceReady: Boolean = false,
    /** The TA has a voice (TA 的声音), so it can talk on the phone. */
    val speechReady: Boolean = false,
    val loaded: Boolean = false,
)

/** A sticker in the naming dialog: a picture just picked, or one already in the collection. */
sealed interface StickerDraft {
    data class New(val picked: PickedSticker) : StickerDraft

    data class Edit(val sticker: StickerEntity) : StickerDraft
}

class ChatViewModel(private val c: AppContainer) : ViewModel() {
    private val conversationId = MutableStateFlow<Long?>(null)

    /**
     * 前情提要之前的那部分默认不查也不画（Operit 的做法）：打开会话只看分界之后，
     * 点「显示」才把更早的查回来。消息越多，省下的读取和排版越明显。
     */
    private val foldedShown = MutableStateFlow(false)

    init {
        // The conversation shown is always the current TA's: switching TA opens their latest.
        viewModelScope.launch {
            combine(c.settings.currentConversation, c.companions.current.map { it.id }.distinctUntilChanged()) { remembered, ta ->
                remembered to ta
            }.collect { (remembered, ta) ->
                val id = c.chat.resolveConversation(remembered, ta)
                if (id != remembered) c.settings.setCurrentConversation(id)
                // A quote belongs to the conversation it was picked in, and typing to the one it was typed in.
                conversationId.value?.takeIf { it != id }?.let {
                    quoting = null
                    foldedShown.value = false
                    c.chat.typing(it, false)
                }
                conversationId.value = id
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<ChatUiState> = conversationId.filterNotNull().flatMapLatest { id ->
        // 分界之后才查。null 表示不折（没有前情提要），或者人点了「显示」。
        val cut: Flow<Pair<Long, Long>?> =
            combine(c.db.conversations().observe(id), foldedShown) { conversation, shown ->
                val at = conversation?.recapUntilAt
                if (shown || at == null) null else at to (conversation.recapUntilId ?: Long.MAX_VALUE)
            }.distinctUntilChanged()
        val messagesHere = cut.flatMapLatest { until ->
            if (until == null) c.db.messages().observe(id)
            else c.db.messages().observeAfter(id, until.first, until.second)
        }
        // 条数是数出来的，不读正文：不打开也知道收进去了多少。
        val foldedHere = cut.flatMapLatest { until ->
            if (until == null) flowOf(0)
            else c.db.messages().observeFolded(id, until.first, until.second)
        }
        // The TA of the conversation on screen. Right after a switch that is still the
        // previous TA, until their latest conversation has been found.
        val here = combine(
            c.db.conversations().observe(id), c.companions.all, foldedHere, foldedShown,
        ) { conversation, list, folded, shown ->
            (list.firstOrNull { it.id == conversation?.companionId } ?: list.firstOrNull())
                ?.let { Here(conversation, it, folded, shown) }
        }.filterNotNull()
        combine(
            combine(messagesHere, c.db.chatVersions().observe(id)) { messages, versions -> messages to versions },
            combine(c.chat.streaming, c.chat.transcribing, c.chat.revising) { streaming, transcribing, revising ->
                Triple(streaming, transcribing, revising)
            },
            here,
            here.map { it.ta.apiBaseUrl }.distinctUntilChanged().flatMapLatest { c.secrets.hasKey(it) },
            c.settings.settings,
        ) { (messages, versions), (streaming, transcribing, revising), spot, hasKey, s ->
            val conversation = spot.conversation
            val ta = spot.ta
            val live = streaming[id]
            // Once the stored copy of the live text is in the list, the live one steps
            // aside: all of it when the reply is over, only the text while tools still run.
            val stored = live?.savedId != null && messages.any { it.id == live.savedId }
            ChatUiState(
                conversationId = id,
                messages = messages,
                versions = versions,
                streaming = when {
                    live == null -> null
                    stored && live.finished -> null
                    stored -> live.copy(text = "")
                    else -> live
                },
                replying = (live != null && !live.finished) || id in revising,
                hasApiKey = hasKey,
                companionId = ta.id,
                aiName = ta.name,
                userName = s.userName,
                aiAvatar = ta.avatar,
                aiAvatarEmoji = ta.avatarEmoji,
                userAvatar = com.cleo.cleos.data.UserAvatars.effective(s,ta),
                aiFrame = s.taAvatarFrames[ta.id.toString()],
                userFrame = s.userAvatarFrame,
                chatAvatars = s.chatAvatars,
                avatarEachMessage = s.avatarEachMessage,
                chatTextSize = s.chatTextSize,
                patVerb = s.patVerb,
                patSuffix = s.patSuffix,
                patBuzz = s.patBuzz,
                model = ta.apiModel,
                recap = conversation?.recap,
                recapUntil = conversation?.let { cv -> cv.recapUntilAt?.let { at -> at to (cv.recapUntilId ?: Long.MAX_VALUE) } },
                foldedShown = spot.shown,
                foldedCount = spot.folded,
                transcribing = transcribing,
                voiceReady = s.voiceBaseUrl.isNotBlank() && s.voiceModel.isNotBlank(),
                speechReady = Speech.ready(com.cleo.cleos.ai.TaVoices.effective(s, ta)),
                loaded = true,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChatUiState())

    /** 会话本身、它的 TA，以及前情提要折进了多少条、现在是否摊开。 */
    private data class Here(
        val conversation: com.cleo.cleos.data.db.ConversationEntity?,
        val ta: com.cleo.cleos.data.db.CompanionEntity,
        val folded: Int,
        val shown: Boolean,
    )

    /** 点「显示」把前情提要之前的消息查回来，点「收起」再放掉。 */
    fun showFolded(on: Boolean) {
        foldedShown.value = on
    }

    /** 手动总结：正在整理，按钮显示「整理中」并拦住重复点击。 */
    var summarizing by mutableStateOf(false)
        private set

    /** 手动总结的结果，界面弹一句就清掉（成功、没得总结、为什么没成）。 */
    var summaryNote by mutableStateOf<String?>(null)
        private set

    /** 现在就把说过的整理进前情提要，不等窗口装满。 */
    fun summarizeNow() {
        if (summarizing) return
        val id = conversationId.value ?: return
        summarizing = true
        viewModelScope.launch {
            val note = when (val r = c.recaps.summarizeNow(id)) {
                is Recaps.Summary.Folded -> "已经把 ${r.count} 条整理进前情提要"
                Recaps.Summary.NothingToFold -> "还不够，先聊几句再总结"
                is Recaps.Summary.Failed -> "没总结成：${r.why}"
            }
            summaryNote = note
            summarizing = false
        }
    }

    fun clearSummaryNote() {
        summaryNote = null
    }

    /** Pictures picked for the next message, already copied into the app's storage. */
    val attachments = mutableStateListOf<MessageImage>()
    var attaching by mutableStateOf(false)
        private set
    var attachmentProblem by mutableStateOf<String?>(null)
        private set

    fun attach(uris: List<Uri>) {
        if (uris.isEmpty() || attaching) return
        attachmentProblem = null
        attaching = true
        viewModelScope.launch {
            val remaining = (Prompt.MAX_SEND_IMAGES - attachments.size).coerceAtLeast(0)
            val problems = linkedSetOf<String>()
            if (uris.size > remaining) problems += "每条消息最多 ${Prompt.MAX_SEND_IMAGES} 张，超出的图片未添加"
            try {
                for (uri in uris.take(remaining)) {
                    try {
                        val image = c.images.import(uri, maxEdge = 2048, prefix = "chat-")
                        attachments += MessageImage(image.file, image.width, image.height)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        problems += when (e) {
                            is PickedImageTooLarge -> "图片尺寸过大，请先缩小再选择"
                            is ImageDecoder.DecodeException -> "图片无法解码，可以另存为 JPG 或 PNG 再试"
                            is FileNotFoundException, is SecurityException -> "读不到原图，请保存到手机后再选择"
                            else -> "有图片没能添加，请重新选择"
                        }
                    }
                }
                attachmentProblem = problems.joinToString("。").ifEmpty { null }
            } finally {
                attaching = false
            }
        }
    }

    fun dismissAttachmentProblem() { attachmentProblem = null }

    fun detach(image: MessageImage) {
        attachments.remove(image)
        c.appScope.launch { c.images.delete(listOf(image.file)) }
    }

    /** The message the next one answers, picked with 引用; shown above the input until it goes or is dropped. */
    var quoting by mutableStateOf<MessageQuote?>(null)
        private set

    fun quote(message: MessageEntity) {
        quoting = MessageQuotes.of(message)
    }

    internal fun acceptAlbumQuote(draft: ChatRepository.AlbumReplyDraft): Boolean {
        if (conversationId.value != draft.conversationId || !c.chat.albumReplyDraft.compareAndSet(draft, null)) return false
        quoting = draft.quote
        return true
    }

    fun unquote() {
        quoting = null
    }

    /** Whether something is being written in the input: the TA waits for it, a while. */
    fun typing(now: Boolean, processingMedia: Boolean = false) {
        conversationId.value?.let { c.chat.typing(it, now, processingMedia) }
    }

    /**
     * The person's own thinking for this message, written in the input sheet and cleared once
     * sent. It is not shown to anyone but them and the TA, which reads it as a note, not dialogue.
     */
    var thoughtDraft by mutableStateOf(UserThought())
        private set

    fun editThought(next: UserThought) { thoughtDraft = next }
    fun clearThought() { thoughtDraft = UserThought() }

    /**
     * A `/resume` just sent, waiting for which way it goes: a new window, or this conversation
     * entering one. Null when nothing is being decided. [onGateway] is whether the chat address
     * is the same host as the memory server: only then does the gateway see the command.
     */
    data class ResumeDraft(val line: ResumeLine, val onGateway: Boolean)

    var resumeDraft by mutableStateOf<ResumeDraft?>(null)
        private set

    fun askResume(text: String) {
        val line = ResumeLine.of(text) ?: return
        // Assume the usual case (chat address is the gateway) and only warn once the hosts are
        // known to differ, so a correct setup never flashes a warning.
        resumeDraft = ResumeDraft(line, onGateway = true)
        viewModelScope.launch {
            val same = runCatching { onMemoryHost() }.getOrDefault(false)
            // Only fill in the answer if the person hasn't meanwhile cancelled or sent another.
            if (!same) resumeDraft = resumeDraft?.takeIf { it.line == line }?.copy(onGateway = false)
        }
    }

    fun dismissResume() { resumeDraft = null }

    /**
     * Sends the waiting `/resume` into a window. A new window gets a fresh conversation and a
     * fresh window id, so the old chat stays as it was; this window gets a window id and keeps
     * its history, which the gateway will read alongside the carried-over material.
     *
     * False when there is nothing waiting or no conversation to put it in.
     */
    fun runResume(newWindow: Boolean): Boolean {
        val draft = resumeDraft ?: return false
        val current = conversationId.value ?: return false
        resumeDraft = null
        viewModelScope.launch {
            val window = java.util.UUID.randomUUID().toString()
            val target = if (newWindow) {
                val made = c.chat.newConversation(c.companions.current.first().id, window)
                c.settings.setCurrentConversation(made)
                made
            } else {
                c.chat.enterSereinWindow(current, window)
                current
            }
            // No thinking block on this one: the gateway only recognises the command when the
            // message starts with it, so the line goes out exactly as typed.
            if (c.chat.send(target, draft.line.raw)) {
                attachments.clear()
                attachmentProblem = null
                quoting = null
            }
        }
        return true
    }

    /** The chat address and the memory server are the same host: the gateway handles `/resume`. */
    private suspend fun onMemoryHost(): Boolean {
        val chatHost = c.companions.current.first().apiBaseUrl
            .toHttpUrlOrNull()?.host ?: return false
        val memoryHost = c.sereinPanel.current()?.url?.toHttpUrlOrNull()?.host ?: return false
        return chatHost.equals(memoryHost, ignoreCase = true)
    }

    /** False when nothing went out: the text and pictures stay where they are. */
    fun send(text: String, diaryRequestId: Long? = null, feedShare: com.cleo.cleos.data.FeedShare? = null): Boolean {
        if (attaching) return false
        val id = conversationId.value ?: return false
        val thought = UserThoughts.encode(thoughtDraft)
        if (!c.chat.send(id, text, attachments.toList(), quoting, diaryRequestId, feedShare, thought = thought)) return false
        attachments.clear()
        attachmentProblem = null
        quoting = null
        thoughtDraft = UserThought()
        return true
    }

    /**
     * A sticker from the drawer, at once, on its own, the way chat apps send them: with the quote
     * waiting if there is one, while typed words and picked pictures stay for the next message.
     */
    fun sendSticker(sticker: StickerEntity): Boolean {
        val id = conversationId.value ?: return false
        if (!c.chat.sendSticker(id, sticker.name, quoting)) return false
        quoting = null
        return true
    }

    /** This explicit client action grants one requested letter; it leaves unsent text/photos alone. */
    fun requestLetter(): Boolean {
        val id = conversationId.value ?: return false
        return c.chat.send(id, "给我写一封信吧。", letterRequested = true)
    }

    /** 拍一拍: pats the TA ([ai]) or the person themself. A line in the chat, and no answer. */
    fun pat(ai: Boolean) {
        val s = state.value
        val id = s.conversationId ?: return
        c.chat.pat(id, if (ai) Pats.AI else Pats.ME, s.patVerb, s.patSuffix)
    }

    fun savePat(verb: String, suffix: String, buzz: Boolean) {
        viewModelScope.launch {
            c.settings.update { it.copy(patVerb = Pats.cleanVerb(verb), patSuffix = Pats.cleanSuffix(suffix), patBuzz = buzz) }
        }
    }

    /** Puts [emoji] on one of the TA's messages, or takes it off again. */
    fun react(messageId: Long, emoji: String) = c.chat.react(messageId, emoji)

    /** A sticker being named (one just picked) or renamed; null when none is. */
    var stickerDraft by mutableStateOf<StickerDraft?>(null)
        private set

    /** What is wrong with the name tried last, shown in the dialog. */
    var stickerProblem by mutableStateOf<String?>(null)
        private set

    /** A picture from the gallery to become a sticker: copied in, then named ([saveSticker]). */
    fun pickSticker(uri: Uri, onFail: (String) -> Unit) {
        viewModelScope.launch {
            try {
                val picked = c.stickers.import(uri)
                stickerProblem = null
                stickerDraft = StickerDraft.New(picked)
            } catch (e: StickerException) {
                onFail(e.message ?: "这张图用不了")
            }
        }
    }

    fun renameSticker(sticker: StickerEntity) {
        stickerProblem = null
        stickerDraft = StickerDraft.Edit(sticker)
    }

    fun saveSticker(name: String, description: String) {
        val draft = stickerDraft ?: return
        viewModelScope.launch {
            val problem = when (draft) {
                is StickerDraft.New -> c.stickers.add(draft.picked, name, description)
                is StickerDraft.Edit -> c.stickers.edit(draft.sticker.id, name, description)
            }
            stickerProblem = problem
            if (problem == null && stickerDraft == draft) stickerDraft = null
        }
    }

    /** The dialog closed without saving: a picture picked for it goes again. */
    fun dropStickerDraft() {
        (stickerDraft as? StickerDraft.New)?.let { c.stickers.discard(it.picked) }
        stickerDraft = null
        stickerProblem = null
    }

    fun deleteSticker(sticker: StickerEntity) {
        viewModelScope.launch { c.stickers.delete(sticker.id) }
    }

    override fun onCleared() {
        conversationId.value?.let { c.chat.typing(it, false) }
        // Picked but never sent: nothing will ever point at these files.
        val unsent = attachments.map { it.file }
        if (unsent.isNotEmpty()) c.appScope.launch { c.images.delete(unsent) }
        (stickerDraft as? StickerDraft.New)?.let { c.stickers.discard(it.picked) }
    }

    fun stop() {
        conversationId.value?.let { c.chat.stop(it) }
    }

    fun retry(messageId: Long, done: (String?) -> Unit) {
        conversationId.value?.let { id -> c.chat.retry(id, messageId) { problem ->
            viewModelScope.launch { if (conversationId.value == id) done(problem) }
        } }
    }

    fun editMessage(message: MessageEntity, text: String, done: (String?) -> Unit) {
        if (conversationId.value != message.conversationId) { done("已切换聊天，请重新打开编辑"); return }
        c.chat.editMessage(message, text) { problem -> viewModelScope.launch { done(problem) } }
    }

    /** Changes what an assistant turn says or thought, without asking for a new reply. */
    fun editAssistant(message: MessageEntity, text: String, thought: String?, done: (String?) -> Unit) {
        if (conversationId.value != message.conversationId) { done("已切换聊天，请重新打开编辑"); return }
        c.chat.editAssistant(message.id, text, thought) { problem -> viewModelScope.launch { done(problem) } }
    }

    fun switchVersion(from: Long, to: Long, done: (String?) -> Unit) {
        conversationId.value?.let { id -> c.chat.switchVersion(id, from, to) { problem ->
            viewModelScope.launch { if (conversationId.value == id) done(problem) }
        } }
    }

    fun delete(messageId: Long) = c.chat.deleteMessage(messageId)

    /** Sends a recording, with the quote waiting if there is one. Without a conversation it is thrown away, and false. */
    fun sendVoice(clip: MessageAudio): Boolean {
        val id = state.value.conversationId
        if (id == null) {
            c.images.delete(listOf(clip.file))
            return false
        }
        c.chat.sendVoice(id, clip, quoting)
        quoting = null
        return true
    }

    /** Rings the TA of this conversation; its screen comes up by itself (CleosNavHost). */
    fun call() {
        state.value.conversationId?.let { c.calls.start(it) }
    }

    fun retryVoice(messageId: Long, answerAfter: Boolean = true) {
        val id = state.value.conversationId ?: return
        c.chat.retryVoice(id, messageId, answerAfter)
    }

    /** The person's answer to a card asking whether the TA may use an outside service's tool. */
    fun answerAsk(answer: ChatRepository.Answer) {
        val id = state.value.conversationId ?: return
        c.chat.answer(id, answer)
    }

    /** The person's own version of the recap. Emptied, the TA keeps nothing of what came before. */
    fun saveRecap(text: String) {
        val id = state.value.conversationId ?: return
        viewModelScope.launch { c.db.conversations().editRecap(id, text.trim().take(Recap.MAX_STORED).ifEmpty { null }) }
    }

    fun answerSecret(requestMessageId: Long, grant: Boolean) {
        conversationId.value?.let { c.chat.answerSecretRequest(it, requestMessageId, grant) }
    }

    /** An empty conversation is reused instead of stacking up blank ones. */
    fun newConversation() {
        viewModelScope.launch {
            if (state.value.messages.isEmpty() && conversationId.value != null) return@launch
            c.settings.setCurrentConversation(c.chat.newConversation(c.companions.current.first().id))
        }
    }

    fun switchTo(companionId: Long) {
        viewModelScope.launch { c.companions.select(companionId) }
    }

    /**
     * The model this TA answers with, picked from the chat rather than walked to in settings.
     * Only the one TA: each keeps its own, and the next message is written with it.
     */
    fun setModel(model: String) {
        val id = state.value.companionId
        if (id == 0L || model.isBlank()) return
        viewModelScope.launch { c.companions.update(id) { it.copy(apiModel = model) } }
    }

    /** A new TA, chosen right away; [then] opens their settings to name them and pick a model. */
    fun addCompanion(then: () -> Unit) {
        viewModelScope.launch {
            c.companions.add()
            then()
        }
    }
}
