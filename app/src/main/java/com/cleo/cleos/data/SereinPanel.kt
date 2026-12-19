package com.cleo.cleos.data

import com.cleo.cleos.ai.McpHub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/** Window cards and their native reader share the same precision. Never invent midnight. */
internal fun dreamTime(raw: String): String {
    val iso = raw.trim().replaceFirst(' ', 'T').replace(Regex("([+-]\\d{2})(\\d{2})$"), "$1:$2")
    val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", java.util.Locale.CHINA)
    return runCatching { OffsetDateTime.parse(iso).withOffsetSameInstant(ZoneOffset.ofHours(8)).format(fmt) }
        .recoverCatching { java.time.LocalDateTime.parse(iso).format(fmt) }
        .getOrDefault(raw.trim().takeUnless { it == "null" }.orEmpty())
}

internal fun windowTimestamp(raw: String): String {
    val text = raw.trim()
    if (text.isBlank() || text == "null") return ""
    val iso = text.replaceFirst(' ', 'T').replace(Regex("([+-]\\d{2})(\\d{2})$"), "$1:$2")
    val format = DateTimeFormatter.ofPattern("MM月dd日 HH时mm分", java.util.Locale.CHINA)
    return runCatching {
        OffsetDateTime.parse(iso).withOffsetSameInstant(ZoneOffset.ofHours(8)).format(format)
    }.recoverCatching {
        java.time.LocalDateTime.parse(iso).format(format)
    }.recoverCatching {
        java.time.LocalDate.parse(text).format(DateTimeFormatter.ofPattern("MM月dd日", java.util.Locale.CHINA))
    }.getOrDefault(text.take(32))
}

/**
 * The Serein memory library, as the panel reads it.
 *
 * Two doors into the same server, and the panel uses each for what it is good at:
 *
 *  - **REST** under the dedicated `/api/serein-admin` prefix for everything that lists or reads:
 *    the scene index, window shadows, diaries. It answers with JSON, whole documents included,
 *    so a room shows its real contents instead of whatever a search happened to rank.
 *  - **MCP** for recall, the one thing REST does not offer: "find the memories about …".
 *
 * The first version drove every room through MCP recall with a bare keyword. Recall is a
 * relevance search, not a listing: "梦" matches nothing, "记忆" is refused as too general, and
 * `read_diary` rejects a limit above 20 outright — so rooms came back empty or errored while the
 * library was full. The rooms now read the endpoints that hold their content.
 *
 * The token is not written into this file's call sites: it is the same encrypted [McpServer]
 * entry the chat uses, so changing the key in Settings changes it here too.
 */
class SereinPanel(
    private val mcp: McpHub,
    private val http: OkHttpClient,
    private val secrets: SecretStore,
    private val servers: McpServers = mcp.servers,
    /** Stamps a request with the transport's HTTP permit, the same way the MCP client does.
     *  REST reads share the memory server's own consent, so http and https behave the same here
     *  as they do for the dreams that are read over MCP. */
    private val prepare: suspend (Request, McpServer) -> Request = { request, _ -> request },
) {
    /** 后台给某些记忆起的标题只是个段标，不当标题用。 */
    private val PLACEHOLDER_TITLES = setOf("正文", "内容", "记忆内容", "详情", "记忆", "无")

    companion object {
        /** The id used for the memory library's MCP server entry. */
        const val SERVER_ID = "serein-memory"
        /**
         * No address or token is built into this build. The person configures the connection
         * in Settings; it is stored as a normal, encrypted MCP server entry under [SERVER_ID].
         * Both the MCP endpoint and the admin REST prefix are derived from that one address.
         */
        /** One-time marker: an old private connection has already been cleared on this install. */
        private const val LEGACY_FLAG = "serein.legacy-cleared"
        /** How many scenes one room shows at a time, once sorted. */
        const val PAGE = 1200
        /** How many rows to ask for in one go while collecting the index. */
        private const val FETCH_PAGE = 500
        /** A ceiling on the collection loop, so a bad `count` can never spin forever. */
        private const val MAX_SCENES = 3000
        /** Persona-history paging: 50 per page, well over the ~160 entries in the journal. */
        private const val MOOD_PAGE = 50
        private const val MAX_MOODS = 1000
        private val DAY_RE = Regex("\\d{4}-\\d{2}-\\d{2}")
        /**
         * Cloudflare turns away the default user agents of command-line clients; a browser one
         * goes through. The app already sends a browser UA for its other web requests, but the
         * panel asks explicitly so it never depends on that.
         */
        private const val UA = "Mozilla/5.0 (Linux; Android 14) Chrome/120 Mobile"
        private val JSON = "application/json".toMediaType()
        private val json = Json { ignoreUnknownKeys = true }
    }

    private val client = http.newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    /**
     * Clears any connection left behind by an older, private build of the app. Nothing about a
     * memory server is shipped with this build; the person configures it themselves in Settings.
     * Runs once: after the old entry is gone, whatever the person sets up stays untouched.
     */
    suspend fun forgetLegacyConnection() {
        if (secrets.secret(LEGACY_FLAG).first() != null) return
        servers.delete(SERVER_ID)
        secrets.setSecret(LEGACY_FLAG, "1")
    }

    /** The configured server, if any. */
    val server: Flow<McpServer?> = servers.all.map { list -> list.firstOrNull { it.id == SERVER_ID } }

    suspend fun current(): McpServer? = servers.get(SERVER_ID)

    /** True when a usable connection is configured. */
    suspend fun ready(): Boolean = current()?.let { it.url.isNotBlank() && it.enabled } ?: false

    private suspend fun requireServer(): McpServer {
        val s = current() ?: throw IllegalStateException("还没配置 Serein 记忆库连接，请先在设置里添加")
        if (s.url.isBlank()) throw IllegalStateException("Serein 记忆库地址是空的")
        return s
    }

    // ---- entries ----------------------------------------------------------------------------

    /**
     * One thing the panel shows. [id] is whatever reads it again (a scene id, a diary id, a
     * window id), and is empty when the room has no single-entry read.
     */
    /**
     * One conversation message a memory was distilled from, or one of the materials a narrative
     * was built from. The service keeps these under `[source N]` / `[narrative_menu]` blocks.
     */
    data class MemorySource(
        val index: Int,
        /** `message`(对话消息) / `scene` / `diary` / `narrative`, 空表示未知。 */
        val kind: String = "",
        val role: String = "",
        val time: String = "",
        val excerpt: String = "",
        val conversationId: String = "",
        val messageId: String = "",
    )

    data class Entry(
        val id: String,
        val title: String,
        val body: String,
        val date: String,
        /** A short label for the row: the domain, the author, "倒数第 2 篇", … */
        val badge: String = "",
        /** The `scene:<id>` form recall and read_memory want, when the entry is a memory. */
        val ref: String = "",
        val updatedAt: String = "",
        val revision: String = "",
        /** read_memory 附带的元数据：评论数、绑定来源数。 */
        val comments: String = "",
        val boundSources: String = "",
        val coverColor: String = "",
        val gemColor: String = "",
        /** 这条记忆是从哪几段对话里总结出来的；正文里的来源清单会被解析到这里。 */
        val sources: List<MemorySource> = emptyList(),
        /** A few one-line cues the service generated for a scene. */
        val cues: List<String> = emptyList(),
        /** The three parts of a window shadow: user_view / self_view / recent_events. */
        val sections: Map<String, String> = emptyMap(),
    ) {
        /**
         * What to sort on when a listing has to read newest-first. Dates come as plain days
         * (`2026-12-08`) which sort fine as text; when one is missing the update stamp stands in.
         */
        fun sortKey(): String = date.ifBlank { updatedAt }.ifBlank { "0000-00-00" }
    }

    /** The domains Serein files scenes under, in the order the panel lists them. */
    enum class Domain(val key: String, val label: String) {
        Relationship("relationship", "关系"),
        Intimacy("intimacy", "亲密"),
        Inner("inner", "内心"),
        Life("life", "生活"),
        Tech("tech", "技术"),
        Project("project", "项目"),
        General("general", "其他"),
        ;
        companion object {
            fun of(key: String?): Domain = entries.firstOrNull { it.key == key } ?: General
        }
    }

    // ---- REST -------------------------------------------------------------------------------

    private suspend fun get(path: String): JsonObject {
        val s = requireServer()
        val url = restBase(s) + path
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer " + s.token.removePrefix("Bearer ").trim())
            .header("User-Agent", UA)
            .header("Accept", "application/json")
            .get()
            .build()
        return withContext(Dispatchers.IO) {
            client.newCall(prepare(request, s)).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw IllegalStateException(describe(response.code, text) + "\n请求：$url")
                runCatching { json.parseToJsonElement(text) as JsonObject }
                    .getOrElse { throw IllegalStateException("服务返回的不是预期的格式") }
            }
        }
    }

    private suspend fun post(path: String, body: JsonObject): JsonObject {
        val s = requireServer()
        val url = restBase(s) + path
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer " + s.token.removePrefix("Bearer ").trim())
            .header("User-Agent", UA)
            .header("Accept", "application/json")
            .post(body.toString().toRequestBody(JSON))
            .build()
        return withContext(Dispatchers.IO) {
            client.newCall(prepare(request, s)).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw IllegalStateException(describe(response.code, text) + "\n请求：$url")
                runCatching { json.parseToJsonElement(text) as JsonObject }
                    .getOrElse { throw IllegalStateException("服务返回的不是预期的格式") }
            }
        }
    }

    /**
     * The REST prefix for the configured MCP endpoint.
     *
     * REST lives behind its own dedicated prefix, `/api/serein-admin`, which bypasses the 18217
     * gateway entirely. That gateway forwards only paths under `/v1/` and paths ending in `mcp`,
     * and strips the `Authorization` header from every other path, so reads came back 401. The
     * dedicated prefix reaches the backend directly (8011, loopback-only), which is why it works.
     *
     * Deriving the prefix from the MCP path instead — e.g. turning `/api/serein/serein/mcp` into
     * `/api/serein/serein` — walks straight into the gateway and every read fails again. Keep the
     * scheme, host and port the person entered; pin only the path.
     */
    private fun restBase(s: McpServer): String {
        val url = s.url.trim().toHttpUrlOrNull()
            ?: throw IllegalStateException("记忆库地址不是有效的 http(s) 地址")
        return url.newBuilder()
            .encodedPath("/api/serein-admin")
            .query(null)
            .fragment(null)
            .build()
            .toString()
            .trimEnd('/')
    }

    private fun describe(code: Int, body: String): String {
        val detail = body.trim().take(160)
        val hint = when (code) {
            401, 403 -> "Token 不对，或者已经失效了（$code）"
            404 -> "接口地址不对（404）"
            in 500..599 -> "服务那边出错了（$code）"
            else -> "请求失败（$code）"
        }
        return if (detail.isEmpty()) hint else "$hint\n$detail"
    }

    // ---- 记忆·星: the scene library ----------------------------------------------------------

    /**
     * The scene index, newest first. [domain] narrows it; [offset] pages the result.
     * `include_archive` stays off: archived scenes are not what the person means by "记忆".
     *
     * The service hands the index back in the order rows were touched — oldest update first —
     * so a single page would be exactly the wrong end of the library. Every page is read
     * (a few hundred rows, two calls at most) and sorted by day here instead.
     */
    suspend fun scenes(
        domain: Domain? = null,
        offset: Int = 0,
        limit: Int = PAGE,
        includeArchive: Boolean = false,
    ): List<Entry> {
        val rows = ArrayList<JsonObject>()
        var from = 0
        while (from < MAX_SCENES) {
            val root = get("/api/buckets/light?limit=$FETCH_PAGE&offset=$from" +
                "&include_archive=$includeArchive")
            val chunk = (root["buckets"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            rows += chunk
            val total = root.int("count") ?: rows.size
            if (chunk.isEmpty() || rows.size >= total) break
            from += chunk.size
        }
        val list = if (domain == null) rows else rows.filter { it.string("canonical_domain") == domain.key }
        return list.map { it.toSceneEntry() }
            .sortedByDescending { it.sortKey() }
            .drop(offset)
            .take(limit)
    }

    /** How many scenes the library holds, for the room's subtitle. */
    suspend fun sceneCount(): Int {
        val root = get("/api/buckets/light?limit=1&offset=0&include_archive=false")
        return root.int("count") ?: 0
    }

    private fun JsonObject.toSceneEntry(): Entry {
        val id = string("id")
        return Entry(
            id = id,
            title = string("name").ifBlank { string("title").ifBlank { id } },
            body = cuesLine(this),
            date = string("date").ifBlank { string("created").take(10) },
            badge = Domain.of(string("canonical_domain")).label,
            ref = "scene:$id",
            sections = listOf("tags", "tag", "constellation", "theme", "mood", "mood_color", "rank", "important", "favorite").associateWith { key ->
                when (val v = this[key]) {
                    is JsonArray -> v.mapNotNull { (it as? JsonPrimitive)?.content ?: (it as? JsonObject)?.string("name") }.joinToString(",")
                    is JsonPrimitive -> v.content.takeUnless { it == "null" }.orEmpty()
                    else -> ""
                }
            }.filterValues { it.isNotBlank() },
            updatedAt = string("updated_at"),
            revision = (this["scene_revision"] as? JsonPrimitive)?.content.orEmpty(),
            cues = cues(this),
        )
    }

    private fun cues(o: JsonObject): List<String> =
        (o["scene_cues"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }

    /** The index carries cues, not the body; the cues are the honest one-line summary. */
    private fun cuesLine(o: JsonObject): String = cues(o).joinToString(" · ")

    /** One scene in full, with the source messages bound to it. */
    suspend fun scene(ref: String): Entry {
        val s = requireServer()
        val raw = mcp.callByNameFull(s, "read_memory", buildJsonObject {
            put("identifier", ref)
            put("with_evidence", false)
        })
        if (raw.startsWith("出错了：")) throw IllegalStateException(raw.removePrefix("出错了："))
        val id = ref.removePrefix("scene:")
        val body = cleanReadBody(afterLabel(raw, "body:").ifBlank { raw.trim() })
        val rawTitle = field(raw, "title").trim()
        // 后台有些记忆的 title 就是个「正文」标签，显示出来像没标题，退回正文首句。
        val fallbackTitle = body.lineSequence().firstOrNull { it.isNotBlank() }
            ?.substringBefore("。")
            ?.take(18)
            .orEmpty()
        val title = when {
            rawTitle.isNotEmpty() && rawTitle !in PLACEHOLDER_TITLES -> rawTitle
            fallbackTitle.isNotEmpty() -> fallbackTitle
            else -> id
        }
        // 叙事卷的素材表第一行就是它自己，列在「来源」里会看着莫名其妙，剔掉。
        val sources = parseSources(raw)
            .filterNot { it.kind == "narrative" && it.excerpt.equals(title, ignoreCase = true) }
        return Entry(
            id = id,
            title = title,
            body = body,
            date = field(raw, "date"),
            badge = Domain.of(field(raw, "domain")).label,
            ref = ref,
            updatedAt = field(raw, "updated_at"),
            revision = field(raw, "revision"),
            comments = field(raw, "comments"),
            boundSources = field(raw, "bound_sources"),
            sources = sources,
        )
    }

    /**
     * 来源清单：只有点了「来源 N 条」才会来调。带 `with_evidence = true` 重读一次，
     * 尽量拿到当时的原话；拿不到原话就退回只有编号的清单，不抛错。
     */
    suspend fun memorySources(
        ref: String,
        fallback: List<MemorySource>,
        selfTitle: String = "",
    ): List<MemorySource> {
        if (ref.isBlank()) return fallback
        val raw = runCatching {
            val s = requireServer()
            mcp.callByNameFull(s, "read_memory", buildJsonObject {
                put("identifier", ref)
                put("with_evidence", true)
            })
        }.getOrNull().orEmpty()
        if (raw.startsWith("出错了：")) return fallback
        val parsed = parseSources(raw)
            .filterNot { it.kind == "narrative" && it.excerpt.equals(selfTitle, ignoreCase = true) }
        if (parsed.isEmpty()) return fallback
        return parsed.mapIndexed { i, p ->
            if (p.excerpt.isNotBlank() || p.messageId.isNotBlank()) p
            else fallback.getOrNull(i) ?: p
        }
    }

    // ---- 窗影: window shadows ---------------------------------------------------------------

    /**
     * The retained window shadows, newest first. REST first; a deployment that does not serve
     * `/api/window-shadows` still has the positional MCP reader, so read that instead of
     * showing the room as unreachable.
     */
    suspend fun windowShadows(limit: Int = 20): List<Entry> {
        val s = requireServer()
        val viaRest = runCatching { windowShadowsRest(limit) }
        viaRest.getOrNull()?.let { return it }
        val viaMcp = runCatching { shadowsMcp(s, limit.coerceIn(1, 20)) }
        viaMcp.getOrNull()?.let { return it }
        throw IllegalStateException(
            "窗影两条路都没读到。REST：${firstLine(viaRest.exceptionOrNull()?.message)}；" +
                "MCP：${firstLine(viaMcp.exceptionOrNull()?.message)}"
        )
    }

    private suspend fun windowShadowsRest(limit: Int): List<Entry> {
        val root = get("/api/window-shadows?limit=${limit.coerceIn(1, 200)}")
        val windows = (root["windows"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        return windows.map { w ->
            val sec = w["sections"] as? JsonObject
            Entry(
                id = w.string("window_id"),
                title = w.string("title").ifBlank { "窗影" },
                body = w.string("display_content").ifBlank { w.string("content") },
                date = windowTimestamp(w.string("created_at").ifBlank { w.string("generated_at") }),
                badge = "窗影",
                sections = mapOf(
                    "user_view" to (sec?.string("user_view") ?: ""),
                    "self_view" to (sec?.string("self_view") ?: ""),
                    "recent_events" to (sec?.string("recent_events") ?: ""),
                ).filterValues { it.isNotBlank() },
            )
        }
    }

    /**
     * `window_shadow_read` answers in the same positional blocks as `dream_read`
     * (`窗影 · 倒数第 1 篇`, then `title:` / `created_at:` / `content:`). It gives no window id,
     * so the position stands in for it; this room is read-only.
     */
    private suspend fun shadowsMcp(s: McpServer, count: Int): List<Entry> {
        val packed = runCatching {
            mcp.callByNameFull(s, "window_shadow_read", buildJsonObject { put("index", (1..count).joinToString(",")) })
        }.getOrNull()
        if (packed != null && !packed.startsWith("出错了：") && packed.contains("窗影 · 倒数第")) {
            return parsePositional(packed, "窗影")
        }
        val out = ArrayList<Entry>()
        var failure: Exception? = null
        for (i in 1..count) {
            val raw = try {
                mcp.callByNameFull(s, "window_shadow_read", buildJsonObject { put("index", i) })
            } catch (e: Exception) {
                failure = e
                break
            }
            if (raw.startsWith("出错了：")) {
                if (out.isEmpty()) failure = IllegalStateException(raw.removePrefix("出错了："))
                break
            }
            out += parsePositional(raw, "窗影")
        }
        if (out.isEmpty()) throw failure ?: IllegalStateException("没有读回任何窗影")
        return out
    }

    // ---- 日记: diaries ----------------------------------------------------------------------

    /** The diaries, newest first. [query] searches their text; empty lists the recent ones. */
    suspend fun diaries(query: String = "", limit: Int = 200): List<Entry> {
        val root = post("/diaries/search", buildJsonObject {
            put("query", query)
            put("limit", limit.coerceIn(1, 200))
        })
        val list = (root["diaries"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        return list.map { d ->
            val date = d.string("date")
            Entry(
                id = d.string("id"),
                title = d.string("title").ifBlank { date },
                body = d.string("content"),
                date = date,
                badge = if (d.string("author") == "ai") "TA 写的" else "你写的",
            )
        }.sortedByDescending { it.sortKey() }
    }

    /** The diary written on one day, if there is one. */
    suspend fun diaryOn(date: String): Entry? {
        val d = runCatching { get("/diaries/date/$date") }.getOrNull() ?: return null
        if (d.string("content").isBlank() && d.string("title").isBlank()) return null
        return Entry(
            id = d.string("id"),
            title = d.string("title").ifBlank { date },
            body = d.string("content"),
            date = d.string("date").ifBlank { date },
            badge = if (d.string("author") == "ai") "TA 写的" else "你写的",
        )
    }

    // ---- 梦境: dreams ------------------------------------------------------------------------

    /**
     * The newest retained dreams, newest first. The MCP reader is positional, so one call asks
     * for the first [count] and drops the positions that no longer exist. A service without
     * `dream_read` still lists them over REST (`/api/dreams`, then one read per body), so the
     * room is filled from there instead of reading as unreachable.
     */
    suspend fun dreams(count: Int = 12): List<Entry> {
        val s = requireServer()
        val viaMcp = runCatching { dreamsMcp(s, count) }
        viaMcp.getOrNull()?.let { return it }
        val viaRest = runCatching { dreamsRest(s, count) }
        viaRest.getOrNull()?.let { return it }
        throw IllegalStateException(
            "梦境两条路都没读到。MCP：${firstLine(viaMcp.exceptionOrNull()?.message)}；" +
                "REST：${firstLine(viaRest.exceptionOrNull()?.message)}"
        )
    }

    private suspend fun dreamsMcp(s: McpServer, count: Int): List<Entry> {
        // One packed call is cheap, but the reader's `index` may be a single position rather than
        // a comma list. If the packed form is rejected, fall back to one position per call so a
        // stricter service still fills the room.
        val packed = runCatching {
            mcp.callByNameFull(s, "dream_read", buildJsonObject { put("index", (1..count).joinToString(",")) })
        }.getOrNull()
        if (packed != null && !packed.startsWith("出错了：") && packed.contains("梦境 · 倒数第")) {
            return parsePositional(packed, "梦境")
        }
        val out = ArrayList<Entry>()
        var failure: Exception? = null
        for (i in 1..count) {
            val raw = try {
                mcp.callByNameFull(s, "dream_read", buildJsonObject { put("index", i) })
            } catch (e: Exception) {
                failure = e
                break
            }
            if (raw.startsWith("出错了：")) {
                if (out.isEmpty()) failure = IllegalStateException(raw.removePrefix("出错了："))
                break
            }
            out += parsePositional(raw, "梦境")
        }
        if (out.isEmpty()) throw failure ?: IllegalStateException("没有读回任何梦")
        return out
    }

    /**
     * REST dreams: `GET /api/dreams` lists ids and dates only, and `GET /api/dreams/{id}` holds
     * the text. Neither carries a title, so the local date names the dream. Four bodies are read
     * at a time; one that fails is skipped rather than emptying the room.
     */
    private suspend fun dreamsRest(s: McpServer, count: Int): List<Entry> {
        val bases = bases(s)
        val root = getFrom(bases, "/api/dreams?limit=${count.coerceIn(1, 50)}", label = "梦境列表")
        val records = (root["records"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        if (records.isEmpty()) throw IllegalStateException("梦境列表是空的")
        val out = coroutineScope {
            val gate = Semaphore(4)
            records.map { r ->
                async {
                    gate.withPermit {
                        val id = r.string("dream_id")
                        if (id.isBlank() || r["has_body"].toString() == "false") return@withPermit null
                        val one = runCatching { getFrom(bases, "/api/dreams/${encodeSegment(id)}", label = "梦的正文") }
                            .getOrNull() ?: return@withPermit null
                        val body = one.string("body").trim()
                        if (body.isBlank()) return@withPermit null
                        val date = r.string("local_date").ifBlank { r.string("generated_at").take(10) }
                        Entry(
                            id = id,
                            title = if (date.length == 10) "${date.substring(5).replace('-', '月')}日的梦" else "梦",
                            body = body,
                            date = dreamTime(one.string("generated_at").ifBlank { r.string("generated_at") }.ifBlank { date }),
                            badge = "梦",
                        )
                    }
                }
            }.awaitAll().filterNotNull()
        }
        if (out.isEmpty()) throw IllegalStateException("梦的正文没读到")
        return out
    }

    /**
     * The positional readers answer with one block per position: a heading, `key: value` lines,
     * then the body under `content:`. Positions that were deleted come back `status: not_found`.
     */
    private fun parsePositional(raw: String, kind: String): List<Entry> {
        val out = mutableListOf<Entry>()
        val blocks = Regex("^$kind · 倒数第 (\\d+) 篇\\s*$", RegexOption.MULTILINE).findAll(raw).toList()
        for ((i, head) in blocks.withIndex()) {
            val start = head.range.last + 1
            val end = if (i + 1 < blocks.size) blocks[i + 1].range.first else raw.length
            val body = raw.substring(start, end)
            if (field(body, "status") != "ok") continue
            val index = head.groupValues[1]
            out += Entry(
                id = index,
                title = field(body, "title").ifBlank { "$kind · 倒数第 $index 篇" },
                body = afterLabel(body, "content:"),
                date = if (kind == "窗影") {
                    val header = body.substringBefore("content:")
                    windowTimestamp(field(header, "created_at").ifBlank { field(header, "generated_at") })
                } else body.substringBefore("content:").let { header ->
                    dreamTime(field(header, "generated_at").ifBlank { field(header, "created_at") })
                },
                badge = "倒数第 $index 篇",
            )
        }
        return out
    }

    // ---- 心绪: companion persona history ----------------------------------------------------

    /**
     * Her inner life is not a memory category — it is the companion's persona journal, served
     * by its own endpoint. The old implementation read the `inner` domain of the scene library,
     * which is a memory classification, so the room showed the wrong things.
     *
     * GET /v1/companion/persona/history?page&offset, newest first. A `query` shaped like a date
     * (2026-12-09) narrows to that day. Every page is read so the 160-odd entries are all here.
     * Times arrive in UTC and are shifted +8h to Beijing before they are shown.
     */
    suspend fun moods(query: String = "", limit: Int = 200): Pair<List<Entry>, Boolean> {
        val day = query.trim().takeIf { DAY_RE.matches(it) }
        // Two routes hold the same journal: the timeline (`/history`, paginated) and the live
        // persona (`/persona`, capped). A deployment may expose only one of them — and the one
        // that is missing used to make the whole room read as "连不上". Try the timeline first,
        // then the persona.
        val rows = try {
            readMoodHistory(day)
        } catch (timeline: Exception) {
            runCatching { readMoodPersona() }.getOrElse {
                // 这项服务没有对应的 MCP 工具，REST 两扇门都不通就真的没路了，把原因说明白。
                throw IllegalStateException(
                    firstLine(timeline.message).ifBlank { "心绪接口没有回内容" } + "。MCP 里没有心绪的工具，换不了路"
                )
            }
        }
        val list = rows.map { it.toMoodEntry() }
            .sortedByDescending { it.sortKey() }
            .take(limit.coerceIn(1, 500))
        // Boolean true = these are real persona entries (not a fallback to other memories).
        return list to true
    }

    /**
     * Companion data is the one REST family whose path contains `/v1/`, and the front gateway
     * forwards paths under /v1/ to a different upstream than the dedicated admin prefix. Deployments
     * therefore disagree on which door serves it: some expose it under `/api/serein-admin/v1/…`,
     * others only under the gateway's plain `/v1/…`. Try both, in that order, and keep the first
     * response that parses. Both URLs read the same companion resource — no memory recall, no
     * stand-in data. The last error carries every URL tried so a failed read is diagnosable.
     */
    private suspend fun getMood(path: String): JsonObject = getFrom(bases(requireServer()), path, label = "心绪接口")

    /** Every page of `GET /v1/companion/persona/history`, newest first. */
    private suspend fun readMoodHistory(day: String?): List<JsonObject> {
        val rows = ArrayList<JsonObject>()
        var offset = 0
        while (offset < MAX_MOODS) {
            val path = "/v1/companion/persona/history?limit=$MOOD_PAGE&offset=$offset" +
                (if (day != null) "&date=$day" else "")
            val root = getMood(path)
            val chunk = (root["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            rows += chunk
            val total = root.int("total") ?: rows.size
            if (chunk.isEmpty() || rows.size >= total) break
            offset += chunk.size
        }
        if (rows.isEmpty()) throw IllegalStateException("心绪历史是空的")
        return rows
    }

    /**
     * `GET /v1/companion/persona`: the current entry per window plus a short `events` tail.
     * The snapshot omits `id`/`created_at` on `session`, so the entry maps them from
     * `session_id`/`updated_at` below.
     */
    private suspend fun readMoodPersona(): List<JsonObject> {
        val root = getMood("/v1/companion/persona")
        val out = ArrayList<JsonObject>()
        (root["session"] as? JsonObject)?.let { out += it }
        (root["sessions"] as? JsonArray)?.forEach { if (it is JsonObject) out += it }
        (root["events"] as? JsonArray)?.forEach { if (it is JsonObject) out += it }
        if (out.isEmpty()) throw IllegalStateException("心绪接口没有返回内容")
        return out
    }

    private fun JsonObject.toMoodEntry(): Entry {
        val created = string("created_at").ifBlank { string("updated_at") }
        return Entry(
            // The snapshot has no numeric id; the window it belongs to is the useful handle.
            id = string("id").ifBlank { string("session_id") },
            title = string("inner_thought"),
            body = string("residue"),
            badge = moodLabel(string("mood_label")),
            date = beijing(created),
            ref = "",
            updatedAt = created,
        )
    }

    /** The stored labels are snake_case codes; keep them small and legible on a card. */
    private fun moodLabel(code: String): String = when (code.lowercase()) {
        "warm_neutral" -> "平静温和"
        "affection" -> "亲昵"
        "playful" -> "调皮"
        "tender" -> "柔软"
        "guarded" -> "防备"
        "distant" -> "疏离"
        "secure" -> "安心"
        "longing" -> "想念"
        else -> code.replace('_', ' ').trim()
    }

    /** `2026-12-09T15:46:16+00:00` (UTC) -> `2026-12-09 23:46` (Beijing). */
    private fun beijing(iso: String): String {
        if (iso.isBlank()) return ""
        return runCatching {
            val t = OffsetDateTime.parse(iso).withOffsetSameInstant(ZoneOffset.ofHours(8))
            t.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        }.getOrDefault(iso.take(16))
    }

    // ---- 叙事卷: narratives ------------------------------------------------------------------

    /**
     * 一次叙事卷读取的结果。[real] 为真时 [entries] 是卷本身；为假时是兜底的记忆。
     * [note] 说清这一次为什么没读到卷，界面直接摆出来，不再让人猜。
     */
    data class Narratives(
        val entries: List<Entry>,
        val real: Boolean,
        val note: String = "",
    )

    /**
     * 叙事卷列表。服务方（2026-12）给的正路是整库列表：
     *
     *  - `GET /api/serein-admin/v1/arcs?limit=50&offset=0` 回
     *    `{"total":16,"items":[{id,title,status,revision,updated_at,materials_count}]}`。
     *    `limit` 上限 200，`offset` 翻页；列全量走它，别再指望搜索。
     *  - `POST /api/serein-admin/v1/arcs/search` 带 `{"query":词}` 是搜索框：
     *    按**关键词**匹配，一次只回命中的几卷（库里 16 卷，搜「叙事」只中 4 卷），
     *    所以只有人真输了一个词时才用它；搜不到再拿宽词列全量兜底。
     *
     * REST 不通才退 MCP 的 `find_arc`——它是搜索，不是列表，回的天然不全。
     * 正文再走 `next_tools` 里点名的 `read_arc_materials`，不行才 `read_memory`。
     * 两边都不通才回退记忆，并把一路上的原因放进 [Narratives.note]。
     */
    suspend fun narratives(query: String = "", limit: Int = 100): Narratives {
        val s = requireServer()
        val typed = query.trim()
        val words = if (typed.isBlank()) listOf("叙事") else listOf(typed, "叙事").distinct()
        val cap = limit.coerceIn(1, 200)
        val problems = ArrayList<String>()
        // 有一个门给出了确定答复（哪怕是「没有匹配的卷」）就不再拿记忆冒充。
        var answered = false

        for (word in words) {
            val rest = runCatching { arcsRest(s, word, cap) }
            rest.getOrNull()?.let {
                if (it.entries.isNotEmpty()) return it
                answered = true
            }
            rest.exceptionOrNull()?.let { problems += "REST：${firstLine(it.message)}" }
        }

        for (word in words) {
            val viaMcp = runCatching { arcsMcp(s, word, cap) }
            viaMcp.getOrNull()?.let {
                if (it.entries.isNotEmpty()) return it
                answered = true
            }
            viaMcp.exceptionOrNull()?.let { problems += "MCP：${firstLine(it.message)}" }
        }

        if (answered) {
            return Narratives(emptyList(), real = true, note = if (typed.isBlank()) "" else "没有匹配「$typed」的卷，换个宽一点的词试试")
        }
        val memories = runCatching { recallEntries(words.last(), cap) }.getOrDefault(emptyList())
        return Narratives(
            memories,
            real = false,
            note = problems.joinToString("；").ifBlank { "叙事卷接口没有回内容" },
        )
    }

    /** 库里的卷比这次列出来的多时，说清差在哪，免得看着像全量。 */
    private fun truncatedNote(total: Int, shown: Int, cap: Int): String = when {
        total <= shown && total <= cap -> ""
        total > cap -> "库里共 $total 卷，这次列前 $cap 卷"
        else -> "服务端说共 $total 卷，这次拉到 $shown 卷"
    }

    /** 一句话错误：多行回包只留第一行，够看清是 401 还是 404。 */
    private fun firstLine(message: String?): String =
        message?.lineSequence()?.map(String::trim)?.firstOrNull(String::isNotBlank).orEmpty()

    /**
     * REST 列卷。列全量走 `GET /v1/arcs?limit=N&offset=M`（服务方 2026-12 的正路：
     * limit 一次最多 200、offset 翻页、回包带 total），翻到 total 或 cap 为止；
     * 人真输了一个词时才问 `POST /v1/arcs/search`——那是搜索框，不是列表，
     * 16 卷只回 4 卷就是这么来的。两扇门都没给出可判读的答复时返回 null，让上层退 MCP。
     */
    private suspend fun arcsRest(s: McpServer, keyword: String, cap: Int): Narratives? {
        val bases = bases(s)
        val found = LinkedHashMap<String, NarrativeText.Arc>()
        var answered = false
        var totalKnown = 0
        // 整库列表：只在拿我们自己的宽词（或空词）列全量时问——人搜窄词时得尊重人的词，
        // 不能拿整库冒充搜索结果。没有这个门会回错，当没问过。
        if (keyword.isBlank() || keyword == "叙事") {
            var offset = 0
            while (offset < cap) {
                val pageSize = minOf(cap - offset, 200)
                val root = runCatching { getFrom(bases, "/v1/arcs?limit=$pageSize&offset=$offset") }.getOrNull()
                if (root == null) break
                answered = true
                val page = NarrativeText.arcs(root)
                page.forEach { found.putIfAbsent(it.id.ifBlank { it.title }, it) }
                (root["total"] as? JsonPrimitive)?.content?.toIntOrNull()?.let { totalKnown = it }
                if (page.isEmpty()) break
                offset += page.size
                if (totalKnown in 1..offset) break
            }
        }
        // 搜索：先带 limit（服务方不认多余字段会回错），退回只带 query 的老形状。
        if (keyword.isNotBlank() && keyword != "叙事") {
            for (shape in listOf(
                buildJsonObject { put("query", keyword); put("limit", cap) },
                buildJsonObject { put("query", keyword) },
            )) {
                val root = runCatching { postFrom(bases, "/v1/arcs/search", shape) }.getOrNull() ?: continue
                NarrativeText.arcs(root).forEach { found.putIfAbsent(it.id.ifBlank { it.title }, it) }
                answered = true
                break
            }
        }
        val all = found.values.toList()
        val arcs = all.take(cap)
        if (arcs.isEmpty()) {
            // 门都开了但确实一卷没有：这是答复，不是故障；一门都没开才当没问到。
            return if (answered) Narratives(emptyList(), real = true) else null
        }
        val (entries, note) = entriesOf(s, arcs)
        return Narratives(entries, real = true, note = listOf(note, truncatedNote(totalKnown, all.size, cap))
            .filter(String::isNotBlank).joinToString("；"))
    }

    /**
     * 把卷单变成条目：每卷的正文各取一次。一卷 1～2 个请求、每个可能一两秒，
     * 串行读五卷就要等十秒，所以并发取，最多四路。
     * 读不到的卷不算失败（标题和状态照常显示），但要在 [Narratives.note] 里说清楚几卷没读到。
     */
    private suspend fun entriesOf(s: McpServer, arcs: List<NarrativeText.Arc>): Pair<List<Entry>, String> =
        coroutineScope {
            val gate = Semaphore(4)
            val bodies = arcs.map { arc ->
                async { gate.withPermit { arc to runCatching { readArcBody(s, arc) } } }
            }.awaitAll()
            val missing = bodies.count { it.second.getOrNull()?.text.isNullOrBlank() }
            val entries = bodies.map { (arc, body) ->
                arc.toEntry(body.getOrNull()?.text.orEmpty(), body.getOrNull()?.date.orEmpty())
            }
            entries to if (missing > 0) "$missing 卷正文没读到" else ""
        }

    /**
     * MCP 列卷：`find_arc` 带 `query`。先试 `query` + `limit`（服务方认就一次多拿几卷），
     * 多出来的字段被判校验失败就退回只带 `query` 的老形状。
     * 回包可能是文本块，也可能直接是 JSON，两种 [NarrativeText] 都认。
     */
    private suspend fun arcsMcp(s: McpServer, keyword: String, cap: Int): Narratives? {
        val raw = callTool(s, "find_arc", listOf(
            buildJsonObject { put("query", keyword); put("limit", cap) },
            buildJsonObject { put("query", keyword) },
        )) ?: return null
        if (NarrativeText.isNoMatch(raw)) return Narratives(emptyList(), real = true)
        val all = NarrativeText.arcs(raw)
        val arcs = all.take(cap)
        if (arcs.isEmpty()) return null
        val (entries, note) = entriesOf(s, arcs)
        return Narratives(entries, real = true, note = listOf(note, truncatedNote(all.size, all.size, cap))
            .filter(String::isNotBlank).joinToString("；"))
    }

    /**
     * 一卷的正文，按「哪一份才是这卷」的顺序取：
     *
     *  1. 卷自己的叙事——`read_memory(identifier=<id>, kind="narrative")`，服务方写好的那一篇。
     *  2. 叙事还是骨架（auto 卷常见的「只有标题 + 来源账」）时，退到
     *     `GET /v1/arcs/{id}/materials` 里场景、日记的正文。
     *  3. REST 不通再走 MCP `read_arc_materials`，参数只给 `identifier=<id>`。
     *
     * 这里的 `identifier` 必须是裸 id（`narrative_6a4c…`），不能是 `arc:…`：
     * 传 arc_key 服务方会当成另一件东西，客客气气回一句
     * `Narrative materials unavailable.`——之前界面上那行英文就是它。
     */
    /** 一卷读出来的东西：正文，和这一卷自己记的日期（列卷接口不带日期）。 */
    private data class ArcBody(val text: String = "", val date: String = "")

    private suspend fun readArcBody(s: McpServer, arc: NarrativeText.Arc): ArcBody {
        // find_arc 的回包里有时已经带了正文，别再问一遍把已有正文问没了。
        val inline = arc.body
        if (NarrativeText.proseScore(inline) >= PROSE_MIN) return ArcBody(inline)
        val id = arc.id.ifBlank { arc.arcKey }
        if (id.isBlank()) return ArcBody(inline)
        val doc = runCatching { readNarrativeDoc(s, id) }.getOrDefault(ArcBody())
        if (NarrativeText.proseScore(doc.text) >= PROSE_MIN) return doc
        val fromRest = runCatching { readArcMaterials(s, id) }.getOrDefault("")
        if (fromRest.isNotBlank()) return ArcBody(fromRest, doc.date)
        val fromMcp = runCatching { readMaterialsMcp(s, id) }.getOrDefault("")
        if (fromMcp.isNotBlank()) return ArcBody(fromMcp, doc.date)
        return ArcBody(listOf(doc.text, inline).firstOrNull(String::isNotBlank).orEmpty(), doc.date)
    }

    /** 卷自身那一篇叙事。 */
    private suspend fun readNarrativeDoc(s: McpServer, id: String): ArcBody {
        val raw = callTool(s, "read_memory", listOf(buildJsonObject {
            put("identifier", id)
            put("kind", "narrative")
        })) ?: return ArcBody()
        return ArcBody(NarrativeText.readBody(raw), NarrativeText.dateOf(raw))
    }

    /** 素材正文（场景与日记）：服务方给的 REST 路。 */
    private suspend fun readArcMaterials(s: McpServer, id: String): String {
        val path = "/v1/arcs/${encodeSegment(id)}/materials"
        val m = getFrom(bases(s), path, label = "叙事卷素材")
        return NarrativeText.materials(m, selfId = id)
    }

    /** 素材正文的 MCP 兜底，同样只传裸 id。 */
    private suspend fun readMaterialsMcp(s: McpServer, id: String): String {
        val raw = callTool(s, "read_arc_materials", listOf(buildJsonObject { put("identifier", id) }))
            ?: return ""
        return NarrativeText.materialsText(raw)
    }

    /**
     * 按顺序试几种参数写法，停在第一个没报错、也没回空的那次。
     * 服务端对多出来的字段会直接判校验失败，所以参数名只能一个一个试。
     */
    private suspend fun callTool(s: McpServer, name: String, shapes: List<JsonObject>): String? {
        for (args in shapes) {
            val raw = runCatching { mcp.callByNameFull(s, name, args) }.getOrNull() ?: continue
            if (raw.trim() == "（没有内容）") continue
            // 「读不到」也是回话，但不是内容：换下一种参数写法。
            if (NarrativeText.isUnavailable(raw)) continue
            return raw
        }
        return null
    }

    /**
     * 一段文字至少要读得出这么多汉字，才算是「一卷的正文」。
     * 低于这个数的大多是 `## 标题` + `## 来源账` 的空骨架，宁可退到素材。
     */
    private val PROSE_MIN = 30

    private fun encodeSegment(raw: String): String =
        java.net.URLEncoder.encode(raw, "UTF-8").replace("+", "%20")

    private fun NarrativeText.Arc.toEntry(body: String, readDate: String = ""): Entry = Entry(
        id = id,
        title = title,
        // 卷标题在正文里又当一级标题写了一遍，弹窗上面已经有了。
        body = NarrativeText.stripTitleHeading(body, title),
        // 列卷接口不带日期，用卷自己记的 recorded_at 补上，卷轴尾巴才不会空着。
        date = date.ifBlank { readDate },
        badge = NarrativeText.statusLabel(status),
        ref = arcKey,
        revision = revision,
        coverColor = coverColor,
        gemColor = gemColor,
    )

    /** REST 的两条门：专用 admin 前缀，和网关自己的根。部署不同，只有一条通。 */
    private fun bases(s: McpServer): List<String> {
        val url = s.url.trim().toHttpUrlOrNull()
            ?: throw IllegalStateException("记忆库地址不是有效的 http(s) 地址")
        val origin = url.newBuilder().encodedPath("/").query(null).fragment(null).build()
            .toString().trimEnd('/')
        return listOf(restBase(s), origin).distinct()
    }

    /** 逐个 base 试一条 GET，留第一个能解析的回包。 */
    private suspend fun getFrom(bases: List<String>, path: String, label: String = "接口"): JsonObject {
        val s = requireServer()
        var last: Throwable? = null
        for (base in bases) {
            val request = Request.Builder()
                .url(base + path)
                .header("Authorization", "Bearer " + s.token.removePrefix("Bearer ").trim())
                .header("User-Agent", UA)
                .header("Accept", "application/json")
                .get()
                .build()
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    client.newCall(prepare(request, s)).execute().use { response ->
                        val text = response.body?.string().orEmpty()
                        if (!response.isSuccessful) throw IllegalStateException(describe(response.code, text))
                        runCatching { json.parseToJsonElement(text) as JsonObject }
                            .getOrElse { throw IllegalStateException("服务返回的不是预期的格式") }
                    }
                }
            }
            result.onSuccess { return it }
            last = result.exceptionOrNull()
        }
        throw IllegalStateException("$label 都读不到（已试 ${bases.size} 条路径）。最后错误：${last?.message ?: "未知"}")
    }

    /** 逐个 base 试一条 POST，留第一个能解析的回包。 */
    private suspend fun postFrom(bases: List<String>, path: String, body: JsonObject, label: String = "接口"): JsonObject {
        val s = requireServer()
        var last: Throwable? = null
        for (base in bases) {
            val request = Request.Builder()
                .url(base + path)
                .header("Authorization", "Bearer " + s.token.removePrefix("Bearer ").trim())
                .header("User-Agent", UA)
                .header("Accept", "application/json")
                .post(body.toString().toRequestBody(JSON))
                .build()
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    client.newCall(prepare(request, s)).execute().use { response ->
                        val text = response.body?.string().orEmpty()
                        if (!response.isSuccessful) throw IllegalStateException(describe(response.code, text))
                        runCatching { json.parseToJsonElement(text) as JsonObject }
                            .getOrElse { throw IllegalStateException("服务返回的不是预期的格式") }
                    }
                }
            }
            result.onSuccess { return it }
            last = result.exceptionOrNull()
        }
        throw IllegalStateException("$label 都读不到（已试 ${bases.size} 条路径）。最后错误：${last?.message ?: "未知"}")
    }

    // ---- recall ------------------------------------------------------------------------------

    /** "搜一下试试": recall over the whole library, as the service's own text. */
    suspend fun recall(query: String, limit: Int = 5): String {
        val s = requireServer()
        val raw = mcp.callByNameFull(s, "recall_memory", buildJsonObject { put("query", query); put("limit", limit) })
        if (raw.startsWith("出错了：")) throw IllegalStateException(raw.removePrefix("出错了："))
        return raw
    }

    /** Recall, parsed into rows. */
    suspend fun recallEntries(query: String, limit: Int = 20): List<Entry> = parseRecall(recall(query, limit))

    /** Parse the typed_memory blocks out of a recall result. */
    fun parseRecall(raw: String): List<Entry> {
        val details = parseDetails(raw)
        val hits = mutableListOf<Entry>()
        val blockRegex = Regex("\\[typed_memory ref=([^\\]]+)\\]([\\s\\S]*?)\\[/typed_memory\\]")
        for (m in blockRegex.findAll(raw)) {
            val ref = m.groupValues[1].trim()
            val body = m.groupValues[2]
            hits += Entry(
                id = ref,
                title = field(body, "title").ifBlank { ref },
                body = yamlBlock(body, "text"),
                date = field(body, "date").ifBlank { field(body, "recorded_at").take(10) },
                ref = ref,
                updatedAt = details[ref]?.first.orEmpty(),
                revision = details[ref]?.second.orEmpty(),
            )
        }
        return hits
    }

    // ---- write ------------------------------------------------------------------------------

    /** Create an authored Scene. 1..8 short cues. */
    suspend fun writeScene(title: String, content: String, cues: List<String>, domain: String = "life"): String {
        val s = requireServer()
        return mcp.callByNameFull(s, "write_scene", buildJsonObject {
            put("content", content)
            put("cues", JsonArray(cues.map { JsonPrimitive(it) }))
            put("title", title)
            put("domain", domain)
        })
    }

    /** Write a diary entry; Serein dates it today unless [date] says otherwise. */
    suspend fun writeDiary(content: String, title: String = "", date: String = ""): String {
        val s = requireServer()
        return mcp.callByNameFull(s, "write_diary", buildJsonObject {
            put("content", content)
            if (title.isNotBlank()) put("title", title)
            if (date.isNotBlank()) put("date", date)
        })
    }

    // ---- text parsing helpers ---------------------------------------------------------------

    /** ref -> (updated_at, revision) from the [memory_details] blocks. */
    private fun parseDetails(raw: String): Map<String, Pair<String, String>> {
        val out = mutableMapOf<String, Pair<String, String>>()
        val regex = Regex("\\[memory_details ref=([^\\]]+)\\]([\\s\\S]*?)\\[/memory_details\\]")
        for (m in regex.findAll(raw)) {
            out[m.groupValues[1].trim()] = field(m.groupValues[2], "updated_at") to field(m.groupValues[2], "revision")
        }
        return out
    }

    /** A `key: value` line (YAML-ish text the service uses). */
    private fun field(body: String, key: String): String =
        Regex("^\\s*${Regex.escape(key)}:\\s*(.+)$", RegexOption.MULTILINE)
            .find(body)?.groupValues?.get(1)?.trim()?.trim('"', '\'') ?: ""

    /** Everything after a `label:` line, to the end of the block: the entry's own body. */
    private fun afterLabel(body: String, label: String): String {
        val at = body.indexOf(label)
        if (at < 0) return ""
        return body.substring(at + label.length).trimStart('\n').trimEnd()
    }

    /**
     * read_memory 的回答是「字段头 + 正文 + 机器记录」一整块，`body:` 之后一路到结尾都算正文，
     * 于是来源清单被当成正文显示了出来。而且后端这两类块都写得不太规整：
     *
     *     [source 1]
     *     source_id=source_ec84……source_system=serein_chat   ← 键值挤成串，没有换行
     *     message_id=ce5e11……ae9user                          ← 角色直接贴在 id 后面
     *
     *     [narrative_menu]key=arc:auto:……
     *     [2]scene: 一百个问题写到六十 2026-12-06
     *     (id=scene_ae87……)
     *     [/narrative_menu]
     *
     * 所以不能按「行首行尾」去匹配。这里一律从第一个机器块的起点切掉，剩下的才是人话；
     * 被切掉的部分交给 [parseSources] 变成结构化条目。
     */
    private fun cleanReadBody(body: String): String {
        val machine = Regex(
            "\\[(?:source|evidence|material|materials|narrative_menu|证据|来源|素材)",
            RegexOption.IGNORE_CASE,
        ).find(body)
        val text = if (machine != null) body.substring(0, machine.range.first) else body

        val meta = Regex(
            "^\\s*(comments|comment_count|bound_sources|sources|source_count|revision|" +
                "updated_at|created_at|status|domain|source_id|source_system|message_id|" +
                "conversation_id|material_count)\\s*[:=]\\s*\\S*\\s*$",
            RegexOption.IGNORE_CASE,
        )
        val heading = Regex("^\\s*(正文|内容|记忆内容)\\s*$")
        return text.lines()
            .filterNot { meta.matches(it) || heading.matches(it) }
            .joinToString("\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    private val SOURCE_HEAD = Regex(
        "\\[(?:source|evidence|证据|来源)\\s*(\\d+)?[^\\]]*\\]",
        RegexOption.IGNORE_CASE,
    )
    private val KEY_EQ = Regex("([A-Za-z_]{2,})\\s*=\\s*")
    private val MENU_OPEN = Regex("\\[narrative_menu\\]", RegexOption.IGNORE_CASE)
    private val MENU_ITEM = Regex(
        "\\[(\\d+)\\]\\s*([A-Za-z]+)\\s*:\\s*([^\\n(]*?)\\s*(?:\\(id=([^)\\n]*)\\))?\\s*(?=\\n|$)",
    )

    /**
     * 把正文后面那段机器记录拆成条目：`[source N]` 是一段对话消息，
     * `[narrative_menu]` 是一条叙事卷用到的素材（日记、场景、别的叙事卷）。
     */
    private fun parseSources(raw: String): List<MemorySource> {
        val out = ArrayList<MemorySource>()

        val menuStart = MENU_OPEN.find(raw)?.range?.first
        if (menuStart != null) {
            MENU_ITEM.findAll(raw.substring(menuStart)).forEach { m ->
                val title = m.groupValues[3].trim()
                val dated = Regex("^(.*?)[\\s·]*(\\d{4}-\\d{2}-\\d{2})\\s*$").find(title)
                out += MemorySource(
                    index = (m.groupValues[1].toIntOrNull() ?: out.size) + 1,
                    kind = m.groupValues[2].lowercase(),
                    time = dated?.groupValues?.get(2).orEmpty(),
                    excerpt = dated?.groupValues?.get(1)?.trim() ?: title,
                )
            }
        }

        val heads = SOURCE_HEAD.findAll(raw).toList()
        heads.forEachIndexed { i, head ->
            val start = head.range.last + 1
            val end = if (i + 1 < heads.size) heads[i + 1].range.first else raw.length
            val block = raw.substring(start, end)
            val pairs = KEY_EQ.findAll(block).toList()
            if (pairs.isEmpty()) return@forEachIndexed
            val map = HashMap<String, String>()
            pairs.forEachIndexed { j, pair ->
                val vStart = pair.range.last + 1
                val vEnd = if (j + 1 < pairs.size) pairs[j + 1].range.first else block.length
                map[pair.groupValues[1].lowercase()] =
                    block.substring(vStart, vEnd).trim().trim(',', ';')
            }
            var mid = map["message_id"].orEmpty()
            var role = map["role"] ?: map["speaker"] ?: ""
            // 后端有时把角色直接粘在 id 后面（……ae9user），拆开。
            val glued = Regex("^(\\S*?)(user|assistant)$", RegexOption.IGNORE_CASE).find(mid)
            if (role.isBlank() && glued != null && glued.groupValues[1].length > 12) {
                mid = glued.groupValues[1]
                role = glued.groupValues[2]
            }
            out += MemorySource(
                index = i + 1,
                kind = "message",
                role = role,
                time = map["time"] ?: map["sent_at"] ?: map["created_at"] ?: "",
                excerpt = map["content"] ?: map["text"] ?: map["quote"] ?: "",
                conversationId = map["conversation_id"].orEmpty(),
                messageId = mid,
            )
        }
        return out
    }

    /** 卡片上要显示的纯文本：列表摘要里也可能混着机器记录，统一在这里洗一遍。 */
    fun cleanForDisplay(text: String): String = cleanReadBody(text)

    /** A YAML block scalar: `key: |\n  line...` until the next key or end. */
    private fun yamlBlock(body: String, key: String): String {
        val m = Regex("^\\s*${Regex.escape(key)}:\\s*\\|\\s*\\n([\\s\\S]*?)(?=\\n\\s*[a-z_]+:|\\Z)", RegexOption.MULTILINE)
            .find(body) ?: return field(body, key)
        return m.groupValues[1].lines().map { it.trimStart() }.joinToString("\n").trim()
    }

    private fun JsonObject.string(key: String): String = (this[key] as? JsonPrimitive)?.content.orEmpty()

    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.content?.toIntOrNull()
}
