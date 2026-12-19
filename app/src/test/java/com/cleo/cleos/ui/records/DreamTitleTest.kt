package com.cleo.cleos.ui.records

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DreamTitleTest {
    @Test fun openingAndReadingCarryTheRecordIndex() {
        assertEquals(DreamTitle("opening", 0), parseDreamTitle("opening:0"))
        assertEquals(DreamTitle("reading", 11), parseDreamTitle("reading:11"))
    }

    @Test fun plainPhasesStayIndexFree() {
        listOf("loading", "ready", "closing", "failed").forEach { phase ->
            assertEquals(DreamTitle(phase), parseDreamTitle(phase))
        }
    }

    @Test fun invalidTitlesAreIgnored() {
        assertNull(parseDreamTitle(null))
        assertNull(parseDreamTitle(""))
        assertNull(parseDreamTitle("reading:"))
        assertNull(parseDreamTitle("reading:-1"))
        assertNull(parseDreamTitle("reading:12"))
        assertNull(parseDreamTitle("opening:x"))
        assertNull(parseDreamTitle("other:2"))
    }
}
