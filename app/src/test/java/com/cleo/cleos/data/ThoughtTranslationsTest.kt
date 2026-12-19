package com.cleo.cleos.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** One Chinese word inside an English thought must not turn the request into English-to-English. */
class ThoughtTranslationsTest {
    @Test
    fun anEnglishThoughtWithOneChineseWordStillGoesToChinese() {
        assertEquals("zh-CN", ThoughtTranslations.target("I should check 天气 first"))
        assertEquals("zh-CN", ThoughtTranslations.target("Maybe ask 晚晚 about 杭州 tomorrow"))
        assertEquals("zh-CN", ThoughtTranslations.target("Hello"))
        assertEquals("zh-CN", ThoughtTranslations.target(""))
    }

    @Test
    fun aThoughtWrittenMostlyInChineseStillGoesToEnglish() {
        assertEquals("en", ThoughtTranslations.target("我应该先看看天气，再决定去不去杭州。"))
        assertEquals("en", ThoughtTranslations.target("对方说的是真的吗"))
    }

    @Test
    fun aMixedThoughtFollowsTheLanguageMostOfItIsWrittenIn() {
        assertEquals("zh-CN", ThoughtTranslations.target("我想说的是 sorry, I cannot make it today"))
        assertEquals("en", ThoughtTranslations.target("今天天气很好，我们出去吧 should go"))
    }
}
