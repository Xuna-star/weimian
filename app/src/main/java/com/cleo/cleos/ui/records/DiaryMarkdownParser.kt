package com.cleo.cleos.ui.records

/* ── 日记正文的 Markdown 解析 ────────────────────────────────────────────
 * 只做“日记里真会写”的那部分：标题、粗斜体、删除线、行内代码、代码块、
 * 有序/无序列表、引用、分隔线、链接。不做表格和图片。
 * 纯 Kotlin，不依赖 Compose，方便离线跑用例。
 */

internal sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Para(val text: String) : MdBlock
    data class Item(
        val level: Int,
        val ordered: Boolean,
        val number: Int,
        val checked: Boolean?,
        val text: String,
    ) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Code(val text: String) : MdBlock
    data object Rule : MdBlock
}

/** 一段带行内样式的文字。链接单独记下地址，渲染时再决定点不点得动。 */
internal data class MdSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val strike: Boolean = false,
    val code: Boolean = false,
    val link: String? = null,
)

internal object DiaryMd {
    private val heading = Regex("""^ {0,3}(#{1,6})[ \t]+(.*?)[ \t]*#*[ \t]*$""")
    private val fence = Regex("""^ {0,3}(`{3,}|~{3,})[ \t]*([^`]*)$""")
    private val rule = Regex("""^ {0,3}(?:(?:-[ \t]*){3,}|(?:_[ \t]*){3,}|(?:\*[ \t]*){3,})$""")
    private val quote = Regex("""^ {0,3}>[ \t]?(.*)$""")
    private val bullet = Regex("""^( {0,9})([-*+])[ \t]+(.*)$""")
    private val ordered = Regex("""^( {0,9})(\d{1,3})[.)][ \t]+(.*)$""")
    private val task = Regex("""^\[([ xX])\][ \t]+(.*)$""")

    fun parse(source: String): List<MdBlock> {
        val text = source.replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    ")
        if (text.isBlank()) return emptyList()
        val lines = text.split('\n')
        val out = mutableListOf<MdBlock>()
        val para = mutableListOf<String>()
        val quoted = mutableListOf<String>()

        fun flushPara() {
            if (para.isEmpty()) return
            val joined = para.joinToString("\n").trim()
            if (joined.isNotEmpty()) out += MdBlock.Para(joined)
            para.clear()
        }

        fun flushQuote() {
            if (quoted.isEmpty()) return
            out += MdBlock.Quote(quoted.joinToString("\n").trim())
            quoted.clear()
        }

        fun flushAll() { flushPara(); flushQuote() }

        var i = 0
        while (i < lines.size) {
            val raw = lines[i]
            val line = raw.trimEnd()

            // 围栏代码块：里面一个字都不解析。
            val open = fence.find(line)
            if (open != null) {
                flushAll()
                val marker = open.groupValues[1]
                val body = StringBuilder()
                i++
                while (i < lines.size) {
                    val cur = lines[i].trimEnd()
                    if (cur.trimStart().startsWith(marker) && cur.trimStart().trim().all { it == marker[0] }) break
                    body.append(lines[i]).append('\n')
                    i++
                }
                if (i < lines.size) i++ // 跳过闭合围栏
                out += MdBlock.Code(body.toString().trimEnd('\n'))
                continue
            }

            if (line.isBlank()) {
                flushAll()
                i++
                continue
            }

            val h = heading.find(line)
            if (h != null) {
                flushAll()
                out += MdBlock.Heading(h.groupValues[1].length, h.groupValues[2].trim())
                i++
                continue
            }

            if (rule.matches(line)) {
                flushAll()
                out += MdBlock.Rule
                i++
                continue
            }

            val q = quote.find(line)
            if (q != null) {
                flushPara()
                quoted += q.groupValues[1]
                i++
                continue
            }

            val b = bullet.find(line)
            val o = if (b == null) ordered.find(line) else null
            if (b != null || o != null) {
                flushAll()
                val indent = (b ?: o)!!.groupValues[1].length
                val level = (indent / 2).coerceIn(0, 3)
                val body = (b ?: o)!!.groupValues[3]
                val checked = task.find(body)?.let { it.groupValues[1].lowercase() == "x" }
                val cleaned = if (checked != null) task.find(body)!!.groupValues[2] else body
                out += MdBlock.Item(
                    level = level,
                    ordered = o != null,
                    number = o?.groupValues?.get(2)?.toIntOrNull() ?: 0,
                    checked = checked,
                    text = cleaned,
                )
                i++
                continue
            }

            // 普通行：接在段落后，保留换行（日记里换行就是意思）。
            flushQuote()
            para += line.trim()
            i++
        }
        flushAll()
        return out
    }

    /** 行内样式。depth 限制嵌套，防止 `****` 之类把自己绕进去。 */
    fun spans(source: String, depth: Int = 0): List<MdSpan> {
        if (source.isEmpty()) return emptyList()
        if (depth > 4) return listOf(MdSpan(source))
        val out = mutableListOf<MdSpan>()
        val buf = StringBuilder()

        fun flush() {
            if (buf.isNotEmpty()) {
                out += MdSpan(buf.toString())
                buf.clear()
            }
        }

        var i = 0
        while (i < source.length) {
            val c = source[i]
            when {
                c == '\\' && i + 1 < source.length && source[i + 1] in "\\`*_{}[]()#+-.!~|>" -> {
                    buf.append(source[i + 1]); i += 2
                }

                c == '`' -> {
                    val j = source.indexOf('`', i + 1)
                    if (j > i + 1) {
                        flush(); out += MdSpan(source.substring(i + 1, j), code = true); i = j + 1
                    } else {
                        buf.append(c); i++
                    }
                }

                c == '[' -> {
                    val close = closingBracket(source, i)
                    if (close > 0 && close + 1 < source.length && source[close + 1] == '(') {
                        val end = closingParen(source, close + 2)
                        if (end > 0) {
                            val label = source.substring(i + 1, close)
                            val url = source.substring(close + 2, end).trim().substringBefore(' ')
                            if (isSafeLink(url)) {
                                flush()
                                out += spans(label, depth + 1).map { it.copy(link = url) }
                                i = end + 1
                                continue
                            }
                        }
                    }
                    buf.append(c); i++
                }

                c == '*' || c == '_' || c == '~' -> {
                    val run = delimiterRun(source, i)
                    val marker = run.text
                    // `_` 出现在词中（snake_case）不当强调；开标记后面紧跟空白也不算（3 * 4）。
                    val opensWord = c != '_' || i == 0 || !source[i - 1].isLetterOrDigit()
                    val opensHere = source.getOrNull(i + marker.length)?.isWhitespace() != true
                    val close = if (marker.isNotEmpty() && opensWord && opensHere) matchingMarker(source, i, marker) else -1
                    if (close > 0) {
                        val inner = source.substring(i + marker.length, close)
                        if (inner.isNotBlank()) {
                            flush()
                            val bold = marker.length >= 2 && marker[0] != '~'
                            val strike = marker[0] == '~'
                            out += spans(inner, depth + 1).map {
                                when {
                                    strike -> it.copy(strike = true)
                                    marker.length >= 3 -> it.copy(bold = true, italic = true)
                                    bold -> it.copy(bold = true)
                                    else -> it.copy(italic = true)
                                }
                            }
                            i = close + marker.length
                            continue
                        }
                    }
                    buf.append(c); i++
                }

                else -> {
                    buf.append(c); i++
                }
            }
        }
        flush()
        return out
    }

    private fun delimiterRun(s: String, at: Int): MdSpan {
        val c = s[at]
        var n = 1
        while (at + n < s.length && s[at + n] == c && n < 3) n++
        // 只有单个 ~ 不构成删除线。
        if (c == '~' && n < 2) return MdSpan("")
        return MdSpan(s.substring(at, at + n))
    }

    /** 找到配对的定界符；找不到返回 -1。强调不跨行，跨行的 `**` 一律当普通字符。 */
    private fun matchingMarker(s: String, at: Int, marker: String): Int {
        val start = at + marker.length
        var j = start
        while (j <= s.length - marker.length) {
            val k = s.indexOf(marker, j)
            if (k < 0) return -1
            // 先撞到换行就说明这段强调没闭合，不要越界去和下一行配对。
            val nl = s.indexOf('\n', j)
            if (nl in 0..<k) return -1
            val before = s.getOrNull(k - 1)
            val after = s.getOrNull(k + marker.length)
            val paired = before != null && !before.isWhitespace() && k > start - 1
            val wordOk = marker[0] != '_' || after == null || !after.isLetterOrDigit()
            if (paired && wordOk) return k
            j = k + 1
        }
        return -1
    }

    private fun closingBracket(s: String, open: Int): Int {
        var depth = 0
        var i = open
        while (i < s.length) {
            when (s[i]) {
                '\\' -> i++
                '[' -> depth++
                ']' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return -1
    }

    private fun closingParen(s: String, from: Int): Int {
        var i = from
        while (i < s.length) {
            when (s[i]) {
                '\\' -> i++
                ')' -> return i
            }
            i++
        }
        return -1
    }

    fun isSafeLink(url: String): Boolean {
        val u = url.trim().lowercase()
        return (u.startsWith("http://") && u.length > 7) || (u.startsWith("https://") && u.length > 8)
    }
}
