package com.cleo.cleos.ai

/**
 * Whether a reply's ordinary text is just the same words the model is also sending through a
 * speaking tool (send_message / send_voice). Some models write the message under `content` and
 * then call the tool with the same text; stored as it comes, that becomes two bubbles and the
 * thinking that came with it is kept on both rows, so one message looks answered twice.
 */
internal object SpokenText {
    private fun compact(text: String): String = text.filter { it.isLetterOrDigit() }.lowercase()

    fun repeatsSpoken(preamble: String, spoken: List<String>): Boolean {
        val said = compact(preamble)
        if (said.isEmpty()) return false
        val sent = spoken.map(::compact).filter { it.isNotEmpty() }
        if (sent.isEmpty()) return false
        return sent.any { it == said } || sent.joinToString("") == said
    }
}
