package com.cleo.cleos.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The request never used to state how long a reply may be, so the service's own default decided.
 * A relay's default can be small: the reply arrives complete-looking, cut at two hundred tokens,
 * with `finish_reason: length`. These tests hold the two ends of the answer — the number that
 * goes out, and what happens when a service turns it down.
 */
class OutputLimitTest {

    @Test
    fun theRequestStatesHowLongAReplyMayBe() {
        val plain = requestBody("m", listOf(ApiMessage("user", "在吗")), emptyList())
        // Nothing stated: the service decides, which is where a small default gets in.
        assertFalse("max_tokens" in plain)

        val stated = requestBody("m", listOf(ApiMessage("user", "在吗")), emptyList(), maxTokens = 8_192)
        assertEquals(8_192, stated["max_tokens"]!!.toString().toInt())

        // Zero is the setting's way of saying "don't state one".
        assertFalse("max_tokens" in requestBody("m", listOf(ApiMessage("user", "在吗")), emptyList(), maxTokens = 0))
    }

    @Test
    fun theAskIsAShareOfTheWindowTheModelIsSaidToHave() {
        // 128k, the app's default: an eighth is 16k, capped at 8k — a long reply, not the window.
        assertEquals(8_192, OutputLimit.initial(128_000))
        assertEquals(8_192, OutputLimit.initial(256_000))
        assertEquals(4_096, OutputLimit.initial(32_768))
        // A small window cannot honour 8k of output out of itself.
        assertEquals(1_024, OutputLimit.initial(8_000))
        assertEquals(1_024, OutputLimit.initial(2_000))
        // Unknown window: say nothing rather than guess a number that may not fit.
        assertEquals(0, OutputLimit.initial(0))
    }

    @Test
    fun aNumberTurnedDownIsHalvedUntilThereIsNothingLeftToAsk() {
        assertEquals(4_096, OutputLimit.next(8_192))
        assertEquals(1_024, OutputLimit.next(2_048))
        // Below the floor the field is dropped altogether: the service's default comes back.
        assertEquals(256, OutputLimit.next(512))
        assertNull(OutputLimit.next(256))
        assertNull(OutputLimit.next(100))
    }

    @Test
    fun onlyAComplaintAboutThisFieldCounts() {
        assertTrue(OutputLimit.turnedDown("""{"error":{"message":"Unsupported parameter: 'max_tokens'","param":"max_tokens","code":"unsupported_parameter"}}"""))
        assertTrue(OutputLimit.turnedDown("""{"error":{"message":"max_tokens must be less than or equal to 4096"}}"""))
        assertTrue(OutputLimit.turnedDown("""{"error":{"message":"参数非法","param":"max_tokens"}}"""))

        // Named but not refused: a context overflow mentions limits without turning this down.
        assertFalse(OutputLimit.turnedDown("""{"error":{"code":"context_length_exceeded","message":"This model's maximum context length is 128000 tokens."}}"""))
        // Refused, but a different field: halving the output limit would fix nothing.
        assertFalse(OutputLimit.turnedDown("""{"error":{"message":"Unsupported parameter: 'reasoning_effort'","param":"reasoning_effort"}}"""))
        assertFalse(OutputLimit.turnedDown(""))
    }
}
