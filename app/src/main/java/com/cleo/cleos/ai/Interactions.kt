package com.cleo.cleos.ai

import com.cleo.cleos.data.db.AppDatabase
import com.cleo.cleos.data.db.InteractionEntity
import com.cleo.cleos.data.db.MessageEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Light, two-way interactions with the TA's messages: what the person actually did, recorded as
 * data. Nothing here starts a model request, and nothing is added to the chat as a message from
 * the person. See the projection into the request in [format].
 *
 * 设计思路参考《双向轻互动实现交接》文档，原作者：小红书「蓝莱利（不接稿）」（小红书号 4127637619）。
 * 这不是本项目原创的方案；这里只按该文档的思路，用本工程已有存储、鉴权和提示词组装落地实现。
 */
class Interactions(private val db: AppDatabase, private val scope: CoroutineScope) {
    /**
     * Stores one interaction if this action has not been recorded before. Read/transcript events
     * dedupe per conversation, actor, action and message; playback adds [playId] so a replay is a
     * new playback while the start and end of the same one stay paired.
     */
    suspend fun record(
        conversationId: Long,
        kind: String,
        messageId: Long? = null,
        playId: String? = null,
        value: String? = null,
        at: Long = System.currentTimeMillis(),
    ): Boolean {
        if (conversationId <= 0) return false
        if (kind !in MESSAGE_KINDS && kind != DRAFT_CLEARED) return false
        if (kind in MESSAGE_KINDS) {
            val id = messageId ?: return false
            val message = db.messages().get(id) ?: return false
            if (message.conversationId != conversationId || message.role != "assistant" || message.error != null) return false
            if (kind == TRANSCRIPT_VIEWED && message.audio == null) return false
            if (kind in VOICE_KINDS && (message.audio == null || playId.isNullOrBlank())) return false
            if (kind == READ && message.content.isBlank() && message.audio == null) return false
        }
        val cleanValue = value?.takeIf { it.isNotBlank() }?.take(40)
        val key = dedupeKey(conversationId, kind, messageId, playId, cleanValue, at)
        val row = InteractionEntity(
            conversationId = conversationId,
            actor = ACTOR_USER,
            kind = kind,
            messageId = messageId,
            playId = playId?.takeIf { kind in VOICE_KINDS },
            value = cleanValue,
            dedupeKey = key,
            createdAt = at,
        )
        return db.interactions().insert(row) != -1L
    }

    /** The person actually saw this TA bubble on screen. */
    fun read(conversationId: Long, messageId: Long) = submit(conversationId, READ, messageId)

    /** The person expanded the transcript of this voice message. */
    fun transcriptViewed(conversationId: Long, messageId: Long) = submit(conversationId, TRANSCRIPT_VIEWED, messageId)

    /** Playback started: one [playId] per actual playback, kept until its [voiceEnded]. */
    fun voiceStarted(conversationId: Long, messageId: Long, playId: String) =
        submit(conversationId, VOICE_STARTED, messageId, playId)

    fun voiceEnded(conversationId: Long, messageId: Long, playId: String) =
        submit(conversationId, VOICE_ENDED, messageId, playId)

    /** The draft was emptied by hand (not by sending); the text itself is never sent. */
    fun draftCleared(conversationId: Long, manual: Boolean = true) =
        submit(conversationId, DRAFT_CLEARED, value = if (manual) "manual" else "send")

    private fun submit(conversationId: Long, kind: String, messageId: Long? = null, playId: String? = null, value: String? = null) {
        scope.launch { runCatching { record(conversationId, kind, messageId, playId, value) } }
    }

    /** A request's history copy with recent interactions projected on it, and notes as data. */
    data class Formatted(val history: List<MessageEntity>, val notes: List<String>)

    companion object {
        const val READ = "read"
        const val TRANSCRIPT_VIEWED = "transcript_viewed"
        const val VOICE_STARTED = "voice_started"
        const val VOICE_ENDED = "voice_ended"
        const val DRAFT_CLEARED = "draft_cleared"
        private const val ACTOR_USER = "user"
        private val MESSAGE_KINDS = setOf(READ, TRANSCRIPT_VIEWED, VOICE_STARTED, VOICE_ENDED)
        private val VOICE_KINDS = setOf(VOICE_STARTED, VOICE_ENDED)

        internal fun dedupeKey(conversationId: Long, kind: String, messageId: Long?, playId: String?, value: String?, at: Long): String =
            when (kind) {
                DRAFT_CLEARED -> "$conversationId|$ACTOR_USER|$kind|${value.orEmpty()}|$at"
                VOICE_STARTED, VOICE_ENDED -> "$conversationId|$ACTOR_USER|$kind|${messageId ?: 0}|${playId.orEmpty()}"
                else -> "$conversationId|$ACTOR_USER|$kind|${messageId ?: 0}"
            }

        /**
         * Projects [events] onto a copy of [history] without touching stored rows. Read marks only
         * assistant bubbles after the person's latest message; voice transcript and playback are
         * separate states on that message. Every action reaches the model in one form only; draft
         * clears become a note, not a fake user message. Ids stay as they are, so old messages can
         * still be looked up.
         */
        fun format(history: List<MessageEntity>, events: List<InteractionEntity>): Formatted {
            if (events.isEmpty() || history.isEmpty()) return Formatted(history, emptyList())
            val lastUser = history.indexOfLast { it.role == "user" && it.note == null }
            val byMessage = events.filter { it.messageId != null }.groupBy { it.messageId!! }
            val projected = history.mapIndexed { index, m ->
                val hits = byMessage[m.id].orEmpty()
                if (m.role != "assistant" || hits.isEmpty()) return@mapIndexed m
                val tags = ArrayList<String>()
                if (lastUser >= 0 && index > lastUser && hits.any { it.kind == READ }) tags += "对方已读"
                if (m.audio != null) {
                    when {
                        hits.any { it.kind == VOICE_ENDED } -> tags += "对方听完了这条语音"
                        hits.any { it.kind == VOICE_STARTED } -> tags += "对方开始播放这条语音"
                    }
                    if (hits.any { it.kind == TRANSCRIPT_VIEWED }) tags += "对方展开了这条语音的文字"
                }
                if (tags.isEmpty()) m else m.copy(content = m.content + tags.joinToString("") { "\n（$it）" })
            }
            val notes = ArrayList<String>()
            if (events.any { it.kind == DRAFT_CLEARED && it.value != "send" }) {
                notes += "对方清空了输入框，没有发送新消息"
            }
            return Formatted(projected, notes)
        }
    }
}
