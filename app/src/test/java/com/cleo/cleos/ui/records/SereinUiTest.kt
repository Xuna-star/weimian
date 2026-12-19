package com.cleo.cleos.ui.records

import androidx.compose.ui.graphics.Color
import com.cleo.cleos.glass.GlassPalettes
import com.cleo.cleos.ui.theme.SereinUiThemes
import com.cleo.cleos.ui.theme.glassPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SereinUiTest {
    @Test
    fun everyThemeHasItsOwnUiPalette() {
        val all = SereinUiThemes.all
        assertEquals(8, all.size)
        for (i in 0..7) {
            val ui = SereinUiThemes.of(i)
            assertEquals(i, ui.id)
            assertTrue(ui.name.isNotBlank())
            assertTrue(ui.ink != Color.Transparent && ui.gold != Color.Transparent)
        }
        // 七个新主题各自的文字色互不相同，原版·初雨也是独立的一套
        val inks = (0..7).map { SereinUiThemes.of(it).ink }
        assertEquals(8, inks.distinct().size)
    }

    @Test
    fun legacyKeepsItsOwnPaletteAfterAnyPreviousTheme() {
        // 依次切过 7 个新主题，再切到原版·初雨：必须返回第 8 套色板，不残留上一版
        for (prev in 0..6) {
            SereinUiThemes.of(prev)
            val legacy = SereinUiThemes.of(SereinUiThemes.LEGACY)
            assertEquals(7, legacy.id)
            assertEquals("原版 · 初雨", legacy.name)
            assertEquals(Color(0xFFD0A86F), legacy.gold)
            assertEquals(Color(0xFF46506A), legacy.ink)
            assertEquals(Color(0xFFF9F0E0), legacy.paper)
            assertNotEquals(SereinUiThemes.of(prev).ink, legacy.ink)
        }
    }

    @Test
    fun unknownOrMissingThemeFallsBackToLegacyNotPrevious() {
        SereinUiThemes.of(3)
        assertEquals(7, SereinUiThemes.of(null).id)
        assertEquals(7, SereinUiThemes.of(-1).id)
        assertEquals(7, SereinUiThemes.of(99).id)
    }


    @Test
    fun themedGlassPaletteFollowsThemeAndDropsPreviousTheme() {
        val base = GlassPalettes.build(dark = false)
        // 逐个主题套到原生玻璃色板：文字/主按钮色始终等于当前主题墨色，玻璃染色随主题变化
        for (i in 0..7) {
            val ui = SereinUiThemes.of(i)
            val themed = ui.glassPalette(base)
            if (i == 7) assertEquals(base, themed) else assertEquals(ui.ink, themed.accentContent)
            assertEquals(base.partDefaults, themed.partDefaults)
            assertEquals(base.parts.keys, themed.parts.keys)
            base.parts.forEach { (key, value) ->
                val actual = themed.parts.getValue(key)
                assertEquals(value.tint.alpha, actual.tint.alpha)
                assertEquals(value, actual.copy(tint = value.tint))
            }
        }
        val blue = SereinUiThemes.of(3).glassPalette(base)
        val legacy = SereinUiThemes.of(7).glassPalette(base)
        assertNotEquals(blue.surface.tint, legacy.surface.tint)
        assertNotEquals(blue.content, legacy.content)
        // 原生玻璃的折射/倒角保持原样，只换颜色
        assertEquals(base.bar.refraction, legacy.bar.refraction)
        assertEquals(base.surface.blur, legacy.surface.blur)
    }
}
