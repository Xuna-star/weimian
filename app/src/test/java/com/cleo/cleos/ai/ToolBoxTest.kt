package com.cleo.cleos.ai

import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.Companions
import com.cleo.cleos.data.DiaryBlock
import com.cleo.cleos.data.DiaryBlocks
import com.cleo.cleos.data.db.DiaryDao
import com.cleo.cleos.data.db.DiaryEntryEntity
import com.cleo.cleos.data.db.LetterEntity
import com.cleo.cleos.data.db.TodoDao
import com.cleo.cleos.data.db.TodoEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class ToolBoxTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val nowMillis = ZonedDateTime.of(2026, 9, 23, 15, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val today = LocalDate.of(2026, 9, 23)
    private val todos = FakeTodos()
    private val diary = FakeDiary()
    private val weatherCalls = mutableListOf<String>()
    private val weather = object : WeatherSource {
        override suspend fun report(city: String, days: Int): WeatherReport {
            weatherCalls += city
            return WeatherReport(city, "地点：$city\n现在：晴")
        }
    }
    /** Requests to see a secret, with the TA who asked. */
    private val asked = mutableListOf<Pair<Long, SecretRequest>>()
    private val letters = mutableListOf<LetterEntity>()
    private val box = ToolBox(
        todos,
        diary,
        weather,
        requests = { ta -> asked.filter { it.first == ta }.map { it.second } },
        letters = { ta -> letters.filter { it.companionId == ta } },
        clock = { nowMillis },
        zone = { zone },
    )
    private val all = AppSettings(tools = ToolGroup.entries.toSet())

    private fun run(name: String, args: String, settings: AppSettings = all, companionId: Long = Companions.FIRST) =
        runBlocking { box.run(ToolCall("c", name, args), settings, companionId = companionId) }

    @Test
    fun phoneToolsRequireSeparateConsentAndPrivateIdentityAndNeverAppearInGroup() = runBlocking {
        var battery=0;var usage=0;var apps=0
        val source=object: PhoneStatusSource {
            override suspend fun battery():String { battery++;return "fixture battery" }
            override suspend fun usage():String { usage++;return "fixture usage" }
            override suspend fun appUsage():String { apps++;return "fixture apps" }
        }
        val phoneBox=ToolBox(todos,diary,weather,phoneStatus=source)
        val onlyBattery=AppSettings(tools=setOf(ToolGroup.PhoneBattery))
        val onlyUsage=AppSettings(tools=setOf(ToolGroup.PhoneUsage))
        val onlyApps=AppSettings(tools=setOf(ToolGroup.PhoneAppUsage))
        val allPhone=AppSettings(tools=setOf(ToolGroup.PhoneBattery,ToolGroup.PhoneUsage,ToolGroup.PhoneAppUsage))
        assertEquals(listOf("get_phone_battery"),phoneBox.specs(onlyBattery.tools).map{it.name})
        assertEquals(listOf("get_phone_usage"),phoneBox.specs(onlyUsage.tools).map{it.name})
        assertEquals(listOf("get_app_usage"),phoneBox.specs(onlyApps.tools).map{it.name})
        assertTrue(GroupToolRules.offered(allPhone).isEmpty())
        for (name in listOf("get_phone_battery","get_phone_usage","get_app_usage")) {
            val call=ToolCall("phone",name,"{}")
            phoneBox.run(call,AppSettings(),1,2)
            phoneBox.run(call,allPhone,-1,2)
            phoneBox.run(call,allPhone,0,2)
            phoneBox.run(call,allPhone,1,0)
        }
        phoneBox.run(ToolCall("p","get_phone_usage","{}"),onlyBattery,1,2)
        phoneBox.run(ToolCall("p","get_phone_battery","{}"),onlyUsage,1,2)
        phoneBox.run(ToolCall("p","get_app_usage","{}"),onlyUsage,1,2)
        assertEquals(0,battery);assertEquals(0,usage);assertEquals(0,apps)
        assertEquals("fixture battery",phoneBox.run(ToolCall("p","get_phone_battery","{}"),onlyBattery,1,2).result)
        assertEquals("fixture usage",phoneBox.run(ToolCall("p","get_phone_usage","{}"),onlyUsage,1,2).result)
        assertEquals("fixture apps",phoneBox.run(ToolCall("p","get_app_usage","{}"),onlyApps,1,2).result)
        assertEquals(1,battery);assertEquals(1,usage);assertEquals(1,apps)
    }

    @Test
    fun disabledPhotoToolsCannotSearchOrDownloadEvenWhenModelCallsThem() {
        var networkCalls = 0
        val photos = PhotoBook(object : PhotoSource {
            override suspend fun search(query: String): List<PhotoCandidate> { networkCalls++; return emptyList() }
            override suspend fun download(candidate: PhotoCandidate): DownloadedPhoto = error("must not download")
        })
        val photoBox = ToolBox(todos, diary, weather, photos = photos)
        val settings = AppSettings(tools = emptySet())
        for (call in listOf(ToolCall("a", "search_photos", """{"query":"cat"}"""),
            ToolCall("b", "share_photo", """{"id":"145e0b37-0577-416b-8d05-27c0b0bdde46"}"""))) {
            val out = runBlocking { photoBox.run(call, settings, 1, 2) }
            assertNull(out.photo)
            assertTrue(out.note.contains("设置里关着"))
        }
        assertEquals(0, networkCalls)
    }

    @Test
    fun secretExcerptCardKeepsOnlyTheSharedTextThroughStorage() {
        val share = SecretShare(9, "只分享这句\n第二行")
        assertEquals(share, SecretShares.decode(SecretShares.encode(share)))
        assertNull(SecretShares.decode("broken"))
    }

    @Test
    fun theLocalDiaryToolsAreGone() {
        // 日记改由外部库的 MCP 工具提供。本地这三个名字若还留着，模型会在两套同名工具之间摇摆，
        // 而这里的一套既读不到那套的内容，也可能把没分享说成分享了。
        assertNull(ToolSpecs.byName["read_diary"])
        assertNull(ToolSpecs.byName["write_diary"])
        assertNull(ToolSpecs.byName["share_my_secret"])
    }

    @Test
    fun addTodoStoresItAndSaysWhere() {
        val out = run("add_todo", """{"title":" 交报告 ","due":"2026-9-24","note":"发到邮箱"}""")
        val t = todos.rows.single()
        assertEquals("交报告", t.title)
        assertEquals(LocalDate.of(2026, 9, 24).toEpochDay(), t.dueDay)
        assertEquals("发到邮箱", t.note)
        assertTrue(out.result, out.result.contains("#${t.id} 交报告"))
        assertTrue("the model can check its date arithmetic", out.result.contains("2026-09-24（周四，明天）"))
        assertEquals("记下了待办「交报告」 · 9月24日", out.note)
    }

    @Test
    fun aDateItCannotReadIsSentBackNotGuessed() {
        val out = run("add_todo", """{"title":"交报告","due":"明天"}""")
        assertTrue(todos.rows.isEmpty())
        assertEquals("记待办没成：日期没写对", out.note)
        assertTrue(out.result.contains("2026-09-24"))
    }

    @Test
    fun listShowsDatedFirstAndFlagsOverdue() {
        todos.rows += TodoEntity(id = 1, title = "买牛奶", createdAt = 1)
        todos.rows += TodoEntity(id = 2, title = "交报告", dueDay = today.minusDays(3).toEpochDay(), createdAt = 2)
        todos.rows += TodoEntity(id = 3, title = "洗衣服", done = true, doneAt = nowMillis, createdAt = 3)
        val out = run("list_todos", "")
        val lines = out.result.lines()
        assertEquals("没做完的 2 条：", lines[0])
        assertTrue(lines[1], lines[1].startsWith("#2 交报告") && lines[1].endsWith("已过期"))
        assertTrue(lines[2].startsWith("#1 买牛奶"))
        assertFalse(out.result.contains("洗衣服"))
        assertEquals("看了一眼待办（2 条没做完）", out.note)
        assertTrue(run("list_todos", """{"include_done":true}""").result.contains("#3 洗衣服"))
    }

    @Test
    fun tickingATodoAndEmptyFieldsTouchNothingElse() {
        todos.rows += TodoEntity(id = 7, title = "交报告", note = "发到邮箱", dueDay = today.toEpochDay(), createdAt = 1)
        // Weaker models fill every optional field with "".
        val out = run("update_todo", """{"id":"#7","done":true,"title":"","note":"","due":""}""")
        val t = todos.rows.single()
        assertTrue(t.done)
        assertEquals(nowMillis, t.doneAt)
        assertEquals("发到邮箱", t.note)
        assertEquals(today.toEpochDay(), t.dueDay)
        assertEquals("把「交报告」打了勾", out.note)
    }

    @Test
    fun noneClearsADate() {
        todos.rows += TodoEntity(id = 7, title = "交报告", dueDay = today.toEpochDay(), createdAt = 1)
        val out = run("update_todo", """{"id":7,"due":"none"}""")
        assertNull(todos.rows.single().dueDay)
        assertEquals("改了待办「交报告」", out.note)
    }

    @Test
    fun anUnknownIdSaysSo() {
        val out = run("update_todo", """{"id":99,"done":true}""")
        assertEquals("改待办没成：没找到这一条", out.note)
        assertTrue(out.result.contains("list_todos"))
    }

    @Test
    fun secretsAreListedByDateOnlyWithWhatWasAnswered() {
        diary.rows += entry(4, today.minusDays(1), "昨天的事", "内容", secret = true)
        diary.rows += entry(7, today, "今天的事", "内容", secret = true)
        diary.rows += entry(9, today, "不是秘密", "内容")
        asked += Companions.FIRST to SecretRequest(diaryId = 4, day = today.minusDays(1).toEpochDay(), status = SecretRequest.DECLINED)
        val out = run("list_secrets", "{}")
        assertTrue(out.result.contains("对方有 2 个小秘密"))
        assertTrue(out.result.contains("#4 2026-09-22（周二，昨天） · 你问过，对方没给看"))
        assertTrue(out.result.contains("#7 2026-09-23"))
        assertFalse(out.result.contains("事"))
        assertEquals("数了数你的小秘密：2 个", out.note)
        // Another TA sees the same secrets, but not what the first one asked.
        val second = run("list_secrets", "{}", companionId = 2).result
        assertTrue(second.contains("对方有 2 个小秘密"))
        assertFalse(second.contains("你问过"))
    }

    @Test
    fun askingPutsACardToThePersonAndTellsTheModelNothing() {
        diary.rows += entry(7, today, "今天的事", "其实我有点想哭", secret = true)
        val out = run("request_secret", """{"id":7,"reason":"想知道你今天怎么了"}""")
        val card = out.request!!
        assertEquals(7L, card.diaryId)
        assertEquals("今天的事", card.title)
        assertEquals("想知道你今天怎么了", card.reason)
        assertEquals(SecretRequest.PENDING, card.status)
        assertEquals("", out.note)
        assertFalse(out.result.contains("今天的事") || out.result.contains("想哭"))
        // Asking again while the card waits makes no second card; another TA can still ask.
        asked += Companions.FIRST to card
        assertNull(run("request_secret", """{"id":7}""").request)
        assertEquals(7L, run("request_secret", """{"id":7}""", companionId = 2).request?.diaryId)
    }

    @Test
    fun onlySecretsCanBeAskedFor() {
        diary.rows += entry(9, today, "普通的", "内容")
        val out = run("request_secret", """{"id":9}""")
        assertNull(out.request)
        assertEquals("请求看小秘密没成：没找到这个小秘密", out.note)
    }

    @Test
    fun lettersAreReadAsTheyArrivedNotBefore() {
        val hour = 3_600_000L
        fun letter(id: Long, author: String, text: String, at: Long, deliverAt: Long?, readAt: Long? = null, ta: Long = Companions.FIRST) =
            LetterEntity(id = id, companionId = ta, author = author, content = text, createdAt = at, deliverAt = deliverAt, readAt = readAt)
        assertEquals("翻了翻信：还没有", run("read_letters", "{}").note)
        letters += letter(1, LetterEntity.AUTHOR_ME, "最近睡得不好", nowMillis - 48 * hour, nowMillis - 48 * hour)
        letters += letter(2, LetterEntity.AUTHOR_AI, "那就早点关灯", nowMillis - 46 * hour, nowMillis - 44 * hour, readAt = nowMillis - 30 * hour)
        letters += letter(3, LetterEntity.AUTHOR_ME, "还没写完的草稿", nowMillis - hour, null)
        letters += letter(4, LetterEntity.AUTHOR_AI, "还在路上的回信", nowMillis - hour, nowMillis + 3 * hour)
        letters += letter(5, LetterEntity.AUTHOR_AI, "刚到、还没拆的", nowMillis - 2 * hour, nowMillis - hour)
        letters += letter(6, LetterEntity.AUTHOR_AI, "别的 TA 的信", nowMillis - hour, nowMillis - hour, ta = 2)
        val out = run("read_letters", "{}")
        assertEquals("翻了翻你们的信（3 封）", out.note)
        val r = out.result
        assertFalse(r.contains("草稿") || r.contains("还在路上") || r.contains("别的 TA"))
        assertTrue("newest first", r.indexOf("刚到") < r.indexOf("早点关灯") && r.indexOf("早点关灯") < r.indexOf("睡得不好"))
        assertTrue(r.contains("你写的】（对方还没拆开）\n刚到、还没拆的"))
        assertTrue(r.contains("对方写的】\n最近睡得不好"))
        assertEquals("翻了翻信：还没有", run("read_letters", "{}", companionId = 3).note)
    }

    @Test
    fun weatherFallsBackToTheCityInSettingsAndAsksWhenThereIsNone() {
        assertEquals("查了杭州的天气", run("get_weather", "{}", all.copy(weatherCity = "杭州")).note)
        assertEquals(listOf("杭州"), weatherCalls)
        val none = run("get_weather", "{}")
        assertEquals("查天气没成：不知道在哪个城市", none.note)
        assertEquals(1, weatherCalls.size)
    }

    @Test
    fun brokenArgumentsAndUnknownToolsAreReportedNotThrown() {
        assertEquals("记待办没成：参数写错了", run("add_todo", """{"title":"交""").note)
        assertEquals("想用的工具不存在：delete_everything", run("delete_everything", "{}").note)
    }

    private fun entry(
        id: Long,
        day: LocalDate,
        title: String,
        text: String,
        author: String = DiaryEntryEntity.AUTHOR_ME,
        secret: Boolean = false,
        companionId: Long? = if (author == DiaryEntryEntity.AUTHOR_AI) Companions.FIRST else null,
    ) = DiaryEntryEntity(
        id = id,
        day = day.toEpochDay(),
        title = title,
        blocks = DiaryBlocks.encode(listOf(DiaryBlock.Text(text))),
        createdAt = id,
        updatedAt = id,
        author = author,
        secret = secret,
        companionId = companionId,
    )
}

private class FakeTodos : TodoDao {
    val rows = mutableListOf<TodoEntity>()
    override fun observeAll(): Flow<List<TodoEntity>> = flowOf(rows.toList())
    override fun observeDoneCount(): Flow<Int> = flowOf(rows.count { it.done })
    override suspend fun get(id: Long) = rows.firstOrNull { it.id == id }
    override suspend fun insert(todo: TodoEntity): Long {
        val id = (rows.maxOfOrNull { it.id } ?: 0) + 1
        rows += todo.copy(id = id)
        return id
    }
    override suspend fun upsert(todo: TodoEntity) {
        rows.removeAll { it.id == todo.id }
        rows += todo
    }
    override suspend fun delete(todo: TodoEntity) {
        rows.removeAll { it.id == todo.id }
    }
    override suspend fun all() = rows.toList()
    override suspend fun insertAll(items: List<TodoEntity>) {
        rows += items
    }
    override suspend fun clear() = rows.clear()
}

private class FakeDiary : DiaryDao {
    val rows = mutableListOf<DiaryEntryEntity>()
    private val newest get() = rows.sortedWith(compareByDescending<DiaryEntryEntity> { it.day }.thenByDescending { it.createdAt })
    override fun observeAll(): Flow<List<DiaryEntryEntity>> = flowOf(newest)
    private fun writtenBy(e: DiaryEntryEntity, ta: Long) = e.author == DiaryEntryEntity.AUTHOR_AI && e.companionId == ta
    override fun observeWrittenBy(companionId: Long): Flow<Int> = flowOf(rows.count { writtenBy(it, companionId) })
    override suspend fun deleteWrittenBy(companionId: Long) {
        rows.removeAll { writtenBy(it, companionId) }
    }
    override suspend fun get(id: Long) = rows.firstOrNull { it.id == id }

    // The same visibility as the real queries: never a secret; the person's when [mine];
    // of the TAs' entries, only [own]'s.
    private fun readable(e: DiaryEntryEntity, mine: Boolean, own: Long) =
        (mine && !e.secret && e.author == DiaryEntryEntity.AUTHOR_ME) || writtenBy(e, own)
    override suspend fun onDay(day: Long, mine: Boolean, own: Long) = rows.filter { it.day == day && readable(it, mine, own) }
    override suspend fun recent(mine: Boolean, own: Long, limit: Int) = newest.filter { readable(it, mine, own) }.take(limit)

    /** LIKE '%q%' with ! as the escape character, as the real query. */
    override suspend fun search(pattern: String, mine: Boolean, own: Long, limit: Int): List<DiaryEntryEntity> {
        val q = pattern.removePrefix("%").removeSuffix("%").replace("!%", "%").replace("!_", "_").replace("!!", "!")
        return newest.filter { readable(it, mine, own) && (it.title.contains(q, ignoreCase = true) || it.blocks.contains(q, ignoreCase = true)) }
            .take(limit)
    }
    override suspend fun since(since: Long, mine: Boolean, own: Long, limit: Int) =
        newest.filter { it.createdAt > since && readable(it, mine, own) }.take(limit)
    override suspend fun secrets() = newest.filter { it.secret && it.author == DiaryEntryEntity.AUTHOR_ME }
    override suspend fun secretsOnDay(day: Long) = rows.count { it.secret && it.author == DiaryEntryEntity.AUTHOR_ME && it.day == day }
    override suspend fun insert(entry: DiaryEntryEntity): Long {
        val id = if (entry.id != 0L) entry.id else (rows.maxOfOrNull { it.id } ?: 0) + 1
        rows += entry.copy(id = id)
        return id
    }
    override suspend fun update(entry: DiaryEntryEntity) {
        rows.replaceAll { if (it.id == entry.id) entry else it }
    }
    override suspend fun delete(id: Long) {
        rows.removeAll { it.id == id }
    }
    override suspend fun all() = rows.toList()
    override suspend fun insertAll(items: List<DiaryEntryEntity>) {
        rows += items
    }
    override suspend fun clear() = rows.clear()
}
