package com.cleo.cleos.ai

/**
 * Cuts one finished reply into chat bubbles at sentence-ending punctuation.
 *
 * A fenced code block is kept whole: a full stop inside code is not the end of a sentence.
 * English full stops only cut after a word of at least three letters followed by space, so
 * "3.14" and "Mr. Wang" stay intact. Nothing is dropped: when there are more pieces than
 * [MAX_PIECES], the overflow stays in the last bubble.
 */
internal object MessageSplitter {
    const val MAX_PIECES = 8

    private val end = setOf('。', '！', '？', '；', '…', '!', '?')
    private val closers = setOf('”', '’', '」', '』', '）', ')', '】', '》', '"', '\'')

    fun split(text: String): List<String> {
        val src = text.trim()
        if (src.isEmpty()) return listOf(text)

        val out = ArrayList<String>()
        val current = StringBuilder()
        var fenced = false
        // Where the current English word began: "Mr." is an abbreviation, "hello." a sentence.
        var wordStart = 0
        var i = 0
        while (i < src.length) {
            val c = src[i]
            if (c == '`' && i + 2 < src.length && src[i + 1] == '`' && src[i + 2] == '`' && (i == 0 || src[i - 1] == '\n')) {
                fenced = !fenced
                current.append("```")
                i += 3
                continue
            }
            current.append(c)
            val boundary = !fenced && when {
                c in end -> true
                c == '.' && i + 1 < src.length && src[i + 1].isWhitespace() &&
                    (i == 0 || !src[i - 1].isDigit()) && i - wordStart >= 3 -> true
                else -> false
            }
            if (boundary) {
                // A closing quote or a run like "？！" belongs to the sentence just ended.
                while (i + 1 < src.length && (src[i + 1] in closers || src[i + 1] in end)) {
                    current.append(src[++i])
                }
                val piece = current.toString().trim()
                if (piece.isNotEmpty()) out += piece
                current.setLength(0)
            }
            if (c.isLetterOrDigit() || c == '_') Unit else wordStart = i + 1
            i++
        }
        current.toString().trim().takeIf { it.isNotEmpty() }?.let(out::add)
        if (out.size <= 1) return listOf(text)
        if (out.size <= MAX_PIECES) return out
        return out.subList(0, MAX_PIECES - 1) + listOf(out.subList(MAX_PIECES - 1, out.size).joinToString(""))
    }
}
