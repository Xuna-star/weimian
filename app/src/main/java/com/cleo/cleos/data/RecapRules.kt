package com.cleo.cleos.data

import kotlinx.serialization.Serializable

/**
 * One 总结小节 of the 前情提要: the rules the model folds the chat by, kept as data.
 *
 * The sections are a list, and the prompt is rebuilt from that list every time — never edited
 * inside a finished prompt string, where a section's end is only marked by the next one's
 * heading and turning one off takes the ones after it along.
 *
 * Nothing is built in. What a recap should keep is the person's to say, so the list starts
 * empty; a section with no words of its own is left out, which makes an empty list and a list
 * of blank sections say the same thing.
 */
@Serializable
data class RecapSection(
    /** Which section this is, for the list it sits in. */
    val id: String = "",
    val enabled: Boolean = true,
    /** What the section is called, written 【】 around it in the prompt. */
    val title: String = "",
    /** What the model should do for this section. */
    val instruction: String = "",
) {
    /** A section with no words of its own says nothing, so it is not put into the prompt. */
    val saysAnything: Boolean get() = title.isNotBlank() || instruction.isNotBlank()
}

object RecapRules {
    /** How many sections one recap may have, and how much each may say. */
    const val MAX_SECTIONS = 20
    const val TITLE_MAX = 60
    const val INSTRUCTION_MAX = 2_000

    /** What the one rule over all the sections may say: the layer above them, as Operit has. */
    const val RULE_MAX = 4_000

    /** What is kept: no more than the caps, each one identified. */
    fun normalized(sections: List<RecapSection>): List<RecapSection> =
        sections.take(MAX_SECTIONS).mapIndexed { i, s ->
            s.copy(
                id = s.id.ifBlank { "section-$i" },
                title = s.title.take(TITLE_MAX),
                instruction = s.instruction.take(INSTRUCTION_MAX),
            )
        }
}

/**
 * When the older messages are folded into the recap.
 *
 * [COUNT] is a number of messages: the window always looks the same, whatever the text in it
 * costs. [CONTEXT] is a share of the model's context window: the window grows while the two are
 * saying little and is folded sooner while they are saying a lot, which is what the model is
 * actually limited by. Both are kept, because a short "嗯" and a pasted chapter are not the same
 * amount of chat, and only one of those two measures knows that.
 */
object RecapTrigger {
    const val COUNT = "count"
    const val CONTEXT = "context"

    const val PERCENT_MIN = 40
    const val PERCENT_MAX = 95
    const val PERCENT_DEFAULT = 70

    /** Context windows the person can pick from: the ones models actually come with. */
    val WINDOWS = listOf(8_000, 16_000, 32_000, 64_000, 128_000, 200_000, 256_000, 1_000_000)
    const val WINDOW_DEFAULT = 128_000

    fun normalized(raw: String?): String = if (raw == CONTEXT) CONTEXT else COUNT

    /** "128k", "1M": what the list shows. */
    fun label(window: Int): String = when {
        window >= 1_000_000 -> "${window / 1_000_000}M"
        window % 1000 == 0 -> "${window / 1000}k"
        else -> window.toString()
    }
}
