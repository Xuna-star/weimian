package com.cleo.cleos.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The person's own thinking for one message, written in one box and read by the TA with that
 * turn. It runs the opposite way from the TA's thinking: that one is written by a model for the
 * person; this one is written by the person for the model, so the answer can pick up what the
 * words alone do not say. It stays on the message to be shown back above the bubble.
 */
@Serializable
data class UserThought(val think: String = "") {
    val hasSomething: Boolean get() = think.isNotBlank()
}

object UserThoughts {
    /** Long enough for a real explanation, short enough not to crowd the turn. */
    const val MAX = 400

    private val json = Json { ignoreUnknownKeys = true }

    /** One paragraph: a note is read, not quoted, so line breaks only cost tokens. */
    fun clean(text: String): String =
        text.trim().replace(Regex("\\s*\\n\\s*"), " ").take(MAX)

    fun normalize(t: UserThought): UserThought = UserThought(clean(t.think))

    /** Null when nothing was written, so an empty draft never touches the row. */
    fun encode(t: UserThought): String? {
        val n = normalize(t)
        return if (n.hasSomething) json.encodeToString(UserThought.serializer(), n) else null
    }

    fun decode(raw: String?): UserThought? {
        if (raw.isNullOrBlank()) return null
        return runCatching { json.decodeFromString(UserThought.serializer(), raw) }
            .getOrNull()?.let(::normalize)?.takeIf { it.hasSomething }
    }

    /**
     * The block the model reads, placed above the person's own words. Wrapped in the tag models
     * already treat as a thinking block, so it lands in the reasoning side of the turn instead of
     * the spoken side: the TA reads it as the person's own chain of thought and answers the line
     * under it, never quoting this back.
     */
    fun forModel(t: UserThought): String {
        val body = t.think.trim()
        if (body.isEmpty()) return ""
        return "<think>$body</think>\n"
    }

    /** One line for the bar above the input: what was written, cut short. */
    fun preview(t: UserThought, limit: Int = 24): String {
        val body = t.think.trim()
        return if (body.length <= limit) body else body.take(limit) + "…"
    }
}
