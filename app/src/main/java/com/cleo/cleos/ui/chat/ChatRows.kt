package com.cleo.cleos.ui.chat

import com.cleo.cleos.ai.StreamingReply
import com.cleo.cleos.data.MessageImages
import com.cleo.cleos.data.MessageThoughts
import com.cleo.cleos.data.db.MessageEntity

internal sealed interface ChatActivity {
    val messageId: Long?
    data class Thought(override val messageId: Long?, val text: String, val interrupted: Boolean = false) : ChatActivity
    data class Tool(val message: MessageEntity, val kind: ToolKind) : ChatActivity {
        override val messageId: Long get() = message.id
    }
    data class Running(val text: String) : ChatActivity { override val messageId: Long? get() = null }
}

internal sealed interface ChatRow {
    val key: Any
    data class Stamp(val at: Long) : ChatRow { override val key: Any get() = "t$at" }
    /** Where the messages sent verbatim begin: [count] are folded into the recap behind it. */
    data class RecapMark(val count: Int) : ChatRow { override val key: Any get() = "recap" }
    data class Woke(val at: Long) : ChatRow { override val key: Any get() = "w$at" }
    /** [eachFace]: the setting asks for a face on every message; [showFace]: this row wears one. */
    data class Message(val message: MessageEntity, val isLast: Boolean, val showFace: Boolean = true,
                       val tool: ToolKind? = null, val activityFolded: Boolean = false,
                       val eachFace: Boolean = false) : ChatRow {
        override val key: Any get() = message.id
    }
    data class Live(val reply: StreamingReply) : ChatRow { override val key: Any get() = "live" }
    /** Events are oldest first; bodies and pictures remain separate chat rows. */
    data class Activity(val events: List<ChatActivity>, val live: Boolean = false,
                        val conversationId: Long = 0) : ChatRow {
        override val key: Any get() = if (live) "activity-live-$conversationId"
            else "activity-${events.first().messageId}"
        val ids: Set<Long> by lazy(LazyThreadSafetyMode.PUBLICATION) { events.mapNotNull { it.messageId }.toSet() }
    }
}

internal fun MessageEntity.isToolLine() = role == "tool" && !note.isNullOrBlank()
internal fun MessageEntity.thoughtOnly() = role == "assistant" && content.isEmpty() && error == null &&
    MessageImages.decode(images).isEmpty() && audio == null && feedShare == null && letterId == null
private fun MessageEntity.silent() = (thoughtOnly() && (thought == null || proactive)) ||
    (role == "tool" && note.isNullOrBlank()) || call != null
private fun MessageEntity.side(): Boolean? = when {
    role == "user" && note == null -> true
    role == "assistant" && !thoughtOnly() -> false
    // A picture the TA sent through a tool is the TA speaking, on their own side. Taken for
    // nobody's, it wore a face of its own and cut the run of words before it in two.
    role == "tool" && MessageImages.decode(images).isNotEmpty() -> false
    else -> null
}
private fun MessageEntity.foldedBy(until: Pair<Long, Long>) = createdAt < until.first ||
    (createdAt == until.first && id <= until.second)

/** Newest first for the reverse-layout chat. This transforms presentation only, never stored rows. */
internal fun buildRows(messages: List<MessageEntity>, recapUntil: Pair<Long, Long>? = null,
                       eachFace: Boolean = false, showThought: Boolean = true,
                       live: StreamingReply? = null, showFolded: Boolean = false,
                       foldedCount: Int = 0): List<ChatRow> {
    val rows = ArrayList<ChatRow>(messages.size + 8)
    var newerSide: Boolean? = null
    var marked = false
    val last = messages.indexOfLast { it.role != "pat" }
    // 分界之前的那批消息可能根本没查回来，所以条数由外面给，不在这一批里数。
    val folded = foldedCount.coerceAtLeast(recapUntil?.let { u -> messages.count { it.foldedBy(u) } } ?: 0)
    for (i in messages.indices.reversed()) {
        val m = messages[i]
        // Folded into the recap: one mark stays in their place, and the messages themselves are
        // not drawn unless the person asks to see them again (Operit does the same).
        val taken = recapUntil != null && m.foldedBy(recapUntil)
        if (taken && !marked) {
            rows += ChatRow.RecapMark(folded)
            marked = true
            newerSide = null
        }
        if (taken && !showFolded) continue
        if (m.silent()) continue
        // A wake's private deciding process is not part of its message, including old stored rows.
        val thought = if (showThought && !m.proactive && m.role == "assistant") MessageThoughts.decode(m.thought) else null
        val tool = if (m.isToolLine()) ToolKinds.of(ToolDetails.nameOf(messages, m)) else null
        val events = buildList {
            thought?.text?.takeIf { it.isNotBlank() }?.let { add(ChatActivity.Thought(m.id, it, interrupted = m.error != null)) }
            if (tool != null) add(ChatActivity.Tool(m, tool))
        }
        val pictures = MessageImages.decode(m.images)
        val hasBody = !m.thoughtOnly() && (tool == null || pictures.isNotEmpty())
        if (!hasBody && events.isEmpty()) continue
        val side = m.side()
        // One run of one side wears a single face on its newest message (pictures and a sent
        // photo included); the rest of the run keeps only the room for it.
        if (hasBody) rows += ChatRow.Message(m, i == last,
            eachFace || side == null || side != newerSide,
            tool, activityFolded = events.isNotEmpty(), eachFace = eachFace)
        if (events.isNotEmpty()) rows += ChatRow.Activity(events)
        // The TA's own thinking is not a change of speaker: words and pictures of one reply
        // stay one run, with the face on the last of them only.
        if (!m.thoughtOnly()) newerSide = side
        val prev = messages.getOrNull(i - 1)
        val gap = prev == null || m.createdAt - prev.createdAt > 10 * 60 * 1000L
        if (m.proactive) {
            val older = (i - 1 downTo 0).firstOrNull { !messages[it].silent() }?.let { messages[it] }
            if (gap || older == null || !older.proactive) {
                rows += ChatRow.Woke(m.createdAt)
                newerSide = null
            }
        }
        if (gap) {
            rows += ChatRow.Stamp(m.createdAt)
            newerSide = null
        }
    }
    // 这一批里一条都没折进来（因为压根没查），标记仍然要挂在最老的那一端。
    if (!marked && folded > 0) rows += ChatRow.RecapMark(folded)
    return withLiveRows(foldActivities(rows), messages, live, showThought)
}

/** Stored rows are cached by the screen; streaming deltas need not decode the whole history again. */
internal fun withLiveRows(storedRows: List<ChatRow>, messages: List<MessageEntity>,
                          live: StreamingReply?, showThought: Boolean): List<ChatRow> {
    if (live == null) return storedRows
    val rows = ArrayList<ChatRow>()
    val shownLive = live?.let { reply ->
        val stored = reply.savedId != null && messages.any { it.id == reply.savedId }
        when {
            stored && reply.finished -> null
            stored -> reply.copy(text = "")
            else -> reply
        }
    }
    if (shownLive != null) {
        val reply = shownLive
        // A provider may hand over a thought before its stored row arrives in the UI.
        val stored = reply.savedId != null && messages.any { it.id == reply.savedId }
        val events = buildList {
            if (showThought && !stored && reply.thought.isNotBlank())
                add(ChatActivity.Thought(null, reply.thought, interrupted = reply.finished && reply.error != null))
            reply.activity?.takeUnless { reply.finished }?.let { add(ChatActivity.Running("$it…")) }
        }
        // Approval stays outside the folded panel. Without events, retain the ordinary waiting dots.
        if (reply.text.isNotEmpty() || reply.asking != null || (!reply.finished && events.isEmpty())) rows += ChatRow.Live(reply)
        if (events.isNotEmpty()) rows += ChatRow.Activity(events, live = !reply.finished, conversationId = reply.conversationId)
    }
    if (rows.isEmpty()) return storedRows
    // Only what the live reply can still merge into is folded again: the head of the stored list,
    // up to the first row that ends a run. Re-folding the whole history on every streaming frame
    // is what made a long chat stutter while the TA was typing.
    val head = storedRows.indexOfFirst { !inReply(it) }.let { if (it < 0) storedRows.size else it }
    return foldActivities(rows + storedRows.subList(0, head)) + storedRows.subList(head, storedRows.size)
}

/** Whether a row belongs to the reply's run of activity, and so may be folded together with it. */
private fun inReply(row: ChatRow): Boolean = when (row) {
    is ChatRow.Activity -> true
    is ChatRow.Live -> row.reply.asking == null
    is ChatRow.Message -> row.message.role == "assistant" || row.message.isToolLine()
    else -> false
}

/** Keep all activity in a reply together, even when its tools sent words or pictures between steps.
 * User messages, notices, permissions, calls, time stamps and recap boundaries end a run. */
private fun foldActivities(rows: List<ChatRow>): List<ChatRow> = buildList {
    val segment = ArrayList<ChatRow>()
    fun flush() {
        val groups = segment.filterIsInstance<ChatRow.Activity>()
        if (groups.isEmpty()) addAll(segment) else {
            val waiting = segment.filterIsInstance<ChatRow.Live>().firstOrNull { !it.reply.finished && it.reply.text.isEmpty() && it.reply.asking == null }
            addAll(segment.filterNot { it is ChatRow.Activity || it === waiting })
            val ongoing = groups.firstOrNull { it.live }
            val merged = groups.asReversed().flatMap { it.events }
            // A reply's thinking is shown once even if an older stored turn kept the same text
            // on two rows (before repeated send_message text was folded into one bubble).
            val seenThought = HashSet<String>()
            val events = merged.filter { event ->
                event !is ChatActivity.Thought || seenThought.add(event.text.trim())
            } + if (waiting != null) listOf(ChatActivity.Running("正在继续…")) else emptyList()
            add(ChatRow.Activity(events, ongoing != null || waiting != null,
                ongoing?.conversationId ?: waiting?.reply?.conversationId ?: 0))
        }
        segment.clear()
    }
    for (row in rows) {
        if (inReply(row)) segment += row else { flush(); add(row) }
    }
    flush()
}
