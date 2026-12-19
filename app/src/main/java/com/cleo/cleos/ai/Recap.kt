package com.cleo.cleos.ai

import android.util.Log
import androidx.room.withTransaction
import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.CallRecords
import com.cleo.cleos.data.MessageImages
import com.cleo.cleos.data.MessageQuotes
import com.cleo.cleos.data.RecapSection
import com.cleo.cleos.data.RecapTrigger
import com.cleo.cleos.data.SecretStore
import com.cleo.cleos.data.SettingsRepository
import com.cleo.cleos.data.StickerText
import com.cleo.cleos.data.db.AppDatabase
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.data.db.ConversationEntity
import com.cleo.cleos.data.db.MessageEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap

/**
 * Continuity past the window. The newest messages go to the model as they are; what falls
 * out of that window is first folded into a running summary, the recap, which goes along
 * with every message after. A long conversation keeps its thread instead of losing its
 * start all at once.
 *
 * The window moves in steps, not one message at a time: it grows by [step] messages, then
 * the oldest are folded and it is back to its size. In between, every request starts the
 * same way and only grows at the end, so an endpoint that caches prefixes (DeepSeek does)
 * keeps hitting its cache.
 */
object Recap {
    /** The length the model is asked to keep a recap to, in characters. */
    const val LENGTH = 1500

    /** The most kept of a recap, whoever wrote it. */
    const val MAX_STORED = 4000

    /** Messages folded in one request at most. */
    const val MAX_FOLD = 150

    /**
     * A conversation from before there were recaps (an import, say) gets only its last this
     * many messages before the window folded in. What came before them was already out of
     * the window, and what mattered of it is in the TA's memory.
     */
    const val CATCH_UP = 600

    /** 手动总结时留几条第原样带：点完还能看见刚才聊的那几轮。 */
    const val MANUAL_KEEP = 6

    private const val LINE_MAX = 400

    /**
     * What the rest of a request needs that this window does not count: the persona and the tool
     * rules, the world book, the recap, the time line, and the room the reply is written in.
     */
    private const val RESERVED = 12_000

    /** A budget below this is not a window at all; a small context still keeps the last exchange. */
    private const val MIN_BUDGET = 1_000

    /** What a picture costs a request, roughly: it is scaled to about this much either way. */
    private const val IMAGE_TOKENS = 1_000

    /** A voice message goes as its transcript, and as the recording it also is. */
    private const val AUDIO_TOKENS = 300

    /** A quoted message in a line of the transcript: enough to tell which one. */
    private const val QUOTE_MAX = 40
    private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val HEADINGS = listOf("【新的前情提要】", "【前情提要】", "新的前情提要：", "前情提要：", "前情提要:")

    /** How far past the window messages pile up before they are folded. */
    fun step(window: Int): Int = maxOf(10, window / 2)

    /**
     * What goes to the model verbatim: what isn't folded yet, but no more than the window allows
     * — the last [AppSettings.historySize] messages and a step, or as much as fits the share of
     * the context window the person set (see [RecapTrigger]).
     */
    fun sent(live: List<MessageEntity>, settings: AppSettings): List<MessageEntity> =
        if (settings.recapTrigger == RecapTrigger.CONTEXT) keep(live, budget(settings))
        else live.takeLast(settings.historySize + step(settings.historySize))

    /**
     * What to fold now, oldest first; nothing while the window has room. Folding leaves the
     * window's worth, and a fold ends right before one of the person's messages: the window
     * then opens on their turn, and no reply is parted from what it answers.
     */
    fun toFold(live: List<MessageEntity>, settings: AppSettings): List<MessageEntity> {
        if (settings.recapTrigger != RecapTrigger.CONTEXT) return toFold(live, settings.historySize)
        val kept = keep(live, budget(settings))
        val end = live.size - kept.size
        if (end <= 0) return emptyList()
        val start = maxOf(0, end - CATCH_UP)
        var stop = minOf(end, start + MAX_FOLD)
        while (stop < end && live[stop].role != "user") stop++
        return live.subList(start, stop).toList()
    }

    /**
     * 手动点「总结」时折的：不管窗口还剩多少，把说过的都折进去，只留最近 [MANUAL_KEEP] 条。
     * 一批照样不超过 [MAX_FOLD]，也照样在对方开口前收尾，剩下的下次点再折。
     */
    fun manual(live: List<MessageEntity>, settings: AppSettings): List<MessageEntity> {
        if (live.size <= MANUAL_KEEP) return emptyList()
        var end = live.size - MANUAL_KEEP
        while (end > 0 && live[end].role != "user") end--
        if (end == 0) return emptyList()
        val start = maxOf(0, end - CATCH_UP)
        var stop = minOf(end, start + MAX_FOLD)
        while (stop < end && live[stop].role != "user") stop++
        return live.subList(start, stop).toList()
    }

    /** The count-based rule, kept for the window-in-messages setting and for the tests. */
    fun toFold(live: List<MessageEntity>, window: Int): List<MessageEntity> {
        if (live.size <= window + step(window)) return emptyList()
        var end = live.size - window
        while (end > 0 && live[end].role != "user") end--
        if (end == 0) return emptyList()
        val start = maxOf(0, end - CATCH_UP)
        // A long backlog goes in pieces, each also ending before one of theirs.
        var stop = minOf(end, start + MAX_FOLD)
        while (stop < end && live[stop].role != "user") stop++
        return live.subList(start, stop).toList()
    }

    /**
     * What the kept history may cost, in tokens: the share of the context window the person
     * allows, less what the rest of the request takes — the persona and the tool rules, the
     * world book, the recap itself and the room the reply needs to be written in.
     */
    fun budget(settings: AppSettings): Int {
        val window = settings.contextWindow.coerceAtLeast(1_000)
        val share = settings.recapPercent.coerceIn(RecapTrigger.PERCENT_MIN, RecapTrigger.PERCENT_MAX)
        return maxOf(MIN_BUDGET, window.toLong().times(share).div(100).toInt() - RESERVED)
    }

    /**
     * The newest messages that fit in [budget], starting at the person's turn: the window is
     * theirs to open, and no reply may be parted from what it answers. The newest message goes
     * in whatever it costs — a window with nothing in it is not a window.
     */
    fun keep(live: List<MessageEntity>, budget: Int): List<MessageEntity> {
        if (live.isEmpty()) return emptyList()
        var used = 0
        var start = live.size
        while (start > 0) {
            val next = cost(live[start - 1])
            if (start < live.size && used + next > budget) break
            used += next
            start--
        }
        while (start < live.lastIndex && live[start].role != "user") start++
        return live.subList(start, live.size)
    }

    /**
     * Roughly what [text] costs a tokenizer, for a budget that needs no tokenizer: a CJK
     * character is about one token, four other characters about one. Off by a margin, but the
     * margin is the same every turn, so the share still means what it says.
     */
    fun estimate(text: String): Int {
        var wide = 0
        var narrow = 0
        for (ch in text) {
            val c = ch.code
            if (c in 0x2E80..0x9FFF || c in 0xF900..0xFAFF || c in 0xFF00..0xFFEF || c in 0x3000..0x303F) wide++ else narrow++
        }
        return wide + (narrow + 3) / 4
    }

    /** What one stored message costs in a request: its words, its pictures, its voice. */
    fun cost(m: MessageEntity): Int =
        estimate(m.content) + estimate(m.note.orEmpty()) + estimate(m.toolCalls.orEmpty()) +
            estimate(m.quote.orEmpty()) + estimate(m.reasoning.orEmpty()) +
            MessageImages.decode(m.images).size * IMAGE_TOKENS + if (m.audio != null) AUDIO_TOKENS else 0

    /** What a run of messages costs, the same way [cost] counts one. */
    fun cost(live: List<MessageEntity>): Int = live.sumOf { cost(it) }

    /**
     * The request that folds [batch] into [recap]: what the TA kept so far, and what came after.
     *
     * What a recap should keep is not decided here. [sections] are the person's own 总结小节,
     * and the prompt is rebuilt from that list every time: a section is either in it or not,
     * and none of them depends on the next one's heading to know where it ends. With no
     * sections — the default — nothing but the framing is asked of the model.
     */
    fun request(
        ta: CompanionEntity,
        userName: String,
        recap: String?,
        batch: List<MessageEntity>,
        zone: ZoneId,
        sections: List<RecapSection> = emptyList(),
        rule: String = "",
    ): List<ApiMessage> {
        val them = userName.trim().ifEmpty { "对方" }
        val system = buildString {
            if (ta.name.isNotBlank()) append("你是${ta.name.trim()}。")
            append("你和${them}一直在手机上聊天。聊得久了，早先的聊天记录不会再原样给你看，你靠自己记的「前情提要」接着聊。")
            append("现在把下面这段新的聊天记录并进前情提要，写出新的一版。\n\n")
            // Not a rule the person writes: the transcript below is written as 我 / 对方, and
            // without this the fold can write the two of us the wrong way round.
            append("记录里「我」是你，「对方」是${them}。")
            // The one rule over all of the sections, told before them: what a recap is for, and
            // what must never be left out. The sections below say what to keep; this says how.
            rule.trim().takeIf { it.isNotEmpty() }?.let { append("\n\n总的要求：\n").append(it) }
            val said = sections.filter { it.enabled && it.saysAnything }
            if (said.isNotEmpty()) {
                append("\n\n写法：")
                for (s in said) {
                    s.title.trim().takeIf { it.isNotEmpty() }?.let { append("\n【").append(it).append("】") }
                    s.instruction.trim().takeIf { it.isNotEmpty() }?.let { append('\n').append(it) }
                }
            }
            append("\n不超过 $LENGTH 字。只输出前情提要本身。")
        }
        val user = buildString {
            append("【旧的前情提要】\n").append(recap?.trim()?.ifEmpty { null } ?: "（还没有）").append("\n\n")
            append("【接下来的聊天记录】\n").append(transcript(batch, zone))
        }
        return listOf(ApiMessage("system", system), ApiMessage("user", user))
    }

    /** The model's answer as a recap: without a heading it may have put on top, and not too long. */
    fun clean(text: String): String? {
        var t = text.trim()
        for (h in HEADINGS) t = t.removePrefix(h).trimStart()
        return t.trim().take(MAX_STORED).ifEmpty { null }
    }

    /** The messages as the model reads them to fold: day by day, with the time and who said it. */
    fun transcript(batch: List<MessageEntity>, zone: ZoneId): String = buildString {
        var day: LocalDate? = null
        for (m in batch) {
            val line = lineOf(m) ?: continue
            val t = Instant.ofEpochMilli(m.createdAt).atZone(zone)
            val d = t.toLocalDate()
            if (d != day) {
                day = d
                append(d.monthValue).append('月').append(d.dayOfMonth).append("日\n")
            }
            append(t.format(TIME)).append(' ').append(line).append('\n')
        }
    }.trimEnd()

    private fun lineOf(m: MessageEntity): String? {
        fun said(text: String) = StickerText.plain(text).trim().replace('\n', ' ').take(LINE_MAX)
        // Said on the phone: marked on each line, since a fold can start in the middle of a call.
        val phone = if (m.call != null) "（电话里）" else ""
        return when {
            m.error != null -> null
            // A call: where it began, and how long it went on. One where nothing was said is nothing.
            // Told from the same side as every other line here — 我 for the TA, 对方 for the person.
            // A stray 你 in this one line read as the person on the other side, and the fold, which
            // is asked to keep to 我/对方, could write the two of us the wrong way round.
            m.role == "call" -> CallRecords.decode(m.content)?.let { r ->
                val who = if (r.incoming) "我" else "对方"
                r.talkedMs?.let { "（${who}打来电话，打了${CallRecords.spoken(it)}）" }
                    ?: if (r.incoming && r.endedAt != null) "（我打来电话，${missed(r.outcome)}）" else null
            }
            // The person's answer to a request for a secret: the line the chat shows, not the entry.
            m.role == "user" && m.note != null -> "（${m.note}）"
            m.role == "user" -> {
                val pictures = MessageImages.decode(m.images).size
                val words = said(m.content).ifEmpty { null }?.let { if (m.audio != null) "（语音）$it" else it }
                listOfNotNull(words, if (pictures > 0) "[发了${pictures}张图]" else null)
                    .joinToString(" ")
                    .ifEmpty { null }
                    ?.let { "对方$phone：${answering(m)}$it" }
            }
            m.role == "assistant" && m.content.isNotBlank() -> "我$phone：${answering(m)}${said(m.content)}"
            else -> null
        }
    }

    /** An incoming call that never got going: what became of it, in the same voice as a line. */
    private fun missed(outcome: String?): String = when (outcome) {
        "declined" -> "对方挂断了"
        "busy" -> "对方在通话中"
        "failed", "cancelled" -> "没接通"
        else -> "对方没接"
    }

    /** Which earlier message [m] answers, when it quotes one: 「回我说的“…”」, before its words. */
    private fun answering(m: MessageEntity): String {
        val q = MessageQuotes.decode(m.quote) ?: return ""
        val words = q.text.replace('\n', ' ').take(QUOTE_MAX)
        val whose = if (q.role == "assistant") "我" else "对方"
        return "（回${whose}说的“$words”）"
    }

    /** The recap as the TA reads it, at the end of the chat's system prompt. */
    fun forChat(recap: String?): String? = recap?.trim()?.ifEmpty { null }?.let {
        "【前情提要】更早的聊天不再原样给你看，下面是你自己记的，比记录粗。接着聊，不用提起它：\n$it"
    }
}

/**
 * Folds conversations forward in the background, after a reply: one fold at a time per
 * conversation. A fold that fails (offline, no key yet) changes nothing; the window just
 * grows until the next reply tries again.
 */
class Recaps(
    private val db: AppDatabase,
    private val settings: SettingsRepository,
    private val secrets: SecretStore,
    private val client: ChatClient,
    private val scope: CoroutineScope,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val folding = ConcurrentHashMap.newKeySet<Long>()

    /** What of the conversation isn't folded yet, oldest first. */
    suspend fun live(conversation: ConversationEntity): List<MessageEntity> =
        db.messages().after(conversation.id, conversation.recapUntilAt ?: Long.MIN_VALUE, conversation.recapUntilId ?: Long.MIN_VALUE)

    /** Folds what piled up past the window, in the background; nothing while a fold of it runs. */
    fun foldLater(conversationId: Long) {
        if (!folding.add(conversationId)) return
        scope.launch {
            try {
                fold(conversationId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "recap: ${e.message}")
            } finally {
                folding.remove(conversationId)
            }
        }
    }

    /** 一次折叠的结局：折了几条、没什么可折、还是哪里没成。 */
    private sealed interface Step {
        data class Folded(val count: Int) : Step
        data object Nothing : Step
        data class Problem(val why: String) : Step
    }

    /**
     * 折一批。[pick] 决定这一次折哪些：平时是「超过窗口的那一段」（[Recap.toFold]），
     * 手动点总结时是「除了最近几条，其余都折」（[Recap.manual]）。
     */
    private suspend fun step(
        conversationId: Long,
        pick: (List<MessageEntity>, AppSettings) -> List<MessageEntity>,
    ): Step {
        val conversation = db.conversations().get(conversationId) ?: return Step.Problem("这个会话不在了")
        val ta = db.companions().get(conversation.companionId) ?: return Step.Problem("找不到这位 TA")
        val s = settings.current()
        val batch = pick(live(conversation), s)
        if (batch.isEmpty()) return Step.Nothing
        val key = secrets.key(ta.apiBaseUrl)?.takeIf { it.isNotBlank() } ?: return Step.Problem("还没有填 API Key")
        val text = StringBuilder()
        // 折叠用 功能模型 里指定的那个（留空就是这位 TA 的对话模型）：总结不必用最贵的那个。
        client.stream(ApiEndpoint(ta.apiBaseUrl, key, com.cleo.cleos.data.FeatureModel.pick(s.recapModel, ta.apiModel)), Recap.request(ta, s.userName, conversation.recap, com.cleo.cleos.data.InstantLetterData.resolve(batch, db.letters().allFor(ta.id), ta.id), zone(), s.recapSections, s.recapRule))
            .collect { if (it is ChatEvent.Delta) text.append(it.text) }
        val recap = Recap.clean(text.toString()) ?: return Step.Problem("这次没写成，再点一次试试")
        val last = batch.last()
        // Kept only if no line of the batch changed while the model was writing, and only if
        // the recap is still the one this fold started from. If either changed, this summary
        // was written against text that no longer exists: stop here rather than ask the model
        // the same thing again (up to MAX_ROUNDS times) for an answer that cannot be kept.
        // The next reply (or call's end) folds again, from whatever the conversation holds then.
        val kept = db.withTransaction {
            batch.all { db.messages().get(it.id) == it } &&
                db.conversations().foldRecap(conversationId, recap, last.createdAt, last.id, was = conversation.recap) == 1
        }
        if (!kept) return Step.Problem("整理的时候有新消息进来，再点一次就好")
        return Step.Folded(batch.size)
    }

    private suspend fun fold(conversationId: Long) {
        repeat(MAX_ROUNDS) {
            step(conversationId) { live, s -> Recap.toFold(live, s) }.let { if (it !is Step.Folded) return }
        }
    }

    /** 手动总结的结果，直接拿去告诉点按钮的人。 */
    sealed interface Summary {
        data class Folded(val count: Int) : Summary
        data object NothingToFold : Summary
        data class Failed(val why: String) : Summary
    }

    /**
     * 现在就把说过的整理进前情提要，不等窗口装满 —— 聊天页「更多功能」里的总结按钮走这里。
     * 只留最近几条原样带；一轮最多折 [MAX_ROUNDS] 批，剩下的再点一次。
     */
    suspend fun summarizeNow(conversationId: Long): Summary {
        if (!folding.add(conversationId)) return Summary.Failed("正在整理，稍等一下")
        var total = 0
        try {
            repeat(MAX_ROUNDS) {
                when (val r = step(conversationId) { live, s -> Recap.manual(live, s) }) {
                    is Step.Folded -> total += r.count
                    Step.Nothing -> return if (total > 0) Summary.Folded(total) else Summary.NothingToFold
                    is Step.Problem -> return Summary.Failed(r.why)
                }
            }
            return Summary.Folded(total)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "recap: ${e.message}")
            return Summary.Failed(e.message ?: "总结失败")
        } finally {
            folding.remove(conversationId)
        }
    }

    private companion object {
        const val TAG = "Recaps"

        /** Folds in one go at most: a backlog of [Recap.CATCH_UP] messages takes four or five. */
        const val MAX_ROUNDS = 8
    }
}
