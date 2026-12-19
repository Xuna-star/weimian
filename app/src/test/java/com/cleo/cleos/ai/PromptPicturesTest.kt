package com.cleo.cleos.ai

import org.junit.Assert.assertEquals
import org.junit.Test

/** Which picture messages travel with a request, newest first. */
class PromptPicturesTest {
    private fun carried(vararg counts: Int) = Prompt.carried(counts.toList())

    @Test fun aFullBatchOfTwelveIsCarriedWhole() {
        // The thing this rule exists for: twelve at once used to exceed the budget and be
        // dropped entire, so the model answered twelve fresh pictures having seen none.
        assertEquals(listOf(0), carried(12))
        assertEquals(listOf(0), carried(Prompt.MAX_SEND_IMAGES))
        assertEquals(listOf(0), carried(5))
    }

    @Test fun smallMessagesStillShareTheRunningBudget() {
        assertEquals(listOf(0, 1), carried(2, 2, 2))
        assertEquals(listOf(0), carried(2, 3, 1))
        assertEquals(listOf(0, 1), carried(1, 3, 1))
        assertEquals(listOf(0, 1, 2), carried(1, 2, 1, 1))
    }

    @Test fun messagesWithoutPicturesAreSkippedNotStoppingTheRun() {
        assertEquals(listOf(1, 2), carried(0, 1, 3))
        assertEquals(listOf(0), carried(5, 0, 2))
        assertEquals(emptyList<Int>(), carried(0, 0))
        assertEquals(emptyList<Int>(), carried())
    }

    @Test fun whatABigBatchUsesBeyondTheBudgetComesOutOfOlderMessages() {
        assertEquals(listOf(0), carried(12, 1))
        assertEquals(listOf(0), carried(12, 12))
    }
}
