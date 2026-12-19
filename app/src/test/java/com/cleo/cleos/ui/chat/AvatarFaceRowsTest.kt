package com.cleo.cleos.ui.chat

import com.cleo.cleos.ai.ToolCall
import com.cleo.cleos.ai.ToolCallCodec
import com.cleo.cleos.data.MessageImage
import com.cleo.cleos.data.MessageImages
import com.cleo.cleos.data.MessageThought
import com.cleo.cleos.data.MessageThoughts
import com.cleo.cleos.data.db.MessageEntity
import org.junit.Assert.assertEquals
import org.junit.Test

/** With "每条都显示" off, a run of one side's messages wears one face, on the last of them —
 *  words, pictures, a photo the TA made and a forwarded card alike. */
class AvatarFaceRowsTest {
    private fun user(id: Long, photo: Boolean = false) = MessageEntity(id, 1, "user", if (photo) "" else "我的消息", id * 1000,
        images = if (photo) MessageImages.encode(listOf(MessageImage("u$id.jpg", 100, 100))) else null)
    private fun words(id: Long, photo: Boolean = false) = MessageEntity(id, 1, "assistant", if (photo) "" else "TA的话", id * 1000,
        images = if (photo) MessageImages.encode(listOf(MessageImage("n$id.jpg", 100, 100))) else null)
    private fun thought(id: Long, callId: Long) = MessageEntity(id, 1, "assistant", "", id * 1000,
        thought = MessageThoughts.encode(MessageThought("想一想", 1000)),
        toolCalls = ToolCallCodec.encode(listOf(ToolCall("c$callId", "share_photo", "{}"))))
    /** How an old chat keeps a picture the TA sent: a tool line that carries it. */
    private fun sentPhoto(id: Long, callId: Long) = MessageEntity(id, 1, "tool", "", id * 1000,
        toolCallId = "c$callId", note = "发了张照片",
        images = MessageImages.encode(listOf(MessageImage("p$id.jpg", 100, 100))))

    /** Oldest first: which message ids wear the face. */
    private fun faces(messages: List<MessageEntity>) = buildRows(messages).filterIsInstance<ChatRow.Message>()
        .filter { it.showFace && it.message.role != "note" }.sortedBy { it.message.id }.map { it.message.id }

    @Test fun plainWordsWearOneFaceOnTheLastOfThem() {
        assertEquals(listOf(1L, 4L), faces(listOf(user(1), words(2), words(3), words(4))))
    }
    @Test fun aSentPictureAfterTheWordsTakesTheFace() {
        assertEquals(listOf(1L, 5L), faces(listOf(user(1), thought(2, 9), words(3), thought(4, 5), sentPhoto(5, 5))))
    }
    @Test fun wordsAfterASentPictureTakeTheFace() {
        // The words after the generated picture are the last of the run: one face, on them.
        assertEquals(listOf(1L, 5L), faces(listOf(user(1), thought(2, 5), sentPhoto(3, 5), thought(4, 9), words(5))))
    }
    @Test fun aRowOfSentPicturesWearsOneFaceOnTheLast() {
        assertEquals(listOf(1L, 4L), faces(listOf(user(1), thought(2, 3), sentPhoto(3, 3), sentPhoto(4, 3))))
    }
    @Test fun thinkingDoesNotSplitARunOfWords() {
        assertEquals(listOf(1L, 5L), faces(listOf(user(1), thought(2, 9), words(3), thought(4, 9), words(5))))
        // The same words without the thinking in between: no difference.
        assertEquals(listOf(1L, 3L), faces(listOf(user(1), words(2), words(3))))
    }
    @Test fun aNewPictureMessageIsUnchanged() {
        assertEquals(listOf(1L, 4L), faces(listOf(user(1), thought(2, 9), words(3), words(4, photo = true))))
    }
    @Test fun eachFaceStillShowsEveryFace() {
        val messages = listOf(user(1), thought(2, 9), words(3), thought(4, 5), sentPhoto(5, 5))
        val all = buildRows(messages, eachFace = true).filterIsInstance<ChatRow.Message>()
        assertEquals(true, all.all { it.showFace })
    }
    @Test fun aNoticeStillEndsTheRun() {
        val notice = MessageEntity(4, 1, "note", "换了话题", 4000)
        assertEquals(listOf(1L, 3L, 5L), faces(listOf(user(1), words(2), words(3), notice, words(5))))
    }

    /** My own run keeps one face on the last of its words; a picture is its own message. */
    @Test fun myRunWearsOneFaceOnTheLastMessage() {
        assertEquals(listOf(3L), faces(listOf(user(1), user(2), user(3))))
        assertEquals(listOf(3L), faces(listOf(user(1), user(2), user(3, photo = true))))
        assertEquals(listOf(3L), faces(listOf(user(1), user(2, photo = true), user(3))))
    }
    @Test fun aPictureFromMeStillEndsTheTAsRun() {
        // The TA's run keeps its face on its own last bubble; mine is a new run and wears one too.
        assertEquals(listOf(2L, 3L), faces(listOf(words(1), words(2), user(3, photo = true))))
    }
}
