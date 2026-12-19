package com.cleo.cleos.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageSplitterTest {
    @Test
    fun `splits chinese sentences and keeps punctuation`() {
        val parts = MessageSplitter.split("今天很累。早点睡吧！明天见？")
        assertEquals(listOf("今天很累。", "早点睡吧！", "明天见？"), parts)
    }

    @Test
    fun `keeps trailing quotes and repeated marks together`() {
        val parts = MessageSplitter.split("他说「走吧」。真的吗？！好的。")
        assertEquals(listOf("他说「走吧」。", "真的吗？！", "好的。"), parts)
    }

    @Test
    fun `english full stop cuts after a word but not a decimal or abbreviation`() {
        val parts = MessageSplitter.split("I paid 3.14 dollars. Mr. Wang agreed. OK?")
        assertEquals(listOf("I paid 3.14 dollars.", "Mr. Wang agreed.", "OK?"), parts)
    }

    @Test
    fun `does not cut inside a fenced code block`() {
        val text = "看这段。\n```\nval x = 1.0\nprint(x).toString()\n```\n就这样。"
        val parts = MessageSplitter.split(text)
        assertEquals(2, parts.size)
        assertTrue(parts[1].contains("val x = 1.0"))
        assertTrue(parts[1].contains("```"))
    }

    @Test
    fun `keeps overflow in the last bubble`() {
        val text = (1..12).joinToString("") { "第${it}句。" }
        val parts = MessageSplitter.split(text)
        assertEquals(MessageSplitter.MAX_PIECES, parts.size)
        assertEquals(parts.dropLast(1).sumOf { it.length } + parts.last().length, text.length)
        assertTrue(parts.last().contains("第12句。"))
    }

    @Test
    fun `single piece is returned untouched`() {
        val text = " 只有一句话，没有句末标点 "
        assertEquals(listOf(text), MessageSplitter.split(text))
    }
}
