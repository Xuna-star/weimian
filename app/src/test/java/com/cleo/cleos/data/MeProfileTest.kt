package com.cleo.cleos.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeProfileTest {
    @Test
    fun anEmptyProfileSaysNothingAtAll() {
        assertTrue(MeProfile().isBlank)
        assertNull(MeProfile().said())
        assertNull(MeProfile().summary())
    }

    @Test
    fun theLineIsOneParagraphOfFactsEndingWithTheBrake() {
        val said = MeProfile(nickname = " 晚晚 ", birthMonth = 3, birthDay = 14, city = "杭州", stage = MeStage.WORK).said()
        assertEquals(
            "关于和你说话的人：叫对方「晚晚」就可以；对方的生日是 3 月 14 日；对方住在杭州；对方已经在上班。" +
                "这些是对方自己说的，自然用上，不要逐条提起。",
            said,
        )
    }

    @Test
    fun anImpossibleDayIsLeftOutRatherThanWrittenDown() {
        // 2 月 31 日 is a day the calendar does not have; saying nothing beats saying nonsense.
        assertNull(MeProfile(birthMonth = 2, birthDay = 31).birthday())
        assertNull(MeProfile(birthMonth = 13, birthDay = 1).birthday())
        assertEquals("2 月 3 日", MeProfile(birthMonth = 2, birthDay = 3).birthday())
    }

    @Test
    fun theirOwnWordsAreClosedWithAStopAndKeepTheirOwnPunctuation() {
        assertTrue(MeProfile(about = "喜欢雨天").said()!!.contains("这样介绍自己：喜欢雨天。"))
        assertTrue(MeProfile(about = "喜欢雨天！").said()!!.contains("这样介绍自己：喜欢雨天！这些"))
    }

    @Test
    fun normalizationDropsTheHalfFilledBirthdayAndTrims() {
        val me = MeProfile.normalized(
            MeProfile(
                nickname = "  晚晚  ",
                birthMonth = 5,
                birthDay = 0,
                city = "  杭州 ",
                stage = "nonsense",
                about = "  怕冷  ",
            ),
        )
        assertEquals("晚晚", me.nickname)
        assertEquals("杭州", me.city)
        // A month without a day is not a birthday, and must not be stored as one.
        assertEquals(0, me.birthMonth)
        assertEquals(0, me.birthDay)
        assertEquals("", me.stage)
        assertEquals("怕冷", me.about)
        assertEquals("叫晚晚 · 住在杭州", me.summary())
    }

    @Test
    fun everyStageThatIsOfferedCanBeSaid() {
        for (id in MeStage.ALL) {
            val label = MeStage.label(id)
            assertTrue("chip for $id", !label.isNullOrBlank())
            assertTrue("line for $id", MeStage.saying(id)!!.startsWith("对方"))
        }
        assertFalse(MeProfile(stage = MeStage.SCHOOL).said()!!.contains("叫对方"))
    }
}
