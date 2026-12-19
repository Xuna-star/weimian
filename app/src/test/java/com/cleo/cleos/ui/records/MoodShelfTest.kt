package com.cleo.cleos.ui.records

import com.cleo.cleos.data.SereinPanel.Entry
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class MoodShelfTest {
    private val today = LocalDate.of(2026, 12, 18)
    private fun item(days: Int) = moodItem(Entry("$days", "正文", "总结", "${today.minusDays(days.toLong())} 08:09", "想念"), today)

    @Test fun ageBoundaries() {
        assertEquals(listOf(0,0,1,1,2,2,3), listOf(0,2,3,6,7,29,30).map { item(it).zone })
        assertEquals("12月18日08时09分", moodDate(item(0).entry.date))
        assertEquals(1, item(0).hue)
    }
    @Test fun slotsAreDistinctAndKeepTheSource() {
        val rows = (0..47).map(::item)
        val shelf = moodSlots(rows, emptySet(), false)
        assertEquals(rows.toSet(), shelf.filterNotNull().toSet())
        assertEquals(rows[0], shelf[5]); assertEquals(rows[3], shelf[11])
        assertEquals(rows[7], shelf[23]); assertEquals(rows[30], shelf[37])
        assertEquals(rows.last(), moodSlots(listOf(rows.last()), setOf(rows.last().key), false)[5])
        assertEquals(rows.last(), moodSlots(listOf(rows.last()), emptySet(), true)[5])
        assertTrue(moodSlots(emptyList(), emptySet(), false).all { it == null })
    }
    @Test fun rejectStaleAndInvalidHits() {
        assertNull(moodHit("bottle:2:5", 3)); assertNull(moodHit("bottle:3:48", 3))
        assertNull(moodHit("opening:0", 3)); assertNull(moodHit(null, 3))
        assertEquals(47, moodHit("bottle:3:47", 3))
    }
}
