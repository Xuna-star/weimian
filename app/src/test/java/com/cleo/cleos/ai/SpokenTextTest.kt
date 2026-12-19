package com.cleo.cleos.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpokenTextTest {
    @Test fun identicalTextIsRepeated() {
        assertTrue(SpokenText.repeatsSpoken("晚安，做个好梦。", listOf("晚安，做个好梦。")))
    }

    @Test fun whitespaceAndPunctuationDoNotHideTheRepeat() {
        assertTrue(SpokenText.repeatsSpoken(" 好的，我马上去。\n", listOf("好的 我马上去")))
    }

    @Test fun joinedPiecesMatchOnePreamble() {
        assertTrue(SpokenText.repeatsSpoken("第一句。第二句！", listOf("第一句。", "第二句！")))
    }

    @Test fun aDifferentPreambleIsKept() {
        assertFalse(SpokenText.repeatsSpoken("等我查一下。", listOf("帮你查到了，明天有雨。")))
        assertFalse(SpokenText.repeatsSpoken("好的", listOf("明天有雨，记得带伞。")))
    }

    @Test fun emptySidesAreNotRepeats() {
        assertFalse(SpokenText.repeatsSpoken("", listOf("晚安")))
        assertFalse(SpokenText.repeatsSpoken("晚安", emptyList()))
        assertFalse(SpokenText.repeatsSpoken("...", listOf("晚安")))
    }
}
