package com.cleo.cleos.ai

import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.MessageAudio
import com.cleo.cleos.data.MessageAudios
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.data.db.MessageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** The voice's tone tags: where they are written, where they are read, and what reaches the screen. */
class SpeechTagsTest {
    private fun ta() = CompanionEntity(id = 1, name = "沐", persona = "", apiBaseUrl = "", apiModel = "", createdAt = 0)

    @Test fun aTagGoesAndTheWordsStay() {
        assertEquals("你回来啦。", SpeechTags.strip("[softly] 你回来啦。"))
        assertEquals("我——才不是……好吧，有一点。", SpeechTags.strip("我——才不是……[flustered] 好吧，有一点。"))
        assertEquals("哎……过来。说给我听。", SpeechTags.strip("[voice softening] 哎……过来。[exhales] 说给我听。"))
    }

    @Test fun aBracketWithChineseInItIsAnActionNotATag() {
        assertEquals("[摸摸] 乖", SpeechTags.strip("[摸摸] 乖"))
        // A Chinese bracket that is not on Breeze's list stays an action too.
        assertEquals("[难过] 乖", SpeechTags.strip("[难过] 乖"))
    }

    @Test fun breezeEventWordsAreMarkersButOnlyThem() {
        // Breeze's fixed events strip from the screen...
        assertEquals("我在。说吧。", SpeechTags.strip("[叹气] 我在。[轻笑] 说吧。"))
        assertEquals(2, SpeechTags.count("[叹气] 我在。[轻笑] 说吧。"))
        // ...and a half one at the cut is dropped rather than said.
        assertEquals("[叹气] 嗯", SpeechTags.trimOpen("[叹气] 嗯 [轻"))
        // Made-up brackets and ElevenLabs' English tones are not Breeze events: they survive strip.
        assertEquals("[真的假的] 好", SpeechTags.strip("[真的假的] 好"))
    }

    @Test fun aStickerTokenSurvives() {
        assertEquals("[[sticker:摸摸]]", SpeechTags.strip("[[sticker:摸摸]]"))
    }

    @Test fun aLineCutInsideATagLosesTheHalfTag() {
        assertEquals("[softly] 嗯", SpeechTags.trimOpen("[softly] 嗯 [half"))
        assertEquals("[softly] 嗯", SpeechTags.trimOpen("[softly] 嗯"))
    }

    @Test fun theCountIsTakenByTheRuleThatStrips() {
        val line = "[softly] 你回来啦。[laughs] 今天……" +
            "[voice low and slow, half a smile in it] 有点想你。[摸摸] [[sticker:摸摸]]"
        assertEquals(3, SpeechTags.count(line))
        // 数的就是剥的：剥完一个不剩。
        assertEquals(0, SpeechTags.count(SpeechTags.strip(line)))
        // 中文方括号和表情包是人打的，两边都不碰。
        assertEquals(0, SpeechTags.count("[摸摸] 乖 [[sticker:摸摸]]"))
    }

    @Test fun anOldRecordingHasNoTagCountRatherThanZero() {
        // 插桩之前的录音没有这个字段，读出来必须是「不知道」，不能是 0。
        assertEquals(null, MessageAudios.decode("""{"file":"a.wav","ms":1200}""")?.tags)
        assertEquals(4, MessageAudios.decode(MessageAudios.encode(MessageAudio("a.wav", 1200, tags = 4)))?.tags)
        // 没数的时候字段根本不写，旧版本读这份 JSON 不会遇到一个多余的键。
        assertFalse(MessageAudios.encode(MessageAudio("a.wav", 1200)).contains("tags"))
    }

    private val now = ZonedDateTime.of(2026, 12, 12, 23, 40, 0, 0, ZoneId.of("Asia/Shanghai"))
    private val history = listOf(
        MessageEntity(id = 1, conversationId = 1, role = "user", content = "在吗", createdAt = 1),
    )

    private fun turn(engine: String, tools: Set<ToolGroup>) = Prompt.messages(
        AppSettings(userName = "Cleo", speechEngine = engine),
        ta(),
        history,
        now,
        tools = tools,
    )

    @Test fun theTagsLiveWhereTheyCanBeCached() {
        val voice = turn("elevenlabs", setOf(ToolGroup.Speak))
        // 手册是常量，随「能不能发语音」和引擎变，都是设置：放进系统提示才吃得到前缀缓存。
        // 放在最后一轮等于每轮全价重发三千多字。
        assertTrue(voice.first().content.contains("[softly]"))
        assertFalse(voice.last().content.contains("[softly]"))
        // 而且是尾部：加一张表情包只让它自己那一段失效。
        assertTrue(voice.first().content.indexOf("[softly]") > voice.first().content.indexOf("这是手机上的聊天"))

        val otherEngine = turn("minimax", setOf(ToolGroup.Speak))
        assertFalse(otherEngine.first().content.contains("[softly]"))

        val textOnly = turn("elevenlabs", setOf(ToolGroup.Todos))
        assertFalse("no voice, no tags", textOnly.first().content.contains("[softly]"))
    }

    @Test fun eachEngineGetsOnlyItsOwnHandbook() {
        // Each handbook names its own engine in its opening line: the reliable marker of which
        // one was injected. [softly] is not usable here — the shared send_voice tool also mentions it.
        val eleMark = "语音链路是 ElevenLabs"
        val breezeMark = "语音链路是 Breeze"

        val ele = turn("elevenlabs", setOf(ToolGroup.Speak)).first().content
        assertTrue(ele.contains(eleMark))
        assertFalse("ElevenLabs must not see Breeze's handbook", ele.contains(breezeMark))

        val breeze = turn("breeze", setOf(ToolGroup.Speak)).first().content
        assertTrue(breeze.contains(breezeMark))
        assertFalse("Breeze must not see ElevenLabs' handbook", breeze.contains(eleMark))

        // Neither handbook when there is no voice, whatever the engine.
        val textOnly = turn("breeze", setOf(ToolGroup.Todos)).first().content
        assertFalse(textOnly.contains(breezeMark))
        assertFalse(textOnly.contains(eleMark))
    }
}
