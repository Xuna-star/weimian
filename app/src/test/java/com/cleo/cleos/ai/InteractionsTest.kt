package com.cleo.cleos.ai

import com.cleo.cleos.data.db.InteractionEntity
import com.cleo.cleos.data.db.MessageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class InteractionsTest {
    private fun msg(id: Long, role: String, content: String, audio: String? = null, createdAt: Long = id) =
        MessageEntity(id = id, conversationId = 1, role = role, content = content, createdAt = createdAt, audio = audio)

    private fun event(kind: String, messageId: Long?, playId: String? = null, value: String? = null, at: Long = 100) =
        InteractionEntity(conversationId = 1, kind = kind, messageId = messageId, playId = playId, value = value,
            dedupeKey = Interactions.dedupeKey(1, kind, messageId, playId, value, at), createdAt = at)

    @Test fun dedupeKeysMatchTheActionAndPlaybackPairing() {
        assertEquals(
            Interactions.dedupeKey(3, Interactions.READ, 9, null, null, 100),
            Interactions.dedupeKey(3, Interactions.READ, 9, null, null, 999),
        )
        assertNotEquals(
            Interactions.dedupeKey(3, Interactions.READ, 9, null, null, 100),
            Interactions.dedupeKey(3, Interactions.TRANSCRIPT_VIEWED, 9, null, null, 100),
        )
        assertNotEquals(
            Interactions.dedupeKey(3, Interactions.VOICE_STARTED, 9, "play-a", null, 100),
            Interactions.dedupeKey(3, Interactions.VOICE_STARTED, 9, "play-b", null, 100),
        )
        assertNotEquals(
            Interactions.dedupeKey(3, Interactions.VOICE_STARTED, 9, "play-a", null, 100),
            Interactions.dedupeKey(3, Interactions.VOICE_ENDED, 9, "play-a", null, 100),
        )
    }

    @Test fun projectionMarksOnlyBubblesAfterTheLatestUserTurnAndLeavesStoredRowsAlone() {
        val history = listOf(
            msg(1, "user", "在吗"),
            msg(2, "assistant", "在的"),
            msg(3, "user", "吃了吗"),
            msg(4, "assistant", "刚吃过"),
            msg(5, "assistant", "", audio = "voice.json"),
        )
        val before = history.toList()
        val events = listOf(
            event(Interactions.READ, 2),
            event(Interactions.READ, 4),
            event(Interactions.READ, 5),
            event(Interactions.VOICE_STARTED, 5, "p1"),
            event(Interactions.VOICE_ENDED, 5, "p1"),
            event(Interactions.TRANSCRIPT_VIEWED, 5),
            event(Interactions.DRAFT_CLEARED, null, value = "manual"),
        )
        val out = Interactions.format(history, events)
        assertEquals("在的", out.history[1].content)
        assertEquals("刚吃过\n（对方已读）", out.history[3].content)
        assertEquals("\n（对方已读）\n（对方听完了这条语音）\n（对方展开了这条语音的文字）", out.history[4].content)
        assertEquals(listOf("对方清空了输入框，没有发送新消息"), out.notes)
        assertEquals(listOf(4L, 5L), out.history.drop(3).map { it.id })
        assertEquals(before, history)
    }

    @Test fun startedButNotFinishedVoiceIsShownAsStartedNotHeard() {
        val history = listOf(msg(1, "user", "听一下"), msg(2, "assistant", "", audio = "v"))
        val out = Interactions.format(history, listOf(event(Interactions.VOICE_STARTED, 2, "p")))
        assertEquals("\n（对方开始播放这条语音）", out.history[1].content)
    }
}
