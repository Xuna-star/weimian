package com.cleo.cleos.ai

import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.data.db.LoreEntity
import com.cleo.cleos.data.db.StickerEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * A provider caches the request up to the first byte that differs; everything after it is billed
 * again. So the same settings have to produce the same bytes, not merely the same content in
 * another order — a set walked differently, a JSON key written differently, and the whole
 * conversation after that point is priced as new.
 *
 * The bodies here are built by [requestBody], the same function that writes the wire request.
 */
class PromptStabilityTest {
    private val settings = AppSettings(userName = "Cleo", speechEngine = "elevenlabs", weatherCity = "杭州")
    private val ta = CompanionEntity(
        id = 1, name = "沐", persona = "你说话慢，喜欢夜里聊天。",
        apiBaseUrl = "", apiModel = "", createdAt = 0,
    )
    private val stickers = listOf(
        StickerEntity(id = 1, name = "兔子晕倒", description = "转圈圈倒下", file = "a.png", width = 1, height = 1, createdAt = 1),
        StickerEntity(id = 2, name = "猫猫点头", description = "在听", file = "b.png", width = 1, height = 1, createdAt = 2),
    )
    private val lore = listOf(
        LoreEntity(id = 1L, companionId = 1L, book = "世界观", title = "星历", keys = "", content = "星历 782 年，城市建在海上。", createdAt = 0L, updatedAt = 0L),
    )
    private val all = ToolGroup.entries.toSet()

    /** Everything the prefix is made of: the system turn and the tool list, as sent. */
    private fun prefix(groups: Set<ToolGroup>): String {
        val system = Prompt.system(
            settings, ta, groups, stickers = stickers, lore = lore,
            incomingCalls = true, instantLetters = true,
        )
        val specs = ToolSpecs.offered(groups, incomingCalls = true, instantLetters = true)
        return requestBody("test-model", listOf(ApiMessage("system", system)), specs).toString()
    }

    @Test
    fun theSameSettingsWriteTheSameBytes() {
        assertEquals(prefix(all), prefix(all))
    }

    @Test
    fun theOrderTheGroupsWereTurnedOnInDoesNotMatter() {
        // A HashSet walks in hash order, a reversed LinkedHashSet in the opposite one. If any rule
        // is ever built by looping over the groups, these three stop matching.
        assertNotEquals("the two orders have to differ, or this proves nothing", all.toList(), HashSet(all).toList())
        assertEquals(prefix(all), prefix(HashSet(all)))
        assertEquals(prefix(all), prefix(all.reversed().toSet()))
    }
}
