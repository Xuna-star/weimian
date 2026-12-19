package com.cleo.cleos.ui.letters

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.cleo.cleos.R
import com.cleo.cleos.data.EnvelopeSnapshot
import com.cleo.cleos.data.EnvelopeThemes
import com.cleo.cleos.ui.theme.SereinThemeStore
import com.cleo.cleos.ui.theme.SereinUiColors
import androidx.compose.ui.platform.LocalContext
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private fun mix(a: Color, b: Color, t: Float) = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t,
    alpha = a.alpha + (b.alpha - a.alpha) * t,
)

private fun luminance(c: Color) = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue

/** 信笺配色：跟随当前 7 套主题（含原版·初雨）的纸色、丝绒、旧金与宝石色，不用凍结的旧灰底。 */
internal data class EnvelopePalette(
    val body: Color,
    val lining: Color,
    val flap: Color,
    val ink: Color,
    val seal: Color,
    val gold: Color,
    val gem: Color,
    val sealInk: Color,
)

internal fun SereinUiColors.envelopePalette(): EnvelopePalette {
    // 底色保持温暖的奶油羊皮纸（只借一点旧金），封口/折口用当前主题丝绒色点出主题感，
    // 避免蓝灰丝绒把整张信笺压成脏灰；文字仍用主题墨色并在纸底上保证对比。
    val wax = mix(velvet, ink, 0.34f)
    return EnvelopePalette(
        body = mix(paper, gold, 0.20f),
        lining = mix(paper, Color.White, 0.55f),
        flap = mix(velvet, paper, 0.46f),
        ink = ink,
        seal = wax,
        gold = gold,
        gem = gem,
        sealInk = if (luminance(wax) < 0.52f) Color.White else ink,
    )
}

/** Stable local asset ID is frozen in decoration; old snapshots have no texture. */
@Composable
internal fun Modifier.envelopeTexture(theme: EnvelopeSnapshot): Modifier {
    if (theme.decoration != EnvelopeThemes.FROST_FIBER) return this
    val bitmap = ImageBitmap.imageResource(R.drawable.envelope_frost_fiber_v1)
    // Drawing never supplies intrinsic constraints: adding a bitmap must not enlarge a letter.
    return drawWithCache {
        val scale = maxOf(size.width / bitmap.width, size.height / bitmap.height).coerceAtLeast(.001f)
        val w = (size.width / scale).roundToInt().coerceIn(1, bitmap.width)
        val h = (size.height / scale).roundToInt().coerceIn(1, bitmap.height)
        val filter = ColorFilter.tint(Color(theme.envelope), BlendMode.Modulate)
        onDrawBehind {
            if (size.width > 0 && size.height > 0) drawImage(
                bitmap,
                srcOffset = IntOffset((bitmap.width - w) / 2, (bitmap.height - h) / 2),
                srcSize = IntSize(w, h),
                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                alpha = .6f,
                colorFilter = filter,
            )
        }
    }
}

// ---------- 洛可可信笺描金小件：卷草角花、贝壳、珍珠、心形宝石 ----------

private fun DrawScope.cornerScroll(ox: Float, oy: Float, sx: Float, sy: Float, u: Float, color: Color, stroke: Float) {
    fun p(x: Float, y: Float) = Offset(ox + sx * x * u, oy + sy * y * u)
    val path = Path().apply {
        val s = p(.11f, .56f); moveTo(s.x, s.y)
        val a = p(.12f, .19f); val b = p(.42f, .06f); val c = p(.55f, .20f)
        cubicTo(a.x, a.y, b.x, b.y, c.x, c.y)
        val d = p(.63f, .31f); val e = p(.42f, .38f); val f = p(.35f, .24f)
        cubicTo(d.x, d.y, e.x, e.y, f.x, f.y)
        val g = p(.30f, .16f); val h = p(.20f, .20f); val i = p(.25f, .30f)
        cubicTo(g.x, g.y, h.x, h.y, i.x, i.y)
    }
    drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    // 卷草尾端的小珍珠与泪滴
    drawCircle(color.copy(alpha = .92f), radius = u * .062f, center = Offset(ox + sx * u * .14f, oy + sy * u * .67f))
    drawCircle(color.copy(alpha = .55f), radius = u * .032f, center = Offset(ox + sx * u * .08f, oy + sy * u * .81f))
    val leaf = Path().apply {
        val a = p(.68f, .12f); moveTo(a.x, a.y)
        val b = p(.91f, .07f); val c = p(.97f, .24f); val d = p(.78f, .27f)
        cubicTo(b.x, b.y, c.x, c.y, d.x, d.y)
        close()
    }
    drawPath(leaf, color.copy(alpha = .55f))
}

private fun DrawScope.shellFan(cx: Float, cy: Float, r: Float, baseAngle: Float, color: Color, stroke: Float) {
    for (i in 0 until 5) {
        val a = Math.toRadians((baseAngle - 40f + i * 20f).toDouble())
        val ex = cx + cos(a).toFloat() * r
        val ey = cy + sin(a).toFloat() * r
        drawLine(color.copy(alpha = .68f), Offset(cx, cy), Offset(ex, ey), stroke * .75f, cap = StrokeCap.Round)
    }
    drawArc(color, baseAngle - 54f, 108f, false, Offset(cx - r, cy - r), Size(r * 2, r * 2), style = Stroke(stroke))
    drawCircle(color.copy(alpha = .9f), r * .22f, Offset(cx, cy))
}

private fun DrawScope.heart(center: Offset, r: Float, color: Color) {
    val p = Path()
    p.moveTo(center.x, center.y + r * .88f)
    p.cubicTo(center.x - r * 1.28f, center.y + r * .06f, center.x - r * .92f, center.y - r * .98f, center.x, center.y - r * .34f)
    p.cubicTo(center.x + r * .92f, center.y - r * .98f, center.x + r * 1.28f, center.y + r * .06f, center.x, center.y + r * .88f)
    p.close()
    drawPath(p, color)
}

/** 火漆玫瑰 / 心形宝石封口：外圈波浪花瓣，旧金细勾，中心宝石或拆封后的对勾。 */
private fun DrawScope.waxRose(cx: Float, cy: Float, radius: Float, seal: Color, gold: Color, gem: Color, opened: Boolean, sealInk: Color) {
    for (i in 0 until 10) {
        val a = i * Math.PI * 2 / 10
        val px = cx + cos(a).toFloat() * radius * .8f
        val py = cy + sin(a).toFloat() * radius * .8f
        drawCircle(seal, radius * .36f, Offset(px, py))
    }
    drawCircle(seal, radius * .86f, Offset(cx, cy))
    drawCircle(gold.copy(alpha = .86f), radius * .86f, Offset(cx, cy), style = Stroke(radius * .09f))
    // 花瓣层次的细金弧
    drawArc(gold.copy(alpha = .58f), 198f, 252f, false, Offset(cx - radius * .55f, cy - radius * .55f), Size(radius * 1.1f, radius * 1.1f), style = Stroke(radius * .065f))
    drawArc(gold.copy(alpha = .46f), 18f, 218f, false, Offset(cx - radius * .34f, cy - radius * .34f), Size(radius * .68f, radius * .68f), style = Stroke(radius * .06f))
    if (opened) {
        val check = Path().apply {
            moveTo(cx - radius * .28f, cy + radius * .02f)
            lineTo(cx - radius * .06f, cy + radius * .26f)
            lineTo(cx + radius * .34f, cy - radius * .26f)
        }
        drawPath(check, sealInk, style = Stroke(radius * .13f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    } else {
        drawCircle(sealInk.copy(alpha = .18f), radius * .34f, Offset(cx, cy))
        heart(Offset(cx, cy), radius * .23f, gem)
        drawCircle(Color.White.copy(alpha = .62f), radius * .055f, Offset(cx - radius * .13f, cy - radius * .12f))
    }
}

/**
 * 洛可可轻信封：奶油羊皮纸/丝绒底、旧金细卷草边框、四角贝壳与珍珠、
 * 下方心形宝石角扣，封口为波浪火漆玫瑰。打开后封口变为拆封对勾。
 * 纹样颜色取当前细雨主题（原版·初雨用第 8 套），底纸仍按信件自身快照，保证文字对比。
 */
@Composable
internal fun EnvelopeArtwork(
    theme: EnvelopeSnapshot,
    opened: Boolean,
    modifier: Modifier = Modifier,
    fold: Float = 1f,
    sealSize: Dp = 30.dp,
    palette: EnvelopePalette? = null,
) {
    val context = LocalContext.current
    val ui = SereinThemeStore.palette(context)
    val c = palette ?: run {
        val wax = Color(theme.seal)
        EnvelopePalette(
            body = Color(theme.envelope),
            lining = Color(theme.paper),
            flap = mix(Color(theme.paper), Color(theme.envelope), .35f),
            ink = Color(theme.envelopeInk),
            seal = wax,
            gold = ui.gold,
            gem = ui.gem,
            sealInk = if (luminance(wax) < 0.52f) Color.White else Color(theme.envelopeInk),
        )
    }
    val ink = c.ink
    val body = c.body
    val gold = c.gold
    val paper = c.lining
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas
            val u = min(w, h) * .34f
            val corner = h * .06f
            // 未合拢时露出的一截羊皮纸
            if (fold < 1f) {
                val paperHeight = h * (1f - fold) * .7f
                drawRoundRect(paper, Offset(w * .14f, 0f), Size(w * .72f, paperHeight), CornerRadius(3.dp.toPx()))
            }
            // 奶油羊皮纸 / 丝绒主题底：柔和渐变，不再是平涂的灰蓝块
            drawRoundRect(
                brush = androidx.compose.ui.graphics.Brush.verticalGradient(
                    listOf(mix(body, Color.White, .28f), body, mix(body, c.flap, .36f)),
                    startY = 0f, endY = h,
                ),
                topLeft = Offset.Zero, size = Size(w, h), cornerRadius = CornerRadius(h * .10f),
            )
            // 细描金内框：外粗内细两道
            drawRoundRect(
                gold.copy(alpha = .58f), Offset(h * .05f, h * .05f), Size(w - h * .10f, h - h * .10f),
                CornerRadius(h * .07f), style = Stroke(1.15.dp.toPx()),
            )
            drawRoundRect(
                gold.copy(alpha = .26f), Offset(h * .085f, h * .085f), Size(w - h * .17f, h - h * .17f),
                CornerRadius(h * .055f), style = Stroke(.55.dp.toPx()),
            )
            // 四角卷草
            cornerScroll(corner, corner, 1f, 1f, u, gold.copy(alpha = .88f), 1.05.dp.toPx())
            cornerScroll(w - corner, corner, -1f, 1f, u, gold.copy(alpha = .88f), 1.05.dp.toPx())
            cornerScroll(corner, h - corner, 1f, -1f, u * .84f, gold.copy(alpha = .72f), .95.dp.toPx())
            cornerScroll(w - corner, h - corner, -1f, -1f, u * .84f, gold.copy(alpha = .72f), .95.dp.toPx())
            // 上角小贝壳 + 珍珠，下角心形宝石扣
            shellFan(w * .22f, h * .27f, h * .075f, 255f, gold.copy(alpha = .82f), .85.dp.toPx())
            shellFan(w * .78f, h * .27f, h * .075f, 285f, gold.copy(alpha = .82f), .85.dp.toPx())
            drawCircle(Color.White.copy(alpha = .72f), h * .018f, Offset(w * .22f, h * .33f))
            drawCircle(Color.White.copy(alpha = .72f), h * .018f, Offset(w * .78f, h * .33f))
            heart(Offset(w * .16f, h * .77f), h * .042f, c.gem)
            heart(Offset(w * .84f, h * .77f), h * .042f, c.gem)
            drawCircle(gold.copy(alpha = .8f), h * .014f, Offset(w * .24f, h * .80f))
            drawCircle(gold.copy(alpha = .8f), h * .014f, Offset(w * .76f, h * .80f))
            // 信封折口与内页折线
            val flap = Path().apply {
                moveTo(w * .06f, h * .06f)
                when (theme.flap) {
                    "rounded" -> quadraticBezierTo(w * .5f, h * (if (opened) .88f else 1.06f), w * .94f, h * .06f)
                    "straight" -> {
                        lineTo(w * .24f, h * .44f)
                        lineTo(w * .76f, h * .44f)
                        lineTo(w * .94f, h * .06f)
                    }
                    else -> {
                        lineTo(w * .5f, h * (if (opened) .34f else .18f + .48f * fold))
                        lineTo(w * .94f, h * .06f)
                    }
                }
                close()
            }
            drawPath(flap, mix(c.flap, body, .30f).copy(alpha = .62f))
            drawPath(flap, gold.copy(alpha = .52f), style = Stroke(.9.dp.toPx(), join = StrokeJoin.Round))
            drawLine(ink.copy(alpha = .12f), Offset(w * .05f, h * .95f), Offset(w * .32f, h * .52f), .7.dp.toPx())
            drawLine(ink.copy(alpha = .12f), Offset(w * .95f, h * .95f), Offset(w * .68f, h * .52f), .7.dp.toPx())
            // 火漆玫瑰封口
            val r = (sealSize.toPx() * .5f).coerceAtMost(h * .42f).coerceAtLeast(h * .13f)
            val sy = if (theme.flap == "rounded") h * .52f else h * .55f
            waxRose(w * .5f, sy, r, c.seal, gold, c.gem, opened, c.sealInk)
        }
    }
}

/** 聊天里信封小卡的外框：细金双线、四角卷草、贝壳与心形宝石扣、边缘做旧细点。 */
internal fun DrawScope.letterEnvelopeCard(ui: SereinUiColors, ink: Color) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    val gold = ui.gold
    val corner = h * .10f
    val u = min(w, h) * .22f
    drawRoundRect(gold.copy(alpha = .62f), Offset(1.5.dp.toPx(), 1.5.dp.toPx()), Size(w - 3.dp.toPx(), h - 3.dp.toPx()), CornerRadius(19.dp.toPx()), style = Stroke(1.1.dp.toPx()))
    drawRoundRect(gold.copy(alpha = .26f), Offset(5.dp.toPx(), 5.dp.toPx()), Size(w - 10.dp.toPx(), h - 10.dp.toPx()), CornerRadius(15.dp.toPx()), style = Stroke(.55.dp.toPx()))
    cornerScroll(corner, corner, 1f, 1f, u * 1.25f, gold.copy(alpha = .82f), 1.dp.toPx())
    cornerScroll(w - corner, corner, -1f, 1f, u * 1.25f, gold.copy(alpha = .82f), 1.dp.toPx())
    cornerScroll(corner, h - corner, 1f, -1f, u * 1.05f, gold.copy(alpha = .66f), .9.dp.toPx())
    cornerScroll(w - corner, h - corner, -1f, -1f, u * 1.05f, gold.copy(alpha = .66f), .9.dp.toPx())
    shellFan(corner + u * .85f, corner + u * .26f, 4.2.dp.toPx(), 250f, gold.copy(alpha = .8f), .8.dp.toPx())
    shellFan(w - corner - u * .85f, corner + u * .26f, 4.2.dp.toPx(), 290f, gold.copy(alpha = .8f), .8.dp.toPx())
    heart(Offset(corner + u * .45f, h - corner - u * .35f), 3.4.dp.toPx(), ui.gem)
    heart(Offset(w - corner - u * .45f, h - corner - u * .35f), 3.4.dp.toPx(), ui.gem)
    // 边缘微磨损：稀疏的旧墨小点与划痕
    val wear = ink.copy(alpha = .07f)
    val flecks = listOf(
        .08f to .34f, .12f to .72f, .24f to .92f, .36f to .07f, .52f to .05f, .66f to .95f,
        .79f to .08f, .9f to .42f, .93f to .68f, .71f to .91f, .18f to .17f, .83f to .84f,
    )
    flecks.forEachIndexed { i, (fx, fy) ->
        drawCircle(wear, (if (i % 3 == 0) 1.1f else .7f).dp.toPx(), Offset(w * fx, h * fy))
    }
    drawLine(wear, Offset(w * .30f, h * .955f), Offset(w * .40f, h * .96f), .8.dp.toPx(), cap = StrokeCap.Round)
    drawLine(wear, Offset(w * .62f, h * .05f), Offset(w * .70f, h * .045f), .8.dp.toPx(), cap = StrokeCap.Round)
}

internal fun Modifier.envelopeCardOrnament(ui: SereinUiColors, ink: Color): Modifier = drawWithCache {
    onDrawBehind { letterEnvelopeCard(ui, ink) }
}

internal fun Modifier.letterPaper(theme: EnvelopeSnapshot) = drawWithCache {
    val color = Color(theme.ink).copy(alpha = .07f)
    val gap = 29.dp.toPx()
    onDrawBehind {
        when (theme.paperPattern) {
            "lined" -> {
                var y = gap
                while (y < size.height) {
                    drawLine(color, Offset(0f, y), Offset(size.width, y), .5.dp.toPx())
                    y += gap
                }
            }
            "dots" -> {
                var y = gap * .5f
                while (y < size.height) {
                    var x = gap * .5f
                    while (x < size.width) {
                        drawCircle(color, 1.dp.toPx(), Offset(x, y))
                        x += gap
                    }
                    y += gap
                }
            }
        }
    }
}
