package com.cleo.cleos.ui.records

import android.graphics.Bitmap
import android.graphics.Canvas as GraphicsCanvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 欧式胡桃木四层书架（纯自绘，不依赖渲染引擎）。
 *
 * 柜体是完整的一整座：两根通高侧板、四块层板、一整块背板、顶冠线脚和底座，
 * 没有中间隔板、没有逐格拼接。每层是一个通格，真实叙事卷与装帧书混排，
 * 有的竖立、有的横摞，留出空位给以后新增的卷。
 *
 * 每个实体都是 8 顶点六面体。逐帧把全部面片投到相机空间，按面片平均深度
 * 从远到近排序后绘制，并用相机空间法线做背面剔除。这样转到任意角度，
 * 书与书、书与层板、侧板与书之间的遮挡都由深度决定，不再穿模。
 *
 * 材质：木纹板面、内凹背板、烫金书脊、竹节精装本、纸页书口；
 * 顶冠做叠涩线脚和齿饰，底座做两级收分，整体偏古典而不堆砌。
 */

// ---------------------------------------------------------------- 书架

@Composable
fun BookTower3D(
    titles: List<String>,
    towerHeight: Dp,
    onOpen: (Int) -> Unit,
) {
    if (titles.isEmpty()) return

    val layout = remember(titles) { buildShelf(titles) }
    var yaw by remember { mutableStateOf(-9f) }
    var pitch by remember { mutableStateOf(6f) }
    var zoom by remember { mutableStateOf(1f) }
    var panX by remember { mutableStateOf(0f) }
    var panY by remember { mutableStateOf(0f) }
    val hits = remember { mutableListOf<HitPoly>() }
    val paint = remember { titlePaint() }

    Box(
        Modifier
            .fillMaxSize()
            .height(towerHeight),
    ) {
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    // 单指拖动转书架，双指拖动平移，捏合缩放；轻点开书。
                    // 自己收事件而不叠两个 pointerInput，避免旋转手势把 tap 吃掉。
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        var move = 0f
                        var multi = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.count { it.pressed }
                            val pan = event.calculatePan()
                            if (pressed >= 2) {
                                multi = true
                                val gestureZoom = event.calculateZoom()
                                if (gestureZoom > 0f && abs(gestureZoom - 1f) > 0.0008f) {
                                    zoom = (zoom * gestureZoom).coerceIn(MIN_ZOOM, MAX_ZOOM)
                                } else {
                                    panX = (panX + pan.x).coerceIn(-700f, 700f)
                                    panY = (panY + pan.y).coerceIn(-700f, 700f)
                                }
                            } else if (pressed == 1) {
                                if (pan.x != 0f) yaw = (yaw + pan.x * 0.30f).coerceIn(-MAX_YAW, MAX_YAW)
                                if (pan.y != 0f) pitch = (pitch - pan.y * 0.12f).coerceIn(MIN_PITCH, MAX_PITCH)
                            }
                            move += hypot(pan.x, pan.y)
                            event.changes.forEach { if (it.pressed) it.consume() }
                            if (pressed == 0) {
                                if (!multi && move < 12f) {
                                    val hit = hits
                                        .filter { hitTest(it.pts, down.position.x, down.position.y) }
                                        .maxByOrNull { it.depth }
                                    if (hit != null && hit.book in titles.indices) onOpen(hit.book)
                                }
                                break
                            }
                        }
                    }
                },
        ) {
            drawShelf(layout, yaw, pitch, zoom, panX, panY, hits, paint)
        }
    }
}

// ---------------------------------------------------------------- 单本预览

/**
 * 一本可以拖着转的精装书：封面压印 + 书名、书脊弧面 + 竖排书名、书口页纹、天头地脚。
 * 拖动只负责转，轻点才进全文。
 */
@Composable
fun BookSingle3D(
    title: String,
    cover: Color,
    onTap: () -> Unit,
) {
    val book = remember(title, cover) {
        Solid(
            title = title, kind = K_BOOK,
            t = 0.165f, h = 1.08f, d = 0.74f,
            cx = 0f, cy = 0f, cz = 0f,
            tilt = 0f, yaw = 0f,
            base = cover, accent = Color(0xFFE2BE6E), laid = false, book = 0, rich = true,
        )
    }
    var yaw by remember { mutableStateOf(-56f) }
    var pitch by remember { mutableStateOf(9f) }
    var touched by remember { mutableStateOf(false) }
    // 没碰它之前慢慢自转，一上手就停，之后只听手指的。
    LaunchedEffect(Unit) {
        var last = 0L
        while (!touched) {
            withFrameNanos { now ->
                if (last != 0L) yaw = (yaw + (now - last) * 1.1e-8f).mod(360f)
                last = now
            }
        }
    }
    val hits = remember { mutableListOf<HitPoly>() }
    val paint = remember { titlePaint() }

    Canvas(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    touched = true
                    var move = 0f
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        val pan = event.calculatePan()
                        if (pressed == 1) {
                            if (pan.x != 0f) yaw = (yaw + pan.x * 0.42f).mod(360f)
                            if (pan.y != 0f) pitch = (pitch - pan.y * 0.30f).coerceIn(-34f, 34f)
                        }
                        move += hypot(pan.x, pan.y)
                        event.changes.forEach { if (it.pressed) it.consume() }
                        if (pressed == 0) {
                            if (move < 12f) onTap()
                            break
                        }
                    }
                }
            },
    ) {
        val W = size.width
        val H = size.height
        if (W <= 1f || H <= 1f) return@Canvas
        hits.clear()
        val k = min(W * 0.56f / 1.16f, H * 0.54f / 1.42f)
        val cam = Cam(
            Math.toRadians(yaw.toDouble()).toFloat(),
            Math.toRadians(pitch.toDouble()).toFloat(),
            k * DIST, W / 2f, H * 0.47f, 0f,
        )
        // 桌面接触阴影：随书转动的椭圆，贴在书的正下方。
        val g = FloatArray(2)
        cam.proj(0f, -book.h / 2f - 0.02f, 0f, g)
        val sw = book.d * k * 1.05f
        for (layer in 0 until 3) {
            val f = 1f - layer * 0.14f
            drawOval(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x24604C3C), Color(0x12604C3C), Color.Transparent),
                    center = Offset(g[0], g[1]),
                    radius = sw * 0.56f * f,
                ),
                topLeft = Offset(g[0] - sw * 0.56f * f, g[1] - sw * 0.085f * f),
                size = Size(sw * 1.12f * f, sw * 0.17f * f),
            )
        }
        val path = Path()
        val faces = ArrayList<Face>(12)
        collectFaces(makeMesh(book, cam), cam, faces)
        faces.sortBy { it.depth }
        for (f in faces) drawFace(f, cam, path, paint, hits)
    }
}

// ---------------------------------------------------------------- 数据

// 焦距拉长，透视收敛，接近人眼在书架前看两三米的感觉；仍有真实立体遮挡。
private const val DIST = 34.0f
private const val MIN_ZOOM = 0.6f
private const val MAX_ZOOM = 3.0f
private const val MAX_YAW = 68f
private const val MIN_PITCH = -12f
private const val MAX_PITCH = 28f

private const val K_BOOK = 0
private const val K_BOARD = 1
private const val K_BOX = 2
private const val K_BACK = 3
private const val K_TRIM = 4

private const val F_TOP = 0
private const val F_BOTTOM = 1
private const val F_SPINE = 2
private const val F_BACK = 3
private const val F_EDGE_R = 4
private const val F_EDGE_L = 5

// 柜体尺寸（世界单位，y 向上，柜身底面 y = 0；底座向下、顶冠向上另算）。
private const val CAB_W = 1.78f
private const val CAB_D = 0.66f
private const val BOARD = 0.078f
private const val INNER_H = 0.62f
private const val CROWN_H = 0.19f
private const val PLINTH_H = 0.12f
private const val TOP_EXTRA = 0.34f
private const val Z_BACK = -CAB_D / 2f + 0.014f

private const val SH_NONE = 0
private const val SH_BACK = 1
private const val SH_FLOOR = 2

private class Solid(
    val title: String,
    val kind: Int,
    val t: Float,   // x 方向全宽
    val h: Float,   // y 方向全高
    val d: Float,   // z 方向全深
    val cx: Float,
    val cy: Float,
    val cz: Float,
    val tilt: Float,  // 绕自身 Z 轴微倾
    val yaw: Float,   // 绕自身 Y 轴微偏
    val base: Color,
    val accent: Color = Color.Transparent,  // 书脊两端色带
    val laid: Boolean = false,  // 横放：书脊朝外横躺
    val book: Int = -1,         // 书架里的书索引；非书为 -1
    val rich: Boolean = false,   // 单本预览：多画竹节书脊、封面题签等细节
    val dirX: Float = 0f,        // 投影朝哪边延展（格子内侧），0 = 不投影
    val floor: Boolean = true,   // 是否在层板上留接触阴影
    val ornate: Boolean = false, // 线脚/摆件：多画一层金属或雕刻细节
    val sidePanel: Boolean = false, // 通高侧板：最后画，保证侧面永远不透视
)

private class HitPoly(val book: Int, val pts: FloatArray, val depth: Float)

/** 一个已经变换到相机空间的面片；depth = 相机空间 z，越大越靠近相机，按从小到大绘制。 */
private class Face(
    val solid: Solid,
    val face: Int,
    val pts: FloatArray,
    val depth: Float,
    val lam: Float = 0f,
    val shadow: Int = SH_NONE,
)

/** 一个实体每帧只算一次 8 顶点和相机坐标，六个面共用。 */
private class SolidMesh(
    val solid: Solid,
    val world: FloatArray,
    val cam: FloatArray,
    val rz: Float,
    val ry: Float,
    val centerDepth: Float,
)

/**
 * 顶点顺序按位编码（x 高位 / y 中位 / z 低位）：
 * 0(-,-,-) 1(-,-,+) 2(-,+,-) 3(-,+,+) 4(+,-,-) 5(+,-,+) 6(+,+,-) 7(+,+,+)
 * 每面从外部看均逆时针，外法线 = u × v。
 */
private val FACES = arrayOf(
    intArrayOf(2, 3, 7, 6), // top    +y
    intArrayOf(0, 4, 5, 1), // bottom -y
    intArrayOf(1, 5, 7, 3), // front  +z
    intArrayOf(0, 2, 6, 4), // back   -z
    intArrayOf(4, 6, 7, 5), // right  +x
    intArrayOf(0, 1, 3, 2), // left   -x
)

// 深色古典装帧：勃艮第、墨绿、藏蓝、赭石、旧紫配少量米白，烫金压边。
// 低饱和但有分量，摆在胡桃木上不会像彩色积木。
private val PALETTE = listOf(
    Color(0xFF6A3138), // 勃艮第
    Color(0xFF2F4A3F), // 墨绿
    Color(0xFF30435B), // 藏蓝
    Color(0xFF8A6234), // 赭石
    Color(0xFFE4D6BC), // 旧纸白
    Color(0xFF5B4158), // 旧紫
    Color(0xFF3C5A58), // 深青
    Color(0xFF9A6B5C), // 陶土
    Color(0xFF4A4E3A), // 橄榄
    Color(0xFFD2BE9A), // 羊皮纸
    Color(0xFF6C4A32), // 可可
    Color(0xFF344A53), // 石板蓝
    Color(0xFF7A5A3C), // 栗棕
    Color(0xFFEDE1CA), // 象牙
)

// 烫金/浅压边交替，避免每本都一条亮金线显得廉价。
private val ACCENTS = listOf(
    Color(0xFFC9A45C),
    Color(0xFFD8C49A),
    Color(0xFFA98A52),
    Color(0xFFE2D3B2),
)

private fun accentOf(i: Int): Color =
    if (h01(i, 91) < 0.78f) ACCENTS[(i * 2 + 1) % ACCENTS.size] else Color.Transparent

private val DECOR = listOf(
    Color(0xFFB08D5E),
    Color(0xFF7A624A),
    Color(0xFFCBB68F),
    Color(0xFF8A7055),
)

// 欧式深胡桃木：板面暖棕、背板更深、线脚带一点蜜色反光。
private val BOARD_WHITE = Color(0xFF6C452E)
private val PANEL_DARK = Color(0xFF3D271C)
private val FRAME_WOOD = Color(0xFFA8784C)
private val GOLD_TRIM = Color(0xFFC9A45C)

private val SPINE_TYPEFACE: Typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)

private fun titlePaint(): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    typeface = SPINE_TYPEFACE
}

private fun h01(i: Int, salt: Int): Float {
    var h = i * 374761393 + salt * 668265263
    h = (h xor (h shr 13)) * 1274126177
    h = h xor (h shr 16)
    return (h and 0x7FFFFFFF) / 2147483647f
}

/** 固定 4 层：六层太高，格子也容易空。 */
private const val SHELF_ROWS = 4

private fun shelfRows(n: Int): Int = SHELF_ROWS

private class ShelfLayout(
    val rows: Int,
    val width: Float,
    val height: Float,
    val centerY: Float,
    val allSolids: List<Solid>,
)

private fun buildShelf(titles: List<String>): ShelfLayout {
    val n = titles.size
    val rows = shelfRows(n)
    val rowStep = INNER_H + BOARD
    val bodyTop = rows * rowStep + BOARD
    val crownTop = bodyTop + CROWN_H
    val plinthBottom = -PLINTH_H
    val all = ArrayList<Solid>(80)

    // 背板：一整块内凹深木板，后面所有书都压在它前面。
    all += Solid(
        "", K_BACK,
        CAB_W - 2f * BOARD, bodyTop - BOARD, 0.02f,
        0f, (bodyTop + BOARD) / 2f, Z_BACK,
        0f, 0f, PANEL_DARK,
    )

    // 左右侧板：各一整根，底到顶不分段，外侧留竖向凹槽线。
    val xL = -CAB_W / 2f
    val xR = CAB_W / 2f
    val sideH = bodyTop + PLINTH_H
    val sideCy = (bodyTop - PLINTH_H) / 2f
    all += Solid("", K_BOARD, BOARD, sideH, CAB_D + 0.02f, xL + BOARD / 2f, sideCy, 0f, 0f, 0f, BOARD_WHITE, sidePanel = true)
    all += Solid("", K_BOARD, BOARD, sideH, CAB_D + 0.02f, xR - BOARD / 2f, sideCy, 0f, 0f, 0f, BOARD_WHITE, sidePanel = true)

    // 底座：两级收分，像老家具的踢脚。
    all += Solid("", K_TRIM, CAB_W + 0.04f, 0.062f, CAB_D + 0.04f, 0f, plinthBottom + 0.031f, 0f, 0f, 0f, BOARD_WHITE)
    all += Solid("", K_TRIM, CAB_W - 0.06f, 0.058f, CAB_D - 0.04f, 0f, plinthBottom + 0.091f, 0f, 0f, 0f, PANEL_DARK)

    // 层板：四块嵌在侧板之间，顶板盖住整柜。
    for (r in 0 until rows) {
        all += Solid(
            "", K_BOARD,
            CAB_W - 2f * BOARD, BOARD, CAB_D - 0.026f,
            0f, r * rowStep + BOARD / 2f, 0f,
            0f, 0f, BOARD_WHITE,
        )
    }
    all += Solid(
        "", K_BOARD,
        CAB_W + 0.02f, BOARD, CAB_D + 0.02f,
        0f, bodyTop - BOARD / 2f, 0f,
        0f, 0f, BOARD_WHITE,
    )

    // 顶冠：下枋 + 齿饰 + 两层叠涩檐口，整柜往上收一条漂亮的线。
    all += Solid("", K_TRIM, CAB_W + 0.05f, 0.052f, CAB_D + 0.04f, 0f, bodyTop + 0.026f, 0f, 0f, 0f, PANEL_DARK)
    val teeth = 9
    for (i in 0 until teeth) {
        val tx = -CAB_W / 2f + 0.08f + i * ((CAB_W - 0.16f) / (teeth - 1))
        all += Solid(
            "", K_TRIM, 0.048f, 0.034f, 0.036f,
            tx, bodyTop + 0.069f, CAB_D / 2f + 0.012f,
            0f, 0f, BOARD_WHITE, ornate = true,
        )
    }
    all += Solid("", K_TRIM, CAB_W + 0.10f, 0.044f, CAB_D + 0.08f, 0f, bodyTop + 0.108f, 0f, 0f, 0f, BOARD_WHITE)
    all += Solid("", K_TRIM, CAB_W + 0.16f, 0.036f, CAB_D + 0.12f, 0f, bodyTop + CROWN_H - 0.018f, 0f, 0f, 0f, FRAME_WOOD)

    // 每层一个通格：真实卷按层均分，装饰书补位，但只填约七成宽，留出以后加卷的空位。
    val gx0 = xL + BOARD
    val gx1 = xR - BOARD
    val innerW = gx1 - gx0
    val fillW = innerW * 0.70f
    val target = maxOf((fillW / 0.095f).toInt(), (n + rows - 1) / rows).coerceAtMost(14)
    for (r in 0 until rows) {
        val yBase = r * rowStep + BOARD
        val real = ArrayList<Int>()
        var v = r
        while (v < n) {
            real += v
            v += rows
        }

        val decor = (target - real.size).coerceAtLeast(0)
        val idx = ArrayList<Int>(real.size + decor)
        var ri = 0
        var di = 0
        val stride = if (decor > 0) maxOf(1, (decor + real.size) / (real.size + 1)) else 1
        var placed = 0
        while (ri < real.size || di < decor) {
            if (ri < real.size && (placed % stride == 0 || di >= decor)) idx += real[ri++]
            else if (di < decor) idx += -(++di)
            else if (ri < real.size) idx += real[ri++]
            placed++
        }

        val startX = gx0 + 0.018f
        val endX = startX + fillW
        val stackW = 0.46f
        val gap = 0.032f
        if ((r == 1 || r == 3) && idx.size >= 7) {
            val stackIdx = idx.take(3)
            val upIdx = idx.drop(3)
            if (r == 1) {
                all += laidStackOnly(stackIdx, titles, startX, startX + stackW, yBase)
                all += uprightRow(upIdx, titles, startX + stackW + gap, endX, yBase, leanAtEnd = true)
            } else {
                all += uprightRow(upIdx, titles, startX, endX - stackW - gap, yBase, leanAtEnd = false)
                all += laidStackOnly(stackIdx, titles, endX - stackW, endX, yBase)
            }
        } else {
            all += uprightRow(idx, titles, startX, endX, yBase, leanAtEnd = r == 0 && idx.size >= 6)
        }
    }

    // 顶上只放两件小东西，不堆满：一只黄铜小盒和一本平放的旧册。
    all += Solid("", K_BOX, 0.30f, 0.11f, 0.22f, -0.38f, crownTop + 0.055f, 0f, 0f, -4f, DECOR[0], ornate = true)
    all += Solid("", K_BOX, 0.34f, 0.055f, 0.26f, 0.34f, crownTop + 0.028f, 0f, 0f, 5f, DECOR[2], ornate = true)

    return ShelfLayout(
        rows = rows,
        width = CAB_W + 0.20f,
        height = crownTop - plinthBottom + TOP_EXTRA,
        centerY = (crownTop + plinthBottom) / 2f,
        allSolids = all,
    )
}

/**
 * 一排竖放的书。x0..x1 是这排书已经分到的完整区间，
 * 书厚按区间均分并留极小缝隙，任何角度都不会和邻书穿插。
 * 末尾可留一点空位让一本书微微斜靠，但斜靠量预先预留，不会顶穿侧板。
 */
private fun uprightRow(
    idx: List<Int>,
    titles: List<String>,
    x0: Float,
    x1: Float,
    yBase: Float,
    leanAtEnd: Boolean,
): List<Solid> {
    if (idx.isEmpty()) return emptyList()
    val out = ArrayList<Solid>(idx.size)
    val gap = 0.004f
    val lean = leanAtEnd && idx.size >= 5
    val reserve = if (lean) 0.052f else 0f
    val avail = (x1 - x0) - reserve
    val avgT = (avail / idx.size - gap).coerceIn(0.030f, 0.098f)
    var x = x0
    idx.forEachIndexed { j, raw ->
        val i = if (raw >= 0) raw else 1000 + (-raw) * 3 + j
        val title = if (raw >= 0) titles[raw] else ""
        val t = avgT * (0.90f + h01(i, 11) * 0.20f)
        val h = (0.48f + h01(i, 23) * 0.075f).coerceAtMost(INNER_H - 0.06f)
        val d = 0.455f + (h01(i, 37) - 0.5f) * 0.016f
        val isLean = lean && j == idx.lastIndex
        out += Solid(
            title = title, kind = K_BOOK,
            t = t, h = h, d = d,
            cx = x + t / 2f + if (isLean) 0.012f else 0f,
            cy = yBase + h / 2f,
            cz = 0.012f,
            tilt = if (isLean) -5f else 0f,
            yaw = 0f,
            base = PALETTE[i % PALETTE.size],
            accent = accentOf(i),
            laid = false, book = raw,
            dirX = 1f,
        )
        x += t + gap
    }
    return out
}

/** 一摞横放的书（封朝上、书脊朝外）+ 靠隔板一两本竖放的。摞不占满整格，留出放新书的位置。 */
private fun laidStack(
    idx: List<Int>,
    titles: List<String>,
    gx0: Float,
    gx1: Float,
    yBase: Float,
    side: Int,
): List<Solid> {
    val out = ArrayList<Solid>(idx.size)
    val upCount = if (idx.size >= 6) 2 else 1
    val stackCount = idx.size - upCount
    val room = (gx1 - gx0) - 0.05f
    val upW = upCount * 0.105f + 0.02f
    val stackW = (room - upW).coerceIn(0.24f, 0.40f)
    val dir = if (side == 0) 1f else -1f

    // 横放堆靠外侧，竖放靠隔板一侧。
    val stackCx = if (side == 0) gx0 + 0.024f + stackW / 2f else gx1 - 0.024f - stackW / 2f
    var y = yBase
    for (j in 0 until stackCount) {
        val raw = idx[j]
        val i = if (raw >= 0) raw else 2000 + (-raw) * 3 + j
        val title = if (raw >= 0) titles[raw] else ""
        val th = 0.050f + h01(i, 31) * 0.024f
        val d = 0.33f + (h01(i, 37) - 0.5f) * 0.02f
        val shrink = 1f - h01(i, 43) * 0.07f
        out += Solid(
            title = title, kind = K_BOOK,
            t = stackW * shrink, h = th, d = d,
            cx = stackCx + (h01(i, 47) - 0.5f) * 0.018f,
            cy = y + th / 2f,
            cz = 0.014f + (h01(i, 53) - 0.5f) * 0.008f,
            tilt = 0f, yaw = (h01(i, 59) - 0.5f) * 1.2f,
            base = PALETTE[i % PALETTE.size],
            accent = accentOf(i),
            laid = true, book = raw,
            dirX = dir, floor = j == 0,
        )
        y += th
    }

    var x = if (side == 0) gx1 - 0.024f else gx0 + 0.024f
    val upT = (upW / upCount - 0.003f).coerceIn(0.030f, 0.130f)
    for (j in stackCount until idx.size) {
        val raw = idx[j]
        val i = if (raw >= 0) raw else 3000 + (-raw) * 3 + j
        val title = if (raw >= 0) titles[raw] else ""
        val t = upT * (0.90f + h01(i, 11) * 0.20f)
        val h = (0.44f + h01(i, 23) * 0.08f).coerceAtMost(INNER_H - 0.04f)
        val d = 0.375f + (h01(i, 37) - 0.5f) * 0.02f
        out += Solid(
            title = title, kind = K_BOOK,
            t = t, h = h, d = d,
            cx = x + dir * t / 2f, cy = yBase + h / 2f, cz = 0.014f,
            tilt = 0f, yaw = 0f,
            base = PALETTE[i % PALETTE.size],
            accent = accentOf(i),
            laid = false, book = raw,
            dirX = dir,
        )
        x += dir * (t + 0.003f)
    }
    return out
}

/** 一摞横放的书（书脊朝外），占满给定的窄区间；真实卷有书名可点，装饰书无。 */
private fun laidStackOnly(
    idx: List<Int>,
    titles: List<String>,
    gx0: Float,
    gx1: Float,
    yBase: Float,
): List<Solid> {
    val out = ArrayList<Solid>(idx.size)
    val stackW = (gx1 - gx0) - 0.03f
    val midX = (gx0 + gx1) / 2f
    val dir = if (gx0 < 0f) 1f else -1f
    var y = yBase
    idx.forEachIndexed { j, raw ->
        val i = if (raw >= 0) raw else 4000 + (-raw) * 3 + j
        val title = if (raw >= 0) titles[raw] else ""
        val th = minOf(0.056f + h01(i, 31) * 0.022f, (INNER_H - 0.05f) / idx.size)
        val d = 0.455f + (h01(i, 37) - 0.5f) * 0.016f
        val shrink = 1f - h01(i, 43) * 0.055f
        out += Solid(
            title = title, kind = K_BOOK,
            t = stackW * shrink, h = th, d = d,
            cx = midX + (h01(i, 47) - 0.5f) * 0.012f,
            cy = y + th / 2f,
            cz = 0.012f + (h01(i, 53) - 0.5f) * 0.005f,
            tilt = 0f, yaw = (h01(i, 59) - 0.5f) * 1.0f,
            base = PALETTE[i % PALETTE.size],
            accent = accentOf(i),
            laid = true, book = raw,
            dirX = dir, floor = j == 0,
        )
        y += th
    }
    return out
}

// ---------------------------------------------------------------- 数学

private class Cam(
    val yaw: Float,
    val pitch: Float,
    val focal: Float,
    val cx: Float,
    val cy: Float,
    val cyWorld: Float,
) {
    private val a1 = FloatArray(3)
    private val a2 = FloatArray(3)

    fun toCam(x: Float, y: Float, z: Float, o: FloatArray) {
        rotY(x, y - cyWorld, z, yaw, a1)
        rotX(a1[0], a1[1], a1[2], pitch, a2)
        o[0] = a2[0]
        o[1] = a2[1]
        o[2] = a2[2]
    }

    fun proj(x: Float, y: Float, z: Float, o: FloatArray) {
        toCam(x, y, z, a1)
        val zc = DIST - a1[2]
        val s = focal / max(zc, 0.2f)
        o[0] = cx + a1[0] * s
        o[1] = cy - a1[1] * s
    }
}

private fun rotY(x: Float, y: Float, z: Float, a: Float, o: FloatArray) {
    val c = cos(a)
    val s = sin(a)
    o[0] = x * c - z * s
    o[1] = y
    o[2] = x * s + z * c
}

private fun rotX(x: Float, y: Float, z: Float, a: Float, o: FloatArray) {
    val c = cos(a)
    val s = sin(a)
    o[0] = x
    o[1] = y * c - z * s
    o[2] = y * s + z * c
}

private fun rotZ(x: Float, y: Float, z: Float, a: Float, o: FloatArray) {
    val c = cos(a)
    val s = sin(a)
    o[0] = x * c - y * s
    o[1] = x * s + y * c
    o[2] = z
}

private fun shade(c: Color, f: Float): Color = Color(
    (c.red * f).coerceIn(0f, 1f),
    (c.green * f).coerceIn(0f, 1f),
    (c.blue * f).coerceIn(0f, 1f),
    c.alpha,
)

private fun mixColor(a: Color, b: Color, t: Float): Color = Color(
    a.red + (b.red - a.red) * t,
    a.green + (b.green - a.green) * t,
    a.blue + (b.blue - a.blue) * t,
    a.alpha,
)

private fun withAlpha(c: Color, a: Float): Color = Color(c.red, c.green, c.blue, a)

private fun len2(ax: Float, ay: Float, bx: Float, by: Float): Float =
    hypot((ax - bx).toDouble(), (ay - by).toDouble()).toFloat()

private fun hitTest(p: FloatArray, x: Float, y: Float): Boolean {
    var inside = false
    var j = 3
    for (i in 0 until 4) {
        val xi = p[i * 2]
        val yi = p[i * 2 + 1]
        val xj = p[j * 2]
        val yj = p[j * 2 + 1]
        if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
        j = i
    }
    return inside
}

// ---------------------------------------------------------------- 面内参数化

/** 双线性取点：u 沿 P0→P1，v 沿 P0→P3。 */
private fun interp(p: FloatArray, u: Float, v: Float, o: FloatArray) {
    val ax = p[0] + (p[2] - p[0]) * u
    val ay = p[1] + (p[3] - p[1]) * u
    val bx = p[6] + (p[4] - p[6]) * u
    val by = p[7] + (p[5] - p[7]) * u
    o[0] = ax + (bx - ax) * v
    o[1] = ay + (by - ay) * v
}

private val T0 = FloatArray(2)
private val T1 = FloatArray(2)

private fun band(path: Path, p: FloatArray, u0: Float, v0: Float, u1: Float, v1: Float) {
    path.reset()
    interp(p, u0, v0, T0); path.moveTo(T0[0], T0[1])
    interp(p, u1, v0, T0); path.lineTo(T0[0], T0[1])
    interp(p, u1, v1, T0); path.lineTo(T0[0], T0[1])
    interp(p, u0, v1, T0); path.lineTo(T0[0], T0[1])
    path.close()
}

private fun quadPath(path: Path, p: FloatArray) {
    path.reset()
    path.moveTo(p[0], p[1])
    path.lineTo(p[2], p[3])
    path.lineTo(p[4], p[5])
    path.lineTo(p[6], p[7])
    path.close()
}

/** 把世界里的一块轴对齐矩形（x0..x1, y0..y1, 固定 z）投到屏幕。 */
private fun projQuad(cam: Cam, x0: Float, y0: Float, x1: Float, y1: Float, z: Float, o: FloatArray) {
    val t = FloatArray(2)
    cam.proj(x0, y0, z, t); o[0] = t[0]; o[1] = t[1]
    cam.proj(x1, y0, z, t); o[2] = t[0]; o[3] = t[1]
    cam.proj(x1, y1, z, t); o[4] = t[0]; o[5] = t[1]
    cam.proj(x0, y1, z, t); o[6] = t[0]; o[7] = t[1]
}

/** 把层板上的一块矩形（x0..x1, z0..z1，固定 y）投到屏幕。 */
private fun projQuadXZ(cam: Cam, x0: Float, x1: Float, y: Float, z0: Float, z1: Float, o: FloatArray) {
    val t = FloatArray(2)
    cam.proj(x0, y, z0, t); o[0] = t[0]; o[1] = t[1]
    cam.proj(x1, y, z0, t); o[2] = t[0]; o[3] = t[1]
    cam.proj(x1, y, z1, t); o[4] = t[0]; o[5] = t[1]
    cam.proj(x0, y, z1, t); o[6] = t[0]; o[7] = t[1]
}

/**
 * 书留在格子里的两处接触阴影。它们作为独立面片进入全局深度排序，
 * 深度比依附的背板/层板略近一点，所以一定压在板上、又被前面的书挡住。
 */
private fun collectShadows(s: Solid, cam: Cam, faces: MutableList<Face>) {
    if (s.dirX == 0f) return
    val dir = if (s.dirX > 0f) 1f else -1f
    val x0 = s.cx - s.t / 2f
    val x1 = s.cx + s.t / 2f
    val yb = s.cy - s.h / 2f
    val tmp = FloatArray(3)
    val p = FloatArray(8)

    // 背板上的渐隐暗带，只朝格子空的一侧延展 0.055。
    val wx0 = if (dir > 0f) x1 else x0 - 0.055f
    val wx1 = if (dir > 0f) x1 + 0.055f else x0
    val wz = Z_BACK + 0.012f
    projQuad(cam, wx0, yb, wx1, s.cy + s.h / 2f + 0.01f, wz, p)
    cam.toCam((wx0 + wx1) / 2f, s.cy, wz, tmp)
    faces += Face(s, -1, p, tmp[2] + 0.004f, shadow = SH_BACK)

    if (!s.floor) return
    // 层板上的接触阴影：只落在书根前后一小段，不做整格方框。
    val fx0 = if (dir > 0f) x0 - 0.005f else x0 - 0.055f
    val fx1 = if (dir > 0f) x1 + 0.055f else x1 + 0.005f
    val fz0 = Z_BACK + 0.012f
    val fz1 = minOf(s.cz + s.d / 2f + 0.022f, CAB_D / 2f)
    val fy = yb + 0.0014f
    projQuadXZ(cam, fx0, fx1, fy, fz0, fz1, p)
    cam.toCam((fx0 + fx1) / 2f, fy, (fz0 + fz1) / 2f, tmp)
    faces += Face(s, -1, p, tmp[2] + 0.004f, shadow = SH_FLOOR)
}

private fun DrawScope.drawShadowFace(face: Face, path: Path) {
    val s = face.solid
    val p = face.pts
    val dir = if (s.dirX > 0f) 1f else -1f
    val near = if (dir > 0f) 0f else 1f
    val far = if (dir > 0f) 1f else 0f
    interp(p, near, 0.5f, T0)
    interp(p, far, 0.5f, T1)
    quadPath(path, p)
    drawPath(
        path,
        Brush.linearGradient(
            if (face.shadow == SH_BACK) {
                listOf(Color(0x6624160D), Color(0x3024160D), Color.Transparent)
            } else {
                listOf(Color(0x8A241608), Color(0x40241608), Color.Transparent)
            },
            start = Offset(T0[0], T0[1]),
            end = Offset(T1[0], T1[1]),
        ),
    )
}

// ---------------------------------------------------------------- 绘制：书架

private fun DrawScope.drawShelf(
    layout: ShelfLayout,
    yawDeg: Float,
    pitchDeg: Float,
    zoom: Float,
    panX: Float,
    panY: Float,
    hits: MutableList<HitPoly>,
    paint: Paint,
) {
    hits.clear()
    val W = size.width
    val H = size.height
    if (W <= 1f || H <= 1f) return

    val yaw = Math.toRadians(yawDeg.toDouble()).toFloat()
    val pitch = Math.toRadians(pitchDeg.toDouble()).toFloat()
    val kFit = min(W * 0.94f / layout.width, H * 0.97f / layout.height)
    val k = kFit * zoom
    val cam = Cam(yaw, pitch, k * DIST, W / 2f + panX, H * 0.50f + panY, layout.centerY)
    val path = Path()

    // 墙面上的一圈柔影，把深木柜从浅背景里托出来。
    val g = FloatArray(2)
    cam.proj(0f, layout.centerY, Z_BACK - 0.03f, g)
    val gw = layout.width * k * 1.28f
    val gh = layout.height * k * 1.08f
    drawOval(
        brush = Brush.radialGradient(
            colors = listOf(Color(0x1A2A1810), Color(0x0C2A1810), Color.Transparent),
            center = Offset(g[0], g[1]),
            radius = max(gw, gh) * 0.58f,
        ),
        topLeft = Offset(g[0] - gw * 0.58f, g[1] - gh * 0.54f),
        size = Size(gw * 1.16f, gh * 1.08f),
    )

    // 落地接触阴影。
    cam.proj(0f, -PLINTH_H, 0f, g)
    val sw = layout.width * k * 0.94f
    for (layer in 0 until 3) {
        val f = 1f - layer * 0.14f
        drawOval(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x20241608), Color(0x10241608), Color.Transparent),
                center = Offset(g[0], g[1]),
                radius = sw * 0.52f * f,
            ),
            topLeft = Offset(g[0] - sw * 0.52f * f, g[1] - sw * 0.07f * f),
            size = Size(sw * 1.04f * f, sw * 0.14f * f),
        )
    }

    // 全部面片统一按深度排序：远→近。真正解决侧板、层板、书之间的穿插遮挡。
    val faces = ArrayList<Face>(layout.allSolids.size * 6 + 48)
    val sideFaces = ArrayList<Face>(12)
    for (s in layout.allSolids) {
        if (s.kind == K_BOOK) collectShadows(s, cam, faces)
        // 侧板最后统一盖上去：无论转到哪一侧，都不会再透过板子看见书名。
        collectFaces(makeMesh(s, cam), cam, if (s.sidePanel) sideFaces else faces)
    }
    faces.sortBy { it.depth }
    for (f in faces) drawFace(f, cam, path, paint, hits)
    sideFaces.sortBy { it.depth }
    for (f in sideFaces) drawFace(f, cam, path, paint, hits)
}

// ---------------------------------------------------------------- 绘制：面片

private fun makeMesh(s: Solid, cam: Cam): SolidMesh {
    val world = FloatArray(24)
    val camPos = FloatArray(24)
    val a1 = FloatArray(3)
    val a2 = FloatArray(3)
    val ht = s.t / 2f
    val hh = s.h / 2f
    val hd = s.d / 2f
    val rz = Math.toRadians(s.tilt.toDouble()).toFloat()
    val ry = Math.toRadians(s.yaw.toDouble()).toFloat()
    var n = 0
    for (sx in intArrayOf(-1, 1)) {
        for (sy in intArrayOf(-1, 1)) {
            for (sz in intArrayOf(-1, 1)) {
                rotZ(sx * ht, sy * hh, sz * hd, rz, a1)
                rotY(a1[0], a1[1], a1[2], ry, a2)
                world[n] = a2[0] + s.cx
                world[n + 1] = a2[1] + s.cy
                world[n + 2] = a2[2] + s.cz
                cam.toCam(world[n], world[n + 1], world[n + 2], a1)
                camPos[n] = a1[0]
                camPos[n + 1] = a1[1]
                camPos[n + 2] = a1[2]
                n += 3
            }
        }
    }
    cam.toCam(s.cx, s.cy, s.cz, a1)
    return SolidMesh(s, world, camPos, rz, ry, a1[2])
}

private fun collectFaces(mesh: SolidMesh, cam: Cam, faces: MutableList<Face>) {
    val s = mesh.solid
    val a1 = FloatArray(3)
    val a2 = FloatArray(3)
    val lx = -0.42f
    val ly = 0.74f
    val lz = 0.52f

    for (f in FACES.indices) {
        val lnx = if (f == F_EDGE_R) 1f else if (f == F_EDGE_L) -1f else 0f
        val lny = if (f == F_TOP) 1f else if (f == F_BOTTOM) -1f else 0f
        val lnz = if (f == F_SPINE) 1f else if (f == F_BACK) -1f else 0f

        // 法线：自身倾斜 → 自身偏航 → 相机旋转 → 相机俯仰。
        rotZ(lnx, lny, lnz, mesh.rz, a1)
        rotY(a1[0], a1[1], a1[2], mesh.ry, a2)
        rotY(a2[0], a2[1], a2[2], cam.yaw, a1)
        rotX(a1[0], a1[1], a1[2], cam.pitch, a2)
        if (a2[2] <= 0.0005f) continue

        val idx = FACES[f]
        val pts = FloatArray(8)
        var depth = 0f
        var bad = false
        for (q in 0 until 4) {
            val o = idx[q] * 3
            val zc = DIST - mesh.cam[o + 2]
            if (zc < 0.2f) {
                bad = true
                break
            }
            val sc = cam.focal / zc
            pts[q * 2] = cam.cx + mesh.cam[o] * sc
            pts[q * 2 + 1] = cam.cy - mesh.cam[o + 1] * sc
            depth += mesh.cam[o + 2]
        }
        if (bad) continue
        val lam = (a2[0] * lx + a2[1] * ly + a2[2] * lz).coerceIn(0f, 1f)
        faces += Face(s, f, pts, depth / 4f, lam)
    }
}

private fun DrawScope.drawFace(
    face: Face,
    cam: Cam,
    path: Path,
    paint: Paint,
    hits: MutableList<HitPoly>?,
) {
    if (face.shadow != SH_NONE) {
        drawShadowFace(face, path)
        return
    }
    val s = face.solid
    val pts = face.pts
    val lam = face.lam
    val f = face.face
    when (s.kind) {
        K_BACK, K_BOARD, K_TRIM -> drawBoardFace(path, pts, s, lam, f)
        K_BOX -> drawBoxFace(path, pts, s, lam, f)
        else -> {
            when {
                f == F_SPINE -> drawSpineFace(path, pts, s, lam)
                f == F_BACK -> drawPagesFace(path, pts, s, lam, edge = true)
                s.laid && (f == F_EDGE_L || f == F_EDGE_R) -> drawPagesFace(path, pts, s, lam, edge = false)
                !s.laid && (f == F_TOP || f == F_BOTTOM) -> drawPagesFace(path, pts, s, lam, edge = false)
                s.laid && f == F_TOP -> drawCoverFace(path, pts, s, lam, right = false, paint)
                s.laid && f == F_BOTTOM -> drawCoverFace(path, pts, s, lam, right = true, paint)
                f == F_EDGE_L -> drawCoverFace(path, pts, s, lam, right = false, paint)
                else -> drawCoverFace(path, pts, s, lam, right = true, paint)
            }
            // zCam 越大越靠近相机；命中取最大的。
            hits?.add(HitPoly(s.book, pts, face.depth))
        }
    }
}

/**
 * 木板：木纹顺着板长走，正面板沿留一道受光高光和一道下沿暗边。
 * 背板整体更深，只留很轻的竖向木纹；通高侧板正面刻几道竖向凹槽。
 * 不画整圈描边，避免相邻板件叠出方框。
 */
private fun DrawScope.drawBoardFace(path: Path, p: FloatArray, s: Solid, lam: Float, face: Int) {
    val isBack = s.kind == K_BACK
    val isTrim = s.kind == K_TRIM
    val base = shade(s.base, (if (isBack) 0.90f else if (isTrim) 0.94f else 0.86f) + 0.14f * lam)

    interp(p, 0f, 0f, T0)
    interp(p, 0f, 1f, T1)
    quadPath(path, p)
    if (len2(T0[0], T0[1], T1[0], T1[1]) > 3f) {
        drawPath(
            path,
            Brush.linearGradient(
                listOf(shade(base, 0.94f), shade(base, 1.06f)),
                start = Offset(T0[0], T0[1]),
                end = Offset(T1[0], T1[1]),
            ),
        )
    } else {
        drawPath(path, base)
    }

    drawContext.canvas.save()
    quadPath(path, p)
    drawContext.canvas.clipPath(path)
    val grainLen = len2(p[0], p[1], p[2], p[3])
    val grainCount = if (isBack) 5 else 9
    if (grainLen > 22f) {
        for (k in 1..grainCount) {
            val v = k / (grainCount + 1f)
            val wobble = sin(k * 2.31f) * 0.028f
            val offset = if (isBack) v else v + wobble
            interp(p, 0f, offset, T0)
            interp(p, 1f, offset - wobble, T1)
            drawLine(
                if (k % 3 == 0) Color(0x1A120A06) else Color(0x14D9AE7E),
                Offset(T0[0], T0[1]), Offset(T1[0], T1[1]),
                strokeWidth = if (k % 4 == 0) 1.7f else 0.8f,
            )
        }
    }

    // 侧板竖凹槽：一整根侧板上几道浅槽，转到侧面也能读出立体。
    if (s.sidePanel && face != F_TOP && face != F_BOTTOM) {
        for (u in floatArrayOf(0.24f, 0.50f, 0.76f)) {
            interp(p, u, 0.04f, T0)
            interp(p, u, 0.96f, T1)
            drawLine(Color(0x2A1A0E05), Offset(T0[0], T0[1]), Offset(T1[0], T1[1]), strokeWidth = 2.2f)
            interp(p, u + 0.035f, 0.04f, T0)
            interp(p, u + 0.035f, 0.96f, T1)
            drawLine(Color(0x18E8C89A), Offset(T0[0], T0[1]), Offset(T1[0], T1[1]), strokeWidth = 1.1f)
        }
    }
    drawContext.canvas.restore()

    if (face == F_SPINE) {
        band(path, p, 0f, 0.88f, 1f, 1f)
        drawPath(path, Color(0x26F1D2AC))
        band(path, p, 0f, 0f, 1f, 0.10f)
        drawPath(path, Color(0x3A160B05))
    } else if (face == F_TOP && !isBack) {
        band(path, p, 0f, 0.86f, 1f, 1f)
        drawPath(path, Color(0x1EF1D2AC))
    }

    // 线脚上沿一道金色细边，只给檐口和齿饰，克制的古典感。
    if (isTrim && s.ornate) {
        interp(p, 0f, 0.12f, T0)
        interp(p, 1f, 0.12f, T1)
        drawLine(withAlpha(GOLD_TRIM, 0.34f), Offset(T0[0], T0[1]), Offset(T1[0], T1[1]), strokeWidth = 1.2f)
    }
}

/** 顶上的小摆件：金色盖沿；ornate 的再加一枚小圆钮，像黄铜盒子。 */
private fun DrawScope.drawBoxFace(path: Path, p: FloatArray, s: Solid, lam: Float, face: Int) {
    val base = shade(s.base, 0.84f + 0.16f * lam)
    quadPath(path, p)
    drawPath(path, base)
    if (face == F_SPINE) {
        band(path, p, 0f, 0.68f, 1f, 0.80f)
        drawPath(path, shade(base, 0.90f))
        band(path, p, 0.16f, 0.26f, 0.84f, 0.58f)
        drawPath(path, withAlpha(GOLD_TRIM, 0.30f), style = Stroke(width = 1.2f))
    }
    if (s.ornate && face == F_SPINE) {
        interp(p, 0.5f, 0.42f, T0)
        interp(p, 0.5f, 0.48f, T1)
        val r = maxOf(1.5f, len2(T0[0], T0[1], T1[0], T1[1]))
        drawCircle(withAlpha(GOLD_TRIM, 0.80f), r, Offset(T0[0], T0[1]))
        drawCircle(withAlpha(Color(0xFFFFF2D2), 0.55f), r * 0.42f, Offset(T0[0] - r * 0.2f, T0[1] - r * 0.2f))
    }
}

// ---------------------------------------------------------------- 绘制：书

/** 书脊：弧面渐变 + 堵头布 + 成对烫金细线 + 书名。竖放竖排，横放横排。 */
private fun DrawScope.drawSpineFace(
    path: Path,
    p: FloatArray,
    b: Solid,
    lam: Float,
) {
    quadPath(path, p)
    val light = 0.76f + 0.24f * lam

    // 左右边缘中点构成渐变轴，模拟圆柱凸面
    val ex0 = (p[0] + p[6]) / 2f
    val ey0 = (p[1] + p[7]) / 2f
    val ex1 = (p[2] + p[4]) / 2f
    val ey1 = (p[3] + p[5]) / 2f
    if (len2(ex0, ey0, ex1, ey1) < 1f) {
        drawPath(path, shade(b.base, light))
    } else {
        drawPath(
            path,
            Brush.linearGradient(
                colorStops = arrayOf(
                    0.00f to shade(b.base, light * 1.02f),
                    0.235f to shade(b.base, light * 1.12f),
                    0.40f to shade(b.base, light * 1.06f),
                    0.62f to shade(b.base, light * 0.94f),
                    1.00f to shade(b.base, light * 0.885f),
                ),
                start = Offset(ex0, ey0),
                end = Offset(ex1, ey1),
            ),
        )
    }

    // 书脊两端的色带：竖放在上下两头，横放在左右两端。
    val banded = b.accent.alpha > 0.05f
    if (banded) {
        val bandColor = shade(b.accent, light * 0.98f)
        if (b.laid) {
            band(path, p, 0f, 0f, 0.16f, 1f)
            drawPath(path, bandColor)
            band(path, p, 0.84f, 0f, 1f, 1f)
            drawPath(path, bandColor)
        } else {
            band(path, p, 0f, 0f, 1f, 0.13f)
            drawPath(path, bandColor)
            band(path, p, 0f, 0.87f, 1f, 1f)
            drawPath(path, shade(b.accent, light * 1.04f))
        }
        // 色带与书名区之间的一道烫金细线
        val goldEdge = withAlpha(Color(0xFFFAE8C0), 0.46f)
        for (q in floatArrayOf(0.15f, 0.85f)) {
            interp(p, if (b.laid) q else 0.20f, if (b.laid) 0.20f else q, T0)
            interp(p, if (b.laid) q else 0.80f, if (b.laid) 0.80f else q, T1)
            drawLine(goldEdge, Offset(T0[0], T0[1]), Offset(T1[0], T1[1]), strokeWidth = 1.2f)
        }
    }

    // 上下端的堵头布
    band(path, p, 0f, 0.010f, 1f, 0.018f)
    drawPath(path, withAlpha(mixColor(b.base, Color(0xFFF6ECD8), 0.34f), 0.72f))
    band(path, p, 0f, 0.982f, 1f, 0.990f)
    drawPath(path, withAlpha(mixColor(b.base, Color(0xFFF6ECD8), 0.32f), 0.72f))

    // 左右书槽
    band(path, p, 0f, 0.01f, 0.016f, 0.99f)
    drawPath(path, Color(0x3A38281E))
    band(path, p, 0.984f, 0.01f, 1f, 0.99f)
    drawPath(path, Color(0x3A38281E))

    // 上下成对的烫金细线（带色带的书脊由色带边线代替）
    val gold = withAlpha(Color(0xFFFAE8C0), 0.34f)
    if (!banded) for (v in floatArrayOf(0.066f, 0.076f, 0.924f, 0.934f)) {
        interp(p, 0.22f, v, T0)
        interp(p, 0.78f, v, T1)
        drawLine(gold, Offset(T0[0], T0[1]), Offset(T1[0], T1[1]), strokeWidth = 1.3f)
    }

    // 单本预览：精装书的竹节书脊——每道凸起上亮下暗，转动时能看出起伏。
    if (b.rich) {
        for (v in floatArrayOf(0.185f, 0.335f, 0.665f, 0.815f)) {
            band(path, p, 0.02f, v - 0.011f, 0.98f, v + 0.011f)
            drawPath(path, shade(b.base, light * 1.16f))
            band(path, p, 0.02f, v + 0.011f, 0.98f, v + 0.019f)
            drawPath(path, Color(0x3A2A1A10))
            band(path, p, 0.02f, v - 0.016f, 0.98f, v - 0.011f)
            drawPath(path, Color(0x26FFFFFF))
        }
        // 书脊上下的烫金纹样带
        for (v in floatArrayOf(0.105f, 0.895f)) {
            band(path, p, 0.10f, v - 0.012f, 0.90f, v + 0.012f)
            drawPath(path, withAlpha(Color(0xFFFAE8C0), 0.26f))
        }
    }

    // 书名以位图贴到书脊面上（四点透视映射）：字是书脊表面的一部分，
    // 随书脊一起倾斜、透视，转到接近侧视时只会被压窄，不会溢出到书外。
    val bmp = spineTextBitmap(b)
    val wAvg = (len2(p[0], p[1], p[2], p[3]) + len2(p[6], p[7], p[4], p[5])) / 2f
    if (bmp != null && wAvg > 8f) {
        // 书名只占书脊中段：带色带时让开两头，否则上下各留一点边。
        val (a0, a1) = if (b.laid) (if (banded) 0.20f else 0.07f) to (if (banded) 0.80f else 0.93f)
        else (if (banded) 0.19f else 0.09f) to (if (banded) 0.81f else 0.91f)
        val dst = FloatArray(8)
        interp(p, 0f, a0, T0); dst[0] = T0[0]; dst[1] = T0[1]
        interp(p, 1f, a0, T0); dst[2] = T0[0]; dst[3] = T0[1]
        interp(p, 1f, a1, T0); dst[4] = T0[0]; dst[5] = T0[1]
        interp(p, 0f, a1, T0); dst[6] = T0[0]; dst[7] = T0[1]
        POLY_MATRIX.reset()
        POLY_MATRIX.setPolyToPoly(
            floatArrayOf(
                0f, bmp.height.toFloat(),
                bmp.width.toFloat(), bmp.height.toFloat(),
                bmp.width.toFloat(), 0f,
                0f, 0f,
            ),
            0, dst, 0, 4,
        )
        drawContext.canvas.nativeCanvas.drawBitmap(bmp, POLY_MATRIX, BMP_PAINT)
    }

    quadPath(path, p)
    drawPath(path, Color(0x2C422E24), style = Stroke(width = 1f))
}

private val POLY_MATRIX = android.graphics.Matrix()
private val BMP_PAINT = Paint(Paint.FILTER_BITMAP_FLAG)

/** 书脊书名贴图缓存（key = 朝向 / 像素尺寸 / 标题）。 */
private val SPINE_TEXT_CACHE = HashMap<String, Bitmap?>()

/**
 * 生成书脊书名位图：竖放竖排、逐字正立；横放横排一行。
 *
 * 尺寸只跟书的真实比例走（宽高比 = 书脊面宽 : 高），与屏幕无关；
 * 贴到面上时由透视矩阵缩放，所以字号是「刻在书脊上」的，不随视角变化。
 */
private fun spineTextBitmap(b: Solid): Bitmap? {
    val text = b.title
    if (text.isEmpty()) return null
    val wPx: Int
    val hPx: Int
    if (b.laid) {
        wPx = 768
        hPx = (wPx * b.h / b.t).toInt().coerceIn(30, 220)
    } else {
        hPx = 768
        wPx = (hPx * b.t / b.h).toInt().coerceIn(28, 260)
    }
    val key = "${b.laid}/$wPx/$hPx/$text"
    if (SPINE_TEXT_CACHE.containsKey(key)) return SPINE_TEXT_CACHE[key]
    if (SPINE_TEXT_CACHE.size > 240) SPINE_TEXT_CACHE.clear()

    val n = text.length
    val bmp = try {
        Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888)
    } catch (e: OutOfMemoryError) {
        return null
    }
    val c = GraphicsCanvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = SPINE_TYPEFACE
        textAlign = Paint.Align.CENTER
    }
    // 浅色书脊用深色字，否则烫金字会糊在米白/明黄底上看不清。
    val lum = b.base.red * 0.30f + b.base.green * 0.59f + b.base.blue * 0.11f
    val ink = if (lum > 0.66f) 0xFF4A3A2A.toInt() else 0xFFFDF3DC.toInt()
    p.color = ink

    val fs: Float
    if (b.laid) {
        fs = min(hPx * 0.62f, wPx * 0.86f / n)
    } else {
        fs = min(wPx * 0.56f, hPx * 0.84f / n / 1.06f)
    }
    if (fs < 4f) {
        SPINE_TEXT_CACHE[key] = null
        return null
    }
    p.textSize = fs
    p.setShadowLayer(max(1f, fs * 0.05f), fs * 0.04f, fs * 0.05f, 0x55301E12)

    val fm = p.fontMetrics
    if (b.laid) {
        val baseline = hPx / 2f - (fm.ascent + fm.descent) / 2f
        c.drawText(text, wPx / 2f, baseline, p)
    } else {
        val step = fs * 1.04f
        val total = step * n
        val top = hPx / 2f - total / 2f
        for (j in 0 until n) {
            val cell = top + step * (j + 0.5f)
            val baseline = cell - (fm.ascent + fm.descent) / 2f
            c.drawText(text[j].toString(), wPx / 2f, baseline, p)
        }
    }
    p.setShadowLayer(0f, 0f, 0f, 0)
    SPINE_TEXT_CACHE[key] = bmp
    return bmp
}

/** 天头 / 地脚 / 书口：纸页。edge=true 表示书口（页层水平堆叠）。 */
private fun DrawScope.drawPagesFace(
    path: Path,
    p: FloatArray,
    b: Solid,
    lam: Float,
    edge: Boolean,
) {
    // 天头/地脚/书口用暖纸色，不再是刺眼白条；颜色跟着封面走，整体才像旧精装书。
    val base = shade(mixColor(b.base, Color(0xFFCBB28D), 0.62f), 0.90f + 0.06f * lam)
    quadPath(path, p)
    drawPath(path, base)

    if (!edge) {
        // 硬壳封面包住书芯：纸板边 → 内凹阴影
        band(path, p, 0.030f, 0.045f, 0.970f, 0.955f)
        drawPath(path, shade(base, 0.99f))
        band(path, p, 0.042f, 0.062f, 0.958f, 0.938f)
        drawPath(path, mixColor(base, Color(0xFF9A7B56), 0.16f))

        // 页层纹理：细而淡，只在近处看得出
        val n = 9
        for (i in 1 until n) {
            val v = i / n.toFloat()
            band(path, p, 0.052f, v - 0.0028f, 0.948f, v + 0.0028f)
            drawPath(path, Color(0x1A7A5C3C))
        }
        quadPath(path, p)
        drawPath(path, withAlpha(shade(b.base, 0.76f), 0.70f), style = Stroke(width = 2f))
    } else {
        // 书口：书页水平叠放
        val n = 12
        for (i in 1 until n) {
            val u = i / n.toFloat()
            band(path, p, u - 0.0022f, 0.02f, u + 0.0022f, 0.98f)
            drawPath(path, Color(0x1A7A5C3C))
        }
        quadPath(path, p)
        drawPath(path, Color(0x22604C3C), style = Stroke(width = 1f))
    }
}

/** 封面 / 封底：基色 + 硬壳弧面 + 压印内框 + 纹章 + 书名。 */
private fun DrawScope.drawCoverFace(
    path: Path,
    p: FloatArray,
    b: Solid,
    lam: Float,
    right: Boolean,
    paint: Paint,
) {
    val base = shade(b.base, (if (right) 0.95f else 0.93f) * (0.84f + 0.16f * lam))
    quadPath(path, p)
    drawPath(path, base)

    // 只露出窄窄一条时不画装饰，否则纹章会被切成半截挂在书脊边上
    val eA = len2(p[0], p[1], p[2], p[3])
    val eB = len2(p[0], p[1], p[6], p[7])
    if (min(eA, eB) / max(eA, eB) < 0.22f || min(eA, eB) < 46f) {
        quadPath(path, p)
        drawPath(path, Color(0x2E422E24), style = Stroke(width = 1f))
        return
    }

    // 硬壳轻微弧面：整面一次线性渐变（切成竖带会留亚像素缝隙，转动时露出底色）。
    interp(p, 0f, 0.5f, T0)
    interp(p, 1f, 0.5f, T1)
    drawPath(
        path,
        Brush.linearGradient(
            colorStops = arrayOf(
                0.00f to shade(base, 1.030f),
                0.22f to shade(base, 1.075f),
                0.46f to shade(base, 1.010f),
                0.72f to shade(base, 0.955f),
                1.00f to shade(base, 0.915f),
            ),
            start = Offset(T0[0], T0[1]),
            end = Offset(T1[0], T1[1]),
        ),
    )

    // 布面细纹
    val lines = 22
    for (i in 1 until lines) {
        val v = i / lines.toFloat()
        band(path, p, 0.025f, v - 0.0008f, 0.975f, v + 0.0008f)
        drawPath(path, Color(0x0CFFFCF4))
    }

    val lum = b.base.red * 0.30f + b.base.green * 0.59f + b.base.blue * 0.11f
    val trim = if (lum > 0.66f) Color(0xFF5A4632) else Color(0xFFF4E2BE)
    val trimSoft = withAlpha(trim, 0.34f)

    // 压印双线内框
    band(path, p, 0.115f, 0.085f, 0.925f, 0.915f)
    drawPath(path, Color(0x543E2C20), style = Stroke(width = 3f))
    band(path, p, 0.129f, 0.103f, 0.911f, 0.897f)
    drawPath(path, trimSoft, style = Stroke(width = 2f))

    // 中央纹章：菱形压印 + 中心小菱形
    interp(p, 0.52f, 0.44f, T0)
    interp(p, 0.62f, 0.44f, T1)
    val dxr = len2(T0[0], T0[1], T1[0], T1[1])
    interp(p, 0.52f, 0.54f, T1)
    val dyr = len2(T0[0], T0[1], T1[0], T1[1])
    val dr = min(dxr, dyr) * 1.55f
    crest(path, T0[0], T0[1], dr, withAlpha(trim, 0.52f), 2f, null)
    crest(path, T0[0], T0[1], dr * 0.72f, withAlpha(trim, 0.40f), 2f, null)
    crest(path, T0[0], T0[1], dr * 0.30f, withAlpha(trim, 0.26f), 1f, withAlpha(trim, 0.26f))

    // 内框上下的短饰线
    for (v in floatArrayOf(0.135f, 0.855f)) {
        interp(p, 0.40f, v, T0)
        interp(p, 0.64f, v, T1)
        drawLine(withAlpha(trim, 0.36f), Offset(T0[0], T0[1]), Offset(T1[0], T1[1]), strokeWidth = 2f)
    }

    // 单本预览：封面上的题签——一块略微下沉的色块 + 烫金细边，书名压在下面。
    if (b.rich && !right) {
        band(path, p, 0.17f, 0.605f, 0.83f, 0.805f)
        drawPath(path, shade(base, 0.90f))
        band(path, p, 0.178f, 0.615f, 0.822f, 0.795f)
        drawPath(path, withAlpha(trim, 0.55f), style = Stroke(width = 1.6f))
        // 四角小饰点
        for (u in floatArrayOf(0.20f, 0.80f)) {
            for (v in floatArrayOf(0.635f, 0.775f)) {
                interp(p, u, v, T0)
                interp(p, u + 0.02f, v, T1)
                val r = len2(T0[0], T0[1], T1[0], T1[1]) * 0.5f
                drawCircle(withAlpha(trim, 0.55f), r, Offset(T0[0], T0[1]))
            }
        }
    }

    // 封面书名（封底不印），逐字贴合封面走向
    if (!right) drawCoverTitle(p, b.title, paint, lum)

    quadPath(path, p)
    drawPath(path, Color(0x2E422E24), style = Stroke(width = 1f))
}

/** 以 (cx,cy) 为中心画菱形纹章。 */
private fun DrawScope.crest(
    path: Path,
    cx: Float,
    cy: Float,
    r: Float,
    color: Color,
    width: Float,
    fill: Color?,
) {
    path.reset()
    path.moveTo(cx, cy - r)
    path.lineTo(cx + r, cy)
    path.lineTo(cx, cy + r)
    path.lineTo(cx - r, cy)
    path.close()
    if (fill != null) drawPath(path, fill)
    drawPath(path, color, style = Stroke(width = width))
}

/** 封面横排书名：沿封面水平方向逐字摆放，字号随透视近大远小。 */
private fun DrawScope.drawCoverTitle(p: FloatArray, text: String, paint: Paint, lum: Float) {
    val n = text.length
    if (n == 0) return
    val du = 0.66f / n
    val uStart = 0.5f - du * n / 2f
    val vRow = 0.705f

    // 先确认最小字号够大，否则整行跳过，避免糊成一团
    for (j in 0 until n) {
        val u = uStart + (j + 0.5f) * du
        interp(p, u, vRow, T0)
        interp(p, u + du, vRow, T1)
        if (len2(T0[0], T0[1], T1[0], T1[1]) * 0.90f < 10f) return
    }

    val nc = drawContext.canvas.nativeCanvas
    paint.textAlign = Paint.Align.CENTER
    val ink = if (lum > 0.66f) 0xFF4A3A2A.toInt() else 0xFFFFF6E2.toInt()
    for (j in 0 until n) {
        val u = uStart + (j + 0.5f) * du
        interp(p, u, vRow, T0)
        interp(p, u + du, vRow, T1)
        val fs = len2(T0[0], T0[1], T1[0], T1[1]) * 0.90f
        val ang = Math.toDegrees(
            kotlin.math.atan2((T1[1] - T0[1]).toDouble(), (T1[0] - T0[0]).toDouble()),
        ).toFloat()
        paint.textSize = fs

        val save = nc.save()
        nc.rotate(ang, T0[0], T0[1])
        paint.color = argb(0xFF2E1E12.toInt(), 0.20f)
        nc.drawText(text[j].toString(), T0[0] + 1f, T0[1] + fs * 0.36f + 1f, paint)
        paint.color = argb(ink, 0.96f)
        nc.drawText(text[j].toString(), T0[0], T0[1] + fs * 0.36f, paint)
        nc.restoreToCount(save)
    }
}

private fun argb(color: Int, alpha: Float): Int {
    val a = (alpha * 255f + 0.5f).toInt() and 0xFF
    return (a shl 24) or (color and 0x00FFFFFF)
}
