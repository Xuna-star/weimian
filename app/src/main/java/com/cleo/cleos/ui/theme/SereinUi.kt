package com.cleo.cleos.ui.theme

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.cleo.cleos.glass.GlassPalette
import com.cleo.cleos.glass.GlassStyle

/**
 * 一套细雨主题在原生界面里的 UI 色板（按钮、胶囊、边框、信笺、文字、页码、导航、宝石微光）。
 * 与 `_3d/serein_street/web/src/atelier.js` 的 palette 逐项对应：
 * stone / wood / gold / velvet / deep / petal / gem / glass / paper / key / floor / ink。
 * 原版·初雨（id=7）使用独立的第 8 行色板，不沿用上一次选择的主题。
 */
data class SereinUiColors(
    val id: Int,
    val name: String,
    val gold: Color,
    val ink: Color,
    val capsule: Color,
    val paper: Color,
    val velvet: Color,
    val nav: Color,
    val gem: Color,
    val petal: Color,
    val onAccent: Color,
) {
    val accent: Color get() = ink
    val border: Color get() = gold.copy(alpha = 0.62f)
    val paperEdge: Color get() = gold.copy(alpha = 0.34f)
    val softInk: Color get() = ink.copy(alpha = 0.68f)
    val faintInk: Color get() = ink.copy(alpha = 0.12f)
}

object SereinUiThemes {
    const val LEGACY = 7
    private fun c(hex: Long) = Color(0xFF000000L or hex)

    private fun theme(
        id: Int, name: String,
        stone: Long, wood: Long, gold: Long, velvet: Long, deep: Long, petal: Long,
        gem: Long, glass: Long, paper: Long, key: Long, floor: Long, ink: Long,
    ): SereinUiColors {
        // stone/wood/key/floor 留在色板里便于对照，原生 UI 直接用 ink 作为文字主色。
        @Suppress("UNUSED_VARIABLE") val reserved = listOf(stone, wood, key, floor)
        val inkColor = c(ink)
        val lum = 0.2126f * inkColor.red + 0.7152f * inkColor.green + 0.0722f * inkColor.blue
        return SereinUiColors(
            id = id, name = name,
            gold = c(gold), ink = inkColor, capsule = c(glass), paper = c(paper),
            velvet = c(velvet), nav = c(deep), gem = c(gem), petal = c(petal),
            onAccent = if (lum < 0.56f) Color.White else Color(0xFF27232C),
        )
    }

    private val palettes: List<SereinUiColors> = listOf(
        theme(0, "白色天使教堂", 0xF0EAE0, 0xB7A48C, 0xD4B98D, 0x8A9FB8, 0x4A5568, 0xFFF4E6, 0x9FD3EE, 0xEEF3FA, 0xFBF4E8, 0xF2F6FF, 0xB3B3BC, 0x4C566A),
        theme(1, "粉色洛可可艺术", 0xEFC9CD, 0xA8736C, 0xD9B283, 0xB07A86, 0x5B434C, 0xF3C3CB, 0xBFE3E8, 0xF4E0DD, 0xFCF0E6, 0xFFF2EF, 0x9D8286, 0x5E454C),
        theme(2, "绿色藤蔓精灵森林", 0xA9BFA0, 0x8A7458, 0xCDB88A, 0x6F8D74, 0x3F5647, 0xBFD6A8, 0xAFE0C0, 0xC8D8C2, 0xF6EFDC, 0xEEF6E2, 0x6D7D6C, 0x3E5143),
        theme(3, "蓝色海洋美人鱼", 0xB3CAD8, 0x6F8B9D, 0xD9C9A2, 0x6C94A8, 0x3F5A70, 0xE8B9B4, 0xA8DBE8, 0xD3E4EC, 0xF4F1E6, 0xE8F4FB, 0x768B99, 0x3F5568),
        theme(4, "紫色鸢尾花精灵", 0xC6B6D6, 0x8D789E, 0xD2BFA0, 0x8C76A0, 0x514463, 0xD6BFE6, 0xC8B6EF, 0xE4DCEC, 0xF8F0EC, 0xF2EAFF, 0x847A92, 0x4D4060),
        theme(5, "黄色梦幻糖果屋", 0xF2DFB8, 0xC9976A, 0xD9AE7C, 0xE5B1A0, 0x7C5A48, 0xF5D3CF, 0xF5D98F, 0xFBF0D8, 0xFDF5E8, 0xFFF6DC, 0xB49276, 0x6E5540),
        theme(6, "黑色暗黑玫瑰吸血鬼", 0x5B4756, 0x55404A, 0xB99C7C, 0x6E3345, 0x2E2531, 0xC98E9A, 0xDCA3A8, 0x8E7F8A, 0xECE0D2, 0xF0D3D6, 0x3F323D, 0x2B2029),
        theme(7, "原版 · 初雨", 0xF2EADF, 0xEAD9C6, 0xD0A86F, 0x8AA9CC, 0x7B93B4, 0xE6AEBC, 0x93C4EF, 0xC3D5E4, 0xF9F0E0, 0xFFF3E0, 0xA9B8C8, 0x46506A),
    )

    val all: List<SereinUiColors> get() = palettes

    /** 每次只按传入的 themeId 取色；无有效 id 时回退到原版·初雨。绝不保留上一版。 */
    fun of(themeId: Int?): SereinUiColors = palettes.getOrNull(themeId ?: -1) ?: palettes[LEGACY]
}

/** 当前细雨主题的本地持久化：网页换景时经桥接写入，聊天信封与书房页都从这里读取。 */
object SereinThemeStore {
    private const val PREFS = "serein_theme"
    private const val KEY = "theme"
    // 主题号是快照状态：换景或弹窗点选后，聊天信笺等原生界面随读取处自动重组，不停在上一版。
    private var cached by mutableStateOf<Int?>(null)

    fun current(context: Context): Int {
        cached?.let { return it }
        val saved = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY, SereinUiThemes.LEGACY)
            .coerceIn(0, 7)
        cached = saved
        return saved
    }

    /** 返回实际写入的合法主题号（0..7）。 */
    fun save(context: Context, themeId: Int): Int {
        val safe = if (themeId in 0..7) themeId else SereinUiThemes.LEGACY
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY, safe).apply()
        cached = safe
        return safe
    }

    fun palette(context: Context): SereinUiColors = SereinUiThemes.of(current(context))
}

/** 当前页面正在使用的主题 UI 色板；页面主题切换时整体替换，不给子组件留旧色。 */
val LocalSereinUi = staticCompositionLocalOf { SereinUiThemes.of(SereinUiThemes.LEGACY) }

@androidx.compose.runtime.Composable
fun SereinUiColors.animatedGlass(base: GlassPalette, tintOriginal: Boolean = false): GlassPalette {
    val target = androidx.compose.runtime.remember(this, base, tintOriginal) { glassPalette(base, tintOriginal) }
    @androidx.compose.runtime.Composable fun tone(c: Color) = androidx.compose.animation.animateColorAsState(c, androidx.compose.animation.core.tween(610), label = "serein").value
    return target.copy(content = tone(target.content), accentContent = tone(target.accentContent),
        contentSecondary = tone(target.contentSecondary), bar = target.bar.copy(tint = tone(target.bar.tint)),
        parts = target.parts.mapValues { (_, s) -> s.copy(tint = tone(s.tint)) })
}

private fun mixColor(a: Color, b: Color, t: Float) = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t,
    alpha = a.alpha + (b.alpha - a.alpha) * t,
)

/**
 * 把当前主题的纸色/墨色/旧金/宝石色叠到软件原生磨砂玻璃色板上：
 * 模糊、折射、倒角、高光都沿用原生气质，只替换染色与文字色，
 * 这样所有按钮、胶囊、卡片仍然是原生玻璃组件，又随 7 套主题（含原版·初雨）换色。
 * 每次只按传入的 [SereinUiColors] 计算，不读取、不保存上一版颜色。
 */
fun SereinUiColors.glassPalette(base: GlassPalette, tintOriginal: Boolean = false): GlassPalette {
    if (!tintOriginal && id == SereinUiThemes.LEGACY) return base
    val tone = if (base.dark) gem else ink
    fun tint(s: GlassStyle) = s.copy(tint = mixColor(s.tint, velvet, .08f).copy(alpha = s.tint.alpha))
    return base.copy(
        accentContent = tone, content = mixColor(base.content, tone, .42f),
        contentSecondary = mixColor(base.contentSecondary, tone, .32f).copy(alpha = base.contentSecondary.alpha),
        bar = tint(base.bar), chrome = tint(base.chrome), notice = tint(base.notice), surface = tint(base.surface),
        parts = base.parts.mapValues { tint(it.value) },
    )
}
