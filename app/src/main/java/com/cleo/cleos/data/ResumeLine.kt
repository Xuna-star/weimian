package com.cleo.cleos.data

/**
 * The `/resume` line Serein's chat gateway understands: it asks the gateway to carry the material
 * picked on its 换窗 page into this turn, so a new window opens with the old one's memory in it.
 *
 * The command may be followed by words on the same line (`/resume 今天好累`), which the gateway
 * passes on as the first thing said in the new window. Anything that only starts with those
 * letters (`/resumeX`) is ordinary text and stays one.
 */
data class ResumeLine(
    /** What was typed after the command, empty when it stood alone. */
    val words: String,
) {
    /**
     * The line as sent to the gateway: the command in its canonical lower case, then the words
     * on the same line. Typing `/RESUME` is still read as the command, but goes out as `/resume`.
     */
    val raw: String get() = if (words.isEmpty()) COMMAND else "$COMMAND $words"

    companion object {
        const val COMMAND = "/resume"

        fun of(text: String): ResumeLine? {
            val line = text.trim()
            if (!line.startsWith(COMMAND, ignoreCase = true)) return null
            val rest = line.substring(COMMAND.length)
            if (rest.isNotEmpty() && !rest.first().isWhitespace()) return null
            return ResumeLine(words = rest.trim())
        }
    }
}
