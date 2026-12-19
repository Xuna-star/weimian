package com.cleo.cleos.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 叙事卷的解析。两条路回来的形状都没有写死，所以这里只做「认得出什么就取什么」：
 *
 *  - REST `POST /v1/arcs/search` 回 `{"status":"matched","items":[{id,title,arc_key,…}]}`，
 *    `GET /v1/arcs/{id}/materials` 回一卷用到的素材。
 *  - MCP `find_arc` 回文本块。块头 `[narrative…]` 后面常常直接粘着 `key=value`、没有换行
 *    （和 read_memory 的机器记录一个毛病），所以先把 `]` 和粘连的键值断开，再逐行认字段。
 *
 * 纯解析，不碰网络，方便单测把服务方的真实回包钉在这里。
 */
object NarrativeText {

    private val json = Json { ignoreUnknownKeys = true }

    /** 一卷，还没变成面板上的条目。 */
    data class Arc(
        val id: String = "",
        val title: String = "",
        val body: String = "",
        val date: String = "",
        val status: String = "",
        val arcKey: String = "",
        val revision: String = "",
        val coverColor: String = "",
        val gemColor: String = "",
    )

    /** 列表字段名各家不一样，认得出的都试一遍。 */
    private val LIST_KEYS = listOf("items", "arcs", "results", "data", "list", "narratives")

    /** 素材列表的字段名。 */
    private val MATERIAL_KEYS = listOf("items", "materials", "scenes", "sources", "data", "list")

    /** 素材里放正文的字段，按优先级。服务方 2026-12 起的素材把正文放在 `document.body_md`。 */
    private val TEXT_KEYS =
        listOf("body_md", "text", "content", "body", "quote", "excerpt", "summary", "story")

    /** 一卷里的一件素材：场景或日记。正文已经接在 `object.document` 里。 */
    data class Material(
        val kind: String = "",
        val id: String = "",
        val title: String = "",
        val body: String = "",
        val date: String = "",
    )

    /** 素材标题前面常粘着创作时间（`2026-08-08 15-09-21`），读着像乱码，去掉。 */
    private val TITLE_STAMP = Regex("^\\d{4}-\\d{1,2}-\\d{1,2}([ T]\\d{1,2}[-:]\\d{1,2}([-:]\\d{1,2})?)?\\s*")

    /** 尾部机器记录：正文到此为止。 */
    private val TAIL_META = Regex(
        "(?m)^\\s*(comments|comment_count|bound_sources|source_count|revision|updated_at|" +
            "created_at|recorded_at|status|kind|domain|material_count|next_cursor|total|offset)\\s*:\\s*\\S*\\s*$",
        RegexOption.IGNORE_CASE,
    )

    /** 素材块头：`[1] id=scene:…`。 */
    private val BLOCK_HEAD = Regex("(?m)^\\s*\\[(\\d+)\\]\\s*id=([^\\n]*)")

    /** 正文里那一节「绑定材料快照」的标题。 */
    private val MATERIAL_SNAPSHOT = Regex("(?m)^\\s*#{1,6}\\s*绑定材料快照.*$")

    /** 快照里的清单行：`- scene scene_x content_sha256:…`。 */
    private val MANIFEST_ENTRY = Regex("^\\s*[-*]\\s+(scene|diary)\\s+\\S+\\s+content_sha256\\s*:\\s*\\S*\\s*$")

    private val AFTER_BRACKET = Regex("\\](?=[A-Za-z_])")
    /** 块头：`[narrative]` 或 `[narrative id=… title=…]`。`[narrative_menu]` 是素材清单，不算卷。 */
    private val HEAD = Regex("(?m)^\\s*\\[narrative(?:\\s([^\\]]*))?\\]\\s*$")
    private val LINE = Regex("^\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*[:=]\\s*(.*)$")

    /** 正文标签：出现之后，下面不像字段的行都算正文。 */
    private val BODY_KEYS = setOf("body", "content", "text", "summary", "excerpt", "quote", "正文", "内容")

    /** 认得的字段名；正文里恰好长得像「词: 值」的行不会把它们顶掉。 */
    private val META_KEYS = setOf(
        "id", "arc_id", "narrative_id", "arc_key", "key", "title", "name", "status", "state",
        "revision", "rev", "updated_at", "created_at", "date", "generated_at", "next_tools",
        "materials", "material_count", "count", "total", "type", "kind", "index",
    )

    /**
     * 断开粘连键值时只认白名单里的键名：`a=1 b=2` 要断，而
     * `arc_key: arc:auto:3e1a` 里的值 `arc:auto:…` 不是键，不能断。
     */
    private val GLUED = Regex(
        "(?<=\\S)\\s+(?=(?:${(META_KEYS + BODY_KEYS).joinToString("|")})\\s*[:=])",
        RegexOption.IGNORE_CASE,
    )

    /** 服务方说「没有匹配的卷」，是一句确定的话，不是读失败。 */
    fun isNoMatch(raw: String): Boolean {
        val t = raw.trim()
        return t.startsWith("No matching", ignoreCase = true) ||
            t.contains("没有匹配", ignoreCase = true) ||
            t.contains("未找到", ignoreCase = true) ||
            t.contains("no_match", ignoreCase = true)
    }

    // ---- REST 的 JSON -----------------------------------------------------------------------

    /** 列卷的返回：`items` / `arcs` / `data` / 裸数组都认；一个都认不出就当没有卷。 */
    fun arcs(root: JsonElement): List<Arc> {
        val array = when (root) {
            is JsonArray -> root
            is JsonObject -> listIn(root)
                ?: // 既没有列表字段，本身也不像一卷：空。
                return listOfNotNull((root).arc())
            else -> return emptyList()
        }
        return array.mapNotNull { (it as? JsonObject)?.arc() }
    }

    private fun listIn(o: JsonObject): JsonArray? =
        LIST_KEYS.firstNotNullOfOrNull { key -> o[key] as? JsonArray }
            ?: (o["data"] as? JsonObject)?.let { listIn(it) }

    private fun JsonObject.arc(): Arc? {
        val id = str("id").ifBlank { str("arc_id") }.ifBlank { str("narrative_id") }.ifBlank { str("arc_key") }
        val title = str("title").ifBlank { str("name") }
        if (id.isBlank() && title.isBlank()) return null
        return Arc(
            id = id,
            title = title.ifBlank { "叙事卷" },
            body = str("text").ifBlank { str("content") }.ifBlank { str("body") },
            date = str("date").ifBlank { str("updated_at") }.ifBlank { str("created_at") }.take(10),
            status = str("status").ifBlank { str("state") },
            arcKey = str("arc_key").ifBlank { str("key") },
            revision = str("revision").ifBlank { str("rev") },
            coverColor = str("coverColor").ifBlank { str("cover_color") },
            gemColor = str("gemColor").ifBlank { str("gem_color") },
        )
    }

    /**
     * 一卷的素材。服务方 2026-12 的 `GET /v1/arcs/{id}/materials` 是
     * `{"items":[{"kind":"scene","object":{"document":{"title":…,"body_md":…}}}]}`——
     * 正文埋在 `object.document` 里；早先平铺的 `{title, text}` 也还认。
     */
    fun materialList(root: JsonElement): List<Material> {
        val list = when (root) {
            is JsonArray -> root
            is JsonObject -> MATERIAL_KEYS.firstNotNullOfOrNull { key -> root[key] as? JsonArray }
                ?: JsonArray(listOf(root))
            is JsonPrimitive -> return listOf(Material(body = root.content.trim()))
        }
        return list.mapNotNull { part ->
            when (part) {
                is JsonObject -> part.material()
                is JsonPrimitive -> part.content.trim().takeIf(String::isNotBlank)?.let { Material(body = it) }
                else -> null
            }
        }
    }

    private fun JsonObject.material(): Material? {
        val obj = this["object"] as? JsonObject
        // 读不到的素材（readable=false）服务方不会给正文，别拿标题一行充数。
        if ((obj?.get("readable") as? JsonPrimitive)?.content == "false") return null
        val doc = obj?.get("document") as? JsonObject
        val src = doc ?: obj ?: this
        val body = TEXT_KEYS.firstNotNullOfOrNull { k -> src.str(k).takeIf(String::isNotBlank) }.orEmpty()
        val title = src.str("title").ifBlank { str("title") }
        val id = obj?.str("id").orEmpty().ifBlank { str("id") }.ifBlank { src.str("id") }
        val kind = obj?.str("kind").orEmpty().ifBlank { str("kind") }.ifBlank { src.str("kind") }
        val date = src.str("date").ifBlank { src.str("created_at") }.ifBlank { src.str("updated_at") }.take(10)
        if (body.isBlank() && title.isBlank()) return null
        return Material(kind = kind, id = id, title = title, body = body, date = date)
    }

    /**
     * 素材压成能读的正文。素材第一行常常就是这一卷自己，[selfId] 传进来剔掉。
     * 一件素材一个小标题，场景和日记混在一起也分得清。
     */
    fun materials(root: JsonElement, selfId: String = ""): String =
        joinMaterials(materialList(root).filterNot { selfId.isNotBlank() && it.id == selfId })

    private fun joinMaterials(list: List<Material>): String = list.mapNotNull { m ->
        val head = listOf(cleanTitle(m.title), m.date).filter(String::isNotBlank).joinToString(" · ")
        when {
            m.body.isBlank() && head.isBlank() -> null
            m.body.isBlank() -> "【$head】"
            head.isBlank() -> m.body
            else -> "【$head】\n${m.body}"
        }
    }.joinToString("\n\n").trim()

    /** `read_arc_materials` 的文本形态：`[materials]` 下面一段一件，`[n] id=…` 起头。 */
    fun materialsText(raw: String): String {
        if (isUnavailable(raw)) return ""
        val heads = BLOCK_HEAD.findAll(raw).toList()
        if (heads.isEmpty()) return ""
        return joinMaterials(heads.mapIndexed { i, head ->
            val start = head.range.last + 1
            val end = if (i + 1 < heads.size) heads[i + 1].range.first else raw.length
            val block = raw.substring(start, end)
            Material(
                id = head.groupValues[2].trim(),
                title = fieldOf(block, "title"),
                body = bodyAfter(block),
                date = fieldOf(block, "date").ifBlank { fieldOf(block, "recorded_at").take(10) },
            )
        })
    }

    /**
     * `read_memory` / `read_arc_materials` 一篇的正文：`body:` 之后到尾部机器记录之前。
     * 服务方在 `body:` 后面跟 `comments: 0`、`bound_sources: 0` 这类统计，不能当正文念。
     */
    fun readBody(raw: String): String {
        if (isUnavailable(raw)) return ""
        val text = raw.trim()
        if (text.isEmpty()) return ""
        return dropBookkeeping(bodyAfter(text)).trim()
    }

    /**
     * 服务方把「这一卷绑了哪几件素材」也写进正文，作为最后一节：
     *
     *     ## 绑定材料快照
     *     <!-- managed:narrative-material-membership-v1 -->
     *     - scene scene_legacy_3a57… content_sha256:49d6…
     *
     * 这是给机器对账的，不是故事。整节切掉，连 HTML 注释也不留给界面。
     */
    private fun dropBookkeeping(body: String): String {
        var text = body
        MATERIAL_SNAPSHOT.find(text)?.let { text = text.substring(0, it.range.first) }
        text = text.replace(Regex("(?s)<!--.*?-->"), "")
        return text.lines()
            .filterNot { MANIFEST_ENTRY.matches(it) }
            .joinToString("\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    private fun bodyAfter(block: String): String {
        val at = Regex("(?m)^\\s*body\\s*:").find(block)
        val tail = if (at == null) block else block.substring(at.range.last + 1)
        val cut = TAIL_META.find(tail)
        return (if (cut == null) tail else tail.substring(0, cut.range.first)).trim()
    }

    /** 这一篇记在哪天：`recorded_at` 优先，退到 date / created_at / updated_at。 */
    fun dateOf(raw: String): String {
        val t = raw.trim()
        for (key in listOf("recorded_at", "date", "created_at", "updated_at")) {
            val v = fieldOf(t, key)
            if (v.isNotBlank()) return v.take(10)
        }
        return ""
    }

    private fun fieldOf(block: String, key: String): String =
        Regex("(?m)^\\s*${Regex.escape(key)}\\s*:\\s*(.+)$").find(block)?.groupValues?.get(1)?.trim().orEmpty()

    /** 服务方的「读不到」是一句客气的空话，不能当正文显示。 */
    fun isUnavailable(raw: String): Boolean {
        val t = raw.trim()
        return t.isEmpty() ||
            t.startsWith("Narrative materials unavailable", ignoreCase = true) ||
            t.startsWith("Error executing tool", ignoreCase = true) ||
            t.startsWith("出错了：") ||
            t.contains("status: missing", ignoreCase = true)
    }

    /**
     * 这段正文里有多少个汉字。auto 生成的卷常常只有标题和 `## 来源账` 的骨架，
     * 这种「有字但没有内容」的叙事要认出来，才好退到素材。
     */
    fun proseScore(text: String): Int = text.lines().sumOf { raw ->
        val line = raw.trim()
        when {
            line.isEmpty() -> 0
            line.startsWith("#") -> 0
            line.startsWith("- ") || line.startsWith("* ") -> 0
            line.startsWith("|") -> 0
            else -> line.count { it.code in 0x4E00..0x9FFF }
        }
    }

    /** 卷标题在正文里又当一级标题写了一遍，弹窗上面已经有了，去掉。 */
    fun stripTitleHeading(body: String, title: String): String {
        val lines = body.lines()
        val first = lines.indexOfFirst { it.isNotBlank() }
        if (first < 0 || !lines[first].trimStart().startsWith("#")) return body.trim()
        val heading = lines[first].trimStart().trimStart('#').trim()
        val same = title.isBlank() || heading == title.trim() ||
            heading.contains(title.trim()) || title.trim().contains(heading)
        if (!same) return body.trim()
        return lines.drop(first + 1).joinToString("\n").trim()
    }

    private fun cleanTitle(title: String): String {
        var t = title.trim()
        // 有的标题前面叠了两三个时间戳（`2026-08-08 15-09-21 2026-08-08 …`），一层层剥。
        while (true) {
            val next = t.replace(TITLE_STAMP, "").trim()
            if (next == t || next.isEmpty()) break
            t = next
        }
        return t.ifBlank { title.trim() }
    }

    // ---- MCP 的文本块 -----------------------------------------------------------------------

    /** `find_arc` 的回答。没有块头时整段当一卷，但至少得有个 id 或标题，不然就是别的话。 */
    fun arcs(raw: String): List<Arc> {
        val text = raw.trim()
        if (text.isEmpty() || text.startsWith("出错了：") || isNoMatch(text)) return emptyList()
        // 服务端偶尔把 JSON 直接塞进文本内容里，先按结构读一遍。
        if (text.startsWith("{") || text.startsWith("[")) {
            val el = runCatching { json.parseToJsonElement(text) }.getOrNull()
            if (el != null) {
                val fromJson = arcs(el)
                if (fromJson.isNotEmpty()) return fromJson
            }
        }
        val norm = normalize(text)
        val heads = HEAD.findAll(norm).toList()
        if (heads.isEmpty()) return listOfNotNull(arcOf(norm))
        return heads.mapIndexed { i, head ->
            val start = head.range.last + 1
            val end = if (i + 1 < heads.size) heads[i + 1].range.first else norm.length
            // 块头里也可能带着属性：`[narrative id=… title=…]`。
            arcOf(head.groupValues[1].trim() + "\n" + norm.substring(start, end))
        }.filterNotNull()
    }

    /** `]key=value` 和 `a=1 b=2` 都断成一行一个键，后面才好逐行认。 */
    private fun normalize(raw: String): String =
        raw.replace(AFTER_BRACKET, "]\n").replace(GLUED, "\n")

    private fun arcOf(block: String): Arc? {
        val fields = LinkedHashMap<String, String>()
        val body = StringBuilder()
        var inBody = false
        for (line in block.lines()) {
            val m = LINE.find(line)
            // 正文里不长得像字段的行（中文起头的句子最常见）照样留在正文里。
            if (m == null) {
                if (inBody && line.isNotBlank()) body.append(line.trim()).append('\n')
                continue
            }
            val key = m.groupValues[1].lowercase()
            val value = m.groupValues[2].trim().trim('"', '\'').trim()
            when {
                key in BODY_KEYS -> {
                    inBody = true
                    if (value.isNotEmpty()) body.append(value).append('\n')
                }
                // 正文里恰好长得像「词: 值」的行，留在正文里。
                inBody && key !in META_KEYS -> body.append(line.trim()).append('\n')
                else -> {
                    inBody = false
                    if (value.isNotEmpty() && key !in fields) fields[key] = value
                }
            }
        }
        val id = fields["id"].orEmpty()
            .ifBlank { fields["arc_id"].orEmpty() }
            .ifBlank { fields["narrative_id"].orEmpty() }
            .ifBlank { fields["arc_key"].orEmpty() }
        val title = fields["title"].orEmpty().ifBlank { fields["name"].orEmpty() }
        if (id.isBlank() && title.isBlank()) return null
        return Arc(
            id = id,
            title = title.ifBlank { "叙事卷" },
            body = body.toString().trim(),
            date = fields["date"].orEmpty()
                .ifBlank { fields["updated_at"].orEmpty() }
                .ifBlank { fields["created_at"].orEmpty() }
                .take(10),
            status = fields["status"].orEmpty().ifBlank { fields["state"].orEmpty() },
            arcKey = fields["arc_key"].orEmpty().ifBlank { fields["key"].orEmpty() },
            revision = fields["revision"].orEmpty().ifBlank { fields["rev"].orEmpty() },
        )
    }

    /** 状态码翻成人话，书脊下面那行小字用。 */
    fun statusLabel(status: String): String = when (status.trim().lowercase()) {
        "active", "open", "ongoing", "writing" -> "正在写"
        "completed", "complete", "finished", "done", "closed" -> "已完结"
        "archived", "archive" -> "已归档"
        "draft" -> "草稿"
        "" -> ""
        else -> status
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.content?.takeIf { it != "null" }?.trim().orEmpty()
}
