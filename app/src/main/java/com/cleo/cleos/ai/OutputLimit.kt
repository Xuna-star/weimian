package com.cleo.cleos.ai

/**
 * How much room a reply is given, and what to do when a service turns that number down.
 *
 * The request has always left this out, and most services then answer with something of their
 * own: DeepSeek and OpenAI give a generous default, so nobody noticed. A relay is free to pick
 * its own, and more than one picks a very small one — a reply that reads as finished, cut off
 * mid-sentence at two hundred tokens, arriving with `finish_reason: length`. Stating the limit
 * is the only way to stop paying for somebody else's default.
 *
 * The first number is a share of the model's stated window rather than a constant: a service
 * that keeps a small window cannot honour eight thousand output tokens out of it. When a
 * service turns the number down anyway — some cap it well below what they advertise — the ask
 * is halved and tried again, down to [FLOOR]; below that the field is dropped and the service's
 * own default is accepted, which is where this started.
 */
internal object OutputLimit {
    /** An eighth of the window: room for a long reply, never the whole thing. */
    const val SHARE = 8

    /** No point asking for less than this: a reply of a few sentences already fills it. */
    const val FLOOR = 256

    /** What to ask for first, from the window the person said the model has; 0 leaves it unstated. */
    fun initial(window: Int): Int = if (window <= 0) 0 else (window / SHARE).coerceIn(1_024, 8_192)

    /** The next thing to try after [current] was turned down; null means stop asking altogether. */
    fun next(current: Int): Int? = (current / 2).takeIf { it >= FLOOR }

    /**
     * Whether a refusal is about this field rather than about something else.
     *
     * A service that rejects `max_tokens` says so in its own words, and those words are not
     * standardised. What is reliable is the field's name appearing beside a complaint. A
     * context-length error can mention the field too, and halving is the wrong answer there —
     * but it is also harmless, because the retry either succeeds or fails the same way and the
     * number runs out before anything is lost.
     */
    fun turnedDown(body: String): Boolean {
        val lower = body.lowercase()
        if ("max_tokens" !in lower && "max_completion_tokens" !in lower) return false
        return COMPLAINTS.any { it in lower }
    }

    private val COMPLAINTS = listOf(
        "unsupported", "unknown", "unrecognized", "invalid", "not supported",
        "exceed", "greater than", "less than", "at most", "maximum", "out of range", "range",
        "must be", "too large", "too big",
        "不支持", "非法", "无效", "超出", "参数", "上限",
    )
}
