package com.cleo.cleos.ai

import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.CallRecord
import com.cleo.cleos.data.CallRecords
import com.cleo.cleos.data.MessageImage
import com.cleo.cleos.data.MessageImages
import com.cleo.cleos.data.RecapSection
import com.cleo.cleos.data.RecapTrigger
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.data.db.MessageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class RecapTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val start = LocalDateTime.of(2026, 9, 24, 21, 0).atZone(zone).toInstant().toEpochMilli()
    private val minute = 60_000L
    private val ta = CompanionEntity(id = 1, name = "星", apiBaseUrl = "", apiModel = "", createdAt = 0)

    /** Turns taking turns, the person first, a minute apart. */
    private fun chat(n: Int): List<MessageEntity> = (0 until n).map { i ->
        MessageEntity(
            id = i + 1L,
            conversationId = 1,
            role = if (i % 2 == 0) "user" else "assistant",
            content = "第${i + 1}条",
            createdAt = start + i * minute,
        )
    }

    @Test
    fun nothingIsFoldedWhileTheWindowHasRoom() {
        assertEquals(20, Recap.step(40))
        assertEquals(10, Recap.step(10))
        assertTrue(Recap.toFold(chat(60), 40).isEmpty())
        // What goes out verbatim: the window and its step, the newest.
        val sent = Recap.sent(chat(80), AppSettings(historySize = 40))
        assertEquals(60, sent.size)
        assertEquals(80L, sent.last().id)
    }

    @Test
    fun aFoldLeavesTheWindowAndEndsBeforeTheirTurn() {
        val live = chat(61)
        val batch = Recap.toFold(live, 40)
        // 61 - 40 = 21 would open the window on a reply; stopping one earlier keeps the pair together.
        assertEquals(20, batch.size)
        assertEquals(1L, batch.first().id)
        assertEquals("user", live[batch.size].role)
    }

    @Test
    fun aLongBacklogIsCaughtUpInPieces() {
        val live = chat(2000)
        val first = Recap.toFold(live, 40)
        // Only the last CATCH_UP messages before the window; the ones before them stay out.
        assertEquals(live[2000 - 40 - Recap.CATCH_UP].id, first.first().id)
        assertTrue(first.size in Recap.MAX_FOLD..Recap.MAX_FOLD + 1)
        assertEquals("user", live[live.indexOf(first.last()) + 1].role)
        // After it, the rest in the same way, until the window is all that is left.
        var rest = live.drop(live.indexOf(first.last()) + 1)
        var rounds = 1
        while (true) {
            val next = Recap.toFold(rest, 40)
            if (next.isEmpty()) break
            rest = rest.drop(next.size)
            rounds++
        }
        assertEquals(40, rest.size)
        assertEquals(4, rounds)
    }

    /**
     * The other way to decide the window: a share of the model's context instead of a number of
     * messages. A count cannot tell one "嗯" from a pasted chapter; a share folds on what the
     * request actually costs, and so folds sooner while the two are saying a lot.
     */
    @Test
    fun aFullContextFoldsSoonerThanACountOfMessagesWould() {
        val long = "这是一句很长的话".repeat(20)
        val live = (0 until 100).map { i ->
            MessageEntity(
                id = i + 1L,
                conversationId = 1,
                role = if (i % 2 == 0) "user" else "assistant",
                content = long,
                createdAt = start + i * minute,
            )
        }
        val counted = Recap.sent(live, AppSettings(historySize = 40))
        assertEquals(60, counted.size)
        // 8k × 40% is less than what the rest of a request needs, so the floor applies: about six
        // of these messages fit, where a count of 40 would have taken sixty.
        val byShare = AppSettings(recapTrigger = RecapTrigger.CONTEXT, recapPercent = 40, contextWindow = 8_000)
        val kept = Recap.sent(live, byShare)
        assertTrue(kept.size in 5..7)
        assertTrue(Recap.cost(kept) <= Recap.budget(byShare) + Recap.cost(live.last()))
        assertEquals("user", kept.first().role)
        // What is folded is what the window no longer holds, and it ends right before their turn.
        val batch = Recap.toFold(live, byShare)
        assertEquals(live.size - kept.size, batch.size)
        assertEquals(kept.first().id, live[batch.size].id)
    }

    @Test
    fun aShareOfABigWindowKeepsFarMoreThanACountWould() {
        val live = (0 until 400).map { i ->
            MessageEntity(id = i + 1L, conversationId = 1, role = if (i % 2 == 0) "user" else "assistant", content = "嗯", createdAt = start + i * minute)
        }
        // 128k × 70% less the reserve: a few tens of thousands of tokens, and nothing to fold.
        val roomy = AppSettings(recapTrigger = RecapTrigger.CONTEXT, recapPercent = 70, contextWindow = 128_000)
        assertEquals(400, Recap.sent(live, roomy).size)
        assertTrue(Recap.toFold(live, roomy).isEmpty())
        // The same conversation by count is already folding, a fold-sized piece at a time.
        val byCount = Recap.toFold(live, AppSettings(historySize = 40))
        assertTrue(byCount.isNotEmpty() && byCount.size <= Recap.MAX_FOLD)
        assertEquals("user", live[byCount.size].role)
    }

    @Test
    fun whatATokenizerWouldCountIsApproximatedTheSameWayEveryTurn() {
        assertEquals(4, Recap.estimate("你好世界"))
        assertEquals(3, Recap.estimate("hello world"))
        assertEquals(100, Recap.estimate("一".repeat(100)))
        assertTrue(Recap.estimate("一张图") > Recap.estimate("a"))
    }

    @Test
    fun theTranscriptReadsLikeTheChat() {
        val morning = start + 12 * 60 * minute
        val batch = listOf(
            MessageEntity(id = 1, conversationId = 1, role = "user", content = "今天好累\n想早点睡", createdAt = start),
            MessageEntity(id = 2, conversationId = 1, role = "assistant", content = "那就早点睡", createdAt = start + minute),
            // A call that said nothing, and its result: no line.
            MessageEntity(id = 3, conversationId = 1, role = "assistant", content = "", createdAt = start + minute + 1, toolCalls = "[]"),
            MessageEntity(id = 4, conversationId = 1, role = "tool", content = "已记下", createdAt = start + minute + 2, note = "记下了待办"),
            MessageEntity(
                id = 5,
                conversationId = 1,
                role = "user",
                content = "早",
                createdAt = morning,
                images = MessageImages.encode(listOf(MessageImage("a.jpg", 10, 10))),
            ),
            // Their answer to a request for a secret: the line, never the entry itself.
            MessageEntity(id = 6, conversationId = 1, role = "user", content = "（日记的内容）", createdAt = morning + minute, note = "给星看了9月3日的小秘密"),
            MessageEntity(id = 7, conversationId = 1, role = "assistant", content = "", createdAt = morning + 2 * minute, error = "网络出错"),
        )
        assertEquals(
            "9月24日\n21:00 对方：今天好累 想早点睡\n21:01 我：那就早点睡\n9月25日\n09:00 对方：早 [发了1张图]\n09:01 （给星看了9月3日的小秘密）",
            Recap.transcript(batch, zone),
        )
    }

    @Test
    fun theFoldIsWrittenOnTopOfTheOldRecap() {
        val request = Recap.request(ta, "小雨", "9月20日一起看了电影。", chat(2), zone)
        assertEquals(listOf("system", "user"), request.map { it.role })
        assertTrue(request[0].content.startsWith("你是星。你和小雨一直在手机上聊天。"))
        assertTrue(request[0].content.contains("不超过 ${Recap.LENGTH} 字"))
        assertEquals("【旧的前情提要】\n9月20日一起看了电影。\n\n【接下来的聊天记录】\n9月24日\n21:00 对方：第1条\n21:01 我：第2条", request[1].content)
        assertTrue(Recap.request(ta, "", null, chat(2), zone)[1].content.startsWith("【旧的前情提要】\n（还没有）"))
        // What the model sends back, without the heading it sometimes puts on.
        assertEquals("我们聊了猫。", Recap.clean("前情提要：我们聊了猫。\n"))
        assertEquals("我们聊了猫。", Recap.clean("【前情提要】\n我们聊了猫。"))
        assertNull(Recap.clean("  "))
    }

    @Test
    fun aRecapSpeaksOfCallsInItsOwnVoice() {
        val answered = MessageEntity(
            id = 1,
            conversationId = 1,
            role = "call",
            content = CallRecords.encode(CallRecord(answeredAt = start, endedAt = start + 3 * minute, incoming = true)),
            createdAt = start,
        )
        // Not "你": the recap is written as 我 / 对方, and one 你 here reads as the person.
        assertEquals("9月24日\n21:00 （我打来电话，打了3分钟）", Recap.transcript(listOf(answered), zone))
        val missed = answered.copy(
            id = 2,
            content = CallRecords.encode(CallRecord(incoming = true, outcome = "missed", endedAt = start)),
        )
        assertEquals("9月24日\n21:00 （我打来电话，对方没接）", Recap.transcript(listOf(missed), zone))
        val outgoing = answered.copy(
            id = 3,
            content = CallRecords.encode(CallRecord(answeredAt = start, endedAt = start + minute, incoming = false)),
        )
        assertEquals("9月24日\n21:00 （对方打来电话，打了1分钟）", Recap.transcript(listOf(outgoing), zone))
    }

    @Test
    fun theRecapEndsTheSystemPromptAndTheConversationFollows() {
        val now = LocalDateTime.of(2026, 9, 25, 1, 0).atZone(zone)
        val out = Prompt.messages(AppSettings(), ta, chat(3), now, recap = "我们聊了猫。")
        // The recap is what the TA remembers, not something the person said: it closes the
        // system prompt, and the conversation is read from there.
        assertTrue(out.first().content.contains("【前情提要】"))
        assertTrue(out.first().content.contains("我们聊了猫。"))
        assertFalse(out.last().content.contains("前情提要"))
        assertFalse(Prompt.messages(AppSettings(), ta, chat(3), now).first().content.contains("前情提要"))
    }

    @Test
    fun theFoldIsWrittenByThePersonsOwnSections() {
        val plain = Recap.request(ta, "小雨", null, chat(2), zone)[0].content
        // Nothing is built in: with no sections the fold is asked for a recap and nothing else.
        assertFalse(plain.contains("写法："))
        assertTrue(plain.contains("记录里「我」是你，「对方」是小雨。"))

        val sections = listOf(
            RecapSection("a", title = "约好的事", instruction = "写清楚哪天、做什么。"),
            RecapSection("b", enabled = false, title = "停用的", instruction = "不该出现。"),
            RecapSection("c", instruction = "只有说明，没有标题。"),
            RecapSection("d"),
        )
        val out = Recap.request(ta, "小雨", null, chat(2), zone, sections)[0].content
        assertTrue(out.contains("写法：\n【约好的事】\n写清楚哪天、做什么。"))
        assertTrue(out.contains("只有说明，没有标题。"))
        // Turning one off leaves the others alone, and one with no words says nothing.
        assertFalse(out.contains("停用的"))
        assertFalse(out.contains("不该出现"))
        assertFalse(out.contains("【】"))
    }

    /**
     * The rule over the sections, as Operit has: one layer that says how the recap is written,
     * above the sections that say what to keep. It goes in before the sections, so a section is
     * read as an instance of the rule rather than as a rival to it.
     */
    @Test
    fun oneRuleCoversAllTheSectionsAndComesBeforeThem() {
        val sections = listOf(RecapSection("a", title = "约好的事", instruction = "写清楚哪天、做什么。"))
        val rule = "先写约定和称呼，再写最近发生的事；不确定的略过，不要自己补。"
        val out = Recap.request(ta, "小雨", null, chat(2), zone, sections, rule)[0].content
        assertTrue(out.contains("总的要求：\n$rule"))
        assertTrue(out.indexOf(rule) < out.indexOf("写法："))
        // A rule with sections turned off everywhere still stands on its own.
        val alone = Recap.request(ta, "小雨", null, chat(2), zone, emptyList(), rule)[0].content
        assertTrue(alone.contains(rule))
        assertFalse(alone.contains("写法："))
        // Blank says nothing: no heading, no empty line where a rule would be.
        assertFalse(Recap.request(ta, "小雨", null, chat(2), zone, sections, "  ")[0].content.contains("总的要求"))
        assertFalse(plainContainsRule())
    }

    /**
     * 手动总结：不等窗口装满就折，只留最近几条原样带 —— 点完还能看见刚才聊的那几轮。
     */
    @Test
    fun aManualSummaryFoldsEverythingButTheNewestFewLines() {
        val s = AppSettings(historySize = 40)
        // 窗口还很空，自动折叠什么都不动。
        assertTrue(Recap.toFold(chat(20), s).isEmpty())
        // 手动点一下：20 条留最后 6 条，折前 14 条。
        val manual = Recap.manual(chat(20), s)
        assertEquals(14, manual.size)
        assertEquals(1L, manual.first().id)
        assertEquals(14L, manual.last().id)
        // 留的 6 条从对方的开口开始，不把一轮问答拆开。
        assertEquals("user", chat(20)[manual.size].role)
        // 太少的时候不折：连 6 条都不到，说了等于没说。
        assertTrue(Recap.manual(chat(6), s).isEmpty())
        assertTrue(Recap.manual(chat(3), s).isEmpty())
        // 一批照样不超过 MAX_FOLD，积压很多时分几次点。
        assertEquals(Recap.MAX_FOLD, Recap.manual(chat(2000), s).size)
    }

    private fun plainContainsRule(): Boolean =
        Recap.request(ta, "小雨", null, chat(2), zone, emptyList(), "")[0].content.contains("总的要求")
}
