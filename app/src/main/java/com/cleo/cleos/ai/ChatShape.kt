package com.cleo.cleos.ai

/**
 * How much of the OpenAI shape a request is allowed to use.
 *
 * Most services take the whole of it. Some — relays that translate to another provider's own
 * format behind a strict validator — turn the whole request down over one part of it, and their
 * complaint names neither the part nor the field: "the upstream rejected the request, check the
 * configured provider supports the submitted inputs". Nothing in that says what to change, so
 * the only way through is to send less and see.
 *
 * [FULL] is what the app has always sent. A turn that called tools goes back with
 * `content: null` and, when the model kept its thinking, with `reasoning_content` beside it.
 * Neither is part of the Anthropic shape, and a relay that forwards to it can refuse both.
 * [LEAN] states an empty turn as `""` and leaves the thinking out. [FLAT] writes the tool turn
 * out as plain words — no `tool_calls`, no "tool" role — which is what a relay that has no
 * notion of tools at all can still read as a conversation.
 *
 * Each step drops something the conversation does not strictly need; none of them changes what
 * the person sees. The step reached is remembered per address for the run of the app, so a
 * relay is only walked down this ladder once.
 */
internal object ChatShape {
    const val FULL = 0
    const val LEAN = 1
    const val FLAT = 2
    /** Last resort: the system prompt and the last thing the person said, nothing else. */
    const val BARE = 3

    /** The last step: when this one is refused too, the refusal is the service's own answer. */
    const val LAST = BARE

    /** What `"tool"` results say when they are written out as words instead of a turn of their own. */
    private const val TOOL_SAID = "（工具返回："
    private const val CALL_SAID = "（这一轮调用了工具："

    /**
     * [messages] cut down to what any endpoint can read: the system prompt and the last thing
     * the person said. A relay that turns down every history with a tool turn in it — saying
     * only that it declined — will still take this, and answering with less memory beats
     * answering with an error.
     */
    fun bare(messages: List<ApiMessage>): List<ApiMessage> {
        val system = messages.filter { it.role == "system" }
        val last = messages.lastOrNull { it.role == "user" }
            ?: return system + messages.takeLast(1)
        val said = last.content.takeUnless { it.isBlank() && last.images.isEmpty() } ?: "（继续）"
        return system + last.copy(content = said)
    }

    /**
     * [messages] with every tool turn written as plain conversation: the calls into the
     * assistant's own words, each result into the person's, since that is whose turn carried
     * the question. Neighbouring turns of the same role are joined, which the flat shape has to
     * do anyway — two "user" turns in a row is the very thing some endpoints reject.
     */
    fun flatToolTurn(messages: List<ApiMessage>): List<ApiMessage> {
        val out = ArrayList<ApiMessage>(messages.size)
        fun add(m: ApiMessage) {
            val last = out.lastOrNull()
            if (last != null && last.role == m.role && m.role != "system" &&
                last.toolCalls.isEmpty() && m.toolCalls.isEmpty()) {
                out[out.lastIndex] = last.copy(
                    content = listOf(last.content, m.content).filter { it.isNotBlank() }.joinToString("\n\n"),
                )
            } else {
                out += m
            }
        }
        for (m in messages) {
            when {
                m.toolCalls.isNotEmpty() -> add(
                    ApiMessage(
                        "assistant",
                        listOf(m.content, CALL_SAID + m.toolCalls.joinToString("；") { "${it.name}（${it.arguments}）" } + "）")
                            .filter { it.isNotBlank() }
                            .joinToString("\n"),
                    ),
                )
                m.role == "tool" -> add(ApiMessage("user", TOOL_SAID + m.content + "）"))
                else -> add(m)
            }
        }
        return out
    }
}
