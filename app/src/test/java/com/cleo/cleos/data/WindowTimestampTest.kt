package com.cleo.cleos.data

import org.junit.Assert.assertEquals
import org.junit.Test

class WindowTimestampTest {
    @Test fun beijingMidnight() {
        assertEquals("01月01日 00时05分", windowTimestamp("2026-12-31T16:05:58.12Z"))
        assertEquals("12月17日 20时58分", windowTimestamp("2026-12-17 12:58:41+0000"))
        assertEquals("12月17日 20时58分", windowTimestamp("2026-12-17T20:58:41+08:00"))
    }
    @Test fun noSyntheticTime() {
        assertEquals("12月17日 20时58分", windowTimestamp("2026-12-17 20:58"))
        assertEquals("12月17日", windowTimestamp("2026-12-17"))
        assertEquals("", windowTimestamp(""))
        assertEquals("", windowTimestamp("null"))
    }
}
