package com.cleo.cleos.ui.records

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.cleo.cleos.data.SereinPanel
import kotlinx.coroutines.launch
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.sin

/* ── 一本一个月的活页日记本 ─────────────────────────────────────────────
 * 外壳是半透明 PVC：圆角、白边、左脊三个金属环扣，右侧三个页签 I/II/III。
 * 内页是硫酸纸，压一圈蕾丝花边和几笔白描花。
 * 页序：扉页 → 当月 1..31 每天一页（没写字的留白） → 私人收藏。
 * 左右拖动翻页，页绕书脊转 180°；翻到尽头再滑就换月。
 */

private val Ink = Color(0xFF3B3936)
private val InkSoft = Color(0xFF8D8579)
private val InkFaint = Color(0xFFB7AF9F)
private val Brass = Color(0xFFB39A6E)

// 纸必须是不透明的：半透明会和底下那张叠出重影。
private val PageFill = Color(0xFFFDFDFC)
// 封面是同一叠纸的头一张，只是压得更实、偏暖一点点。
private val CoverFill = Color(0xFFFBFAF7)
// 翻过去以后看到的是纸背：同一张纸，背光那面略暗一点。
private val PaperBack = Color(0xFFF4F3EF)

@Composable
fun DiaryBook(
    month: YearMonth,
    entries: List<SereinPanel.Entry>,
    photos: List<String>,
    photoFile: (String) -> java.io.File,
    onOpen: (SereinPanel.Entry) -> Unit,
    onAddPhotos: () -> Unit,
    onRemovePhoto: (String) -> Unit,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pages = remember(entries, month) {
        val byDay = entries.groupBy { it.date.drop(8).take(2).toIntOrNull() ?: 0 }
        buildList<BookPage> {
            add(BookPage.Cover)
            // 只有落过笔的日子才成页。没写的日子不再占一张白纸。
            val written = (1..month.lengthOfMonth()).mapNotNull { d ->
                byDay[d]?.takeIf { it.isNotEmpty() }?.let { BookPage.Day(d, it) }
            }
            add(BookPage.Toc(written.size))
            addAll(written)
            add(BookPage.Photos)
        }
    }
    var index by remember(pages) { mutableIntStateOf(0) }
    // 手指的位移：x 决定掀多少度，y 决定纸面往前往后倒多少（上拽下拽）。
    // 两个都按纸的真实尺寸归一，换手机、换分屏手感不会变。
    var dragX by remember(pages) { mutableFloatStateOf(0f) }
    var dragY by remember(pages) { mutableFloatStateOf(0f) }
    // 松手之后的翻页动画：dir 是方向（+1 往后翻，-1 往前翻），prog 是 0..1 的进度。
    var flipDir by remember(pages) { mutableIntStateOf(0) }
    var prog by remember(pages) { mutableFloatStateOf(0f) }
    // 动画起手角度：接着手指停下的那个角度、那个倾斜继续走，不弹回去。
    var flipFrom by remember(pages) { mutableFloatStateOf(0f) }
    var tiltFrom by remember(pages) { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()

    // 书页翻转的缓动：慢起、中间快、尾巴拖得很长。手势松手那一下要"顺"，不能"弹"。
    val pageEase = remember { CubicBezierEasing(0.22f, 0.72f, 0.16f, 1f) }
    // 手指按着的时候能掀到的角度（负号表示往左翻），以及纸面前后倒多少度。
    fun pullAngle(): Float = (-dragX * 150f).coerceIn(-85f, 20f)
    fun pullTilt(): Float = (dragY * 11f).coerceIn(-8f, 8f)
    // 这张纸此刻的姿态。这两个函数只在绘制阶段被调用，读到的都是 State，
    // 所以拖起来只刷这一层，不会把整页正文一遍遍重组。
    fun pageAngle(): Float =
        if (flipDir != 0) {
            // 往后翻：从手指停下的角度转到立起来；往前翻：从立起来落回去。
            val target = if (flipDir > 0) -92f else 0f
            flipFrom + (target - flipFrom) * prog
        } else pullAngle()
    fun pageTilt(): Float =
        if (flipDir != 0) tiltFrom * (1f - prog) else pullTilt()
    // 有没有纸在动。只有这个布尔值变化才重组，角度变化不重组。
    val active = remember(pages) {
        derivedStateOf { flipDir != 0 || abs(dragX) > 0.001f || abs(dragY) > 0.001f }
    }
    // 页签只在手松开、书不动的时候显示。这个判断每帧都会重算，
    // 所以收成布尔再读——直接读 dragX 的话，拖动时整排页签连同里头的文字都会重组。
    val tabsVisible = remember(pages) {
        derivedStateOf { abs(dragX) < 0.002f && abs(dragY) < 0.002f }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        // 按可用空间定尺寸：竖屏手机、平板、分屏都不会撑破或压扁。
        // 接近 A5 的瘦长比例；屏幕上尽量撑满，别让四周空成一片。
        val horiz = maxWidth - 44.dp
        val vert = maxHeight * 0.92f / 1.42f
        val bookW = (if (horiz < vert) horiz else vert).coerceAtLeast(200.dp)
        val bookH = bookW * 1.42f

        // 直接跳页：目录、页签都走这里，跳完把拖动态清零。
        fun jumpTo(i: Int) {
            if (i !in pages.indices || i == index) return
            index = i
            dragX = 0f
            dragY = 0f
            flipDir = 0
            prog = 0f
        }

        // 松手之后：从手指停下的那个角度接着转，一路翻到反面。
        fun flipTo(dir: Int, vx: Float) {
            if (flipDir != 0) return
            flipFrom = if (dir > 0) pullAngle() else -92f
            tiltFrom = if (dir > 0) pullTilt() else 0f
            flipDir = dir
            prog = 0f
            scope.launch {
                // 甩得越快，走完这段越短；但最快也得 300ms，太急了看不清纸在翻。
                val ms = (440f - abs(vx) / 16f).coerceIn(300f, 440f).toInt()
                animate(0f, 1f, 0f, tween(ms, easing = pageEase)) { v, _ -> prog = v }
                index += dir
                flipDir = 0
                prog = 0f
                dragX = 0f
                dragY = 0f
            }
        }

        // 纸此刻的姿态。两个图层共用同一套变换参数，投影才严丝合缝。
        fun GraphicsLayerScope.paperPose() {
            val a = pageAngle()
            rotationY = a
            rotationX = pageTilt()
            // 轴心在书脊上；手指上下拽，折线也跟着挪。
            transformOrigin = TransformOrigin(0f, (0.5f + dragY * 0.14f).coerceIn(0.3f, 0.7f))
            // 透视：视野约纸宽的 3.6 倍。太小纸会撕裂，太大就是一块没有透视的硬板。
            cameraDistance = (size.width / density) * 3.6f
        }

        // 转过脊线后开始淡出：纸是"立起来就没了"，不是被裁掉。
        fun paperFade(): Float = ((pageAngle() + 92f) / 20f).coerceIn(0f, 1f)

        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(4.dp))

            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
            Box(
                Modifier
                    .width(bookW)
                    .height(bookH)
                    .pointerInput(pages.size, index, flipDir) {
                        val tracker = VelocityTracker()
                        val room = size.width.toFloat().coerceAtLeast(1f)
                        val tall = size.height.toFloat().coerceAtLeast(1f)
                        // 方向锁：0 还没定、1 掀页、2 让给里头的滚动。
                        // 不这么做，竖着滑想滚正文时会跟翻页打架。
                        var axis = 0
                        var accX = 0f
                        var accY = 0f
                        val slop = 6.dp.toPx()

                        fun settle(vx: Float) {
                            val sx = dragX
                            val sy = dragY
                            scope.launch {
                                animate(0f, 1f, abs(vx) / 900f, spring(0.72f, 320f)) { v, _ ->
                                    dragX = sx * (1f - v)
                                    dragY = sy * (1f - v)
                                }
                                dragX = 0f
                                dragY = 0f
                            }
                        }

                        detectDragGestures(
                            onDragStart = {
                                tracker.resetTracking()
                                axis = 0
                                accX = 0f
                                accY = 0f
                            },
                            onDragEnd = {
                                if (flipDir != 0 || axis != 1) return@detectDragGestures
                                val vx = tracker.calculateVelocity().x
                                val canNext = index < pages.lastIndex
                                val canPrev = index > 0
                                // 翻到头了还往同一方向推：换月。
                                if (!canNext && (dragX > 0.22f || vx < -780f)) {
                                    dragX = 0f; dragY = 0f
                                    onNextMonth()
                                    return@detectDragGestures
                                }
                                if (!canPrev && (dragX < -0.22f || vx > 780f)) {
                                    dragX = 0f; dragY = 0f
                                    onPrevMonth()
                                    return@detectDragGestures
                                }
                                // 掀起来一点、或者甩得够快，都算翻。轻手轻脚也能翻，才跟手。
                                val next = canNext && (dragX > 0.13f || (vx < -520f && dragX > 0.01f))
                                val prev = canPrev && (dragX < -0.13f || (vx > 520f && dragX < -0.01f))
                                when {
                                    next -> flipTo(1, vx)
                                    prev -> flipTo(-1, vx)
                                    else -> settle(vx)
                                }
                            },
                            onDragCancel = {
                                if (flipDir == 0) settle(0f)
                            },
                        ) { change, delta ->
                            if (flipDir != 0) return@detectDragGestures
                            tracker.addPosition(change.uptimeMillis, change.position)
                            if (axis == 0) {
                                accX += delta.x
                                accY += delta.y
                                if (abs(accX) + abs(accY) > slop) {
                                    // 横向更明显才当成翻页，否则交给正文自己滚。
                                    axis = if (abs(accX) > abs(accY) * 1.15f) 1 else 2
                                }
                            }
                            if (axis != 1) return@detectDragGestures
                            change.consume()
                            var nx = dragX - delta.x / room
                            var ny = dragY + delta.y / tall
                            // 到头了只允许掀到一个上限，像纸被拉住；再拉才换本。
                            if (index >= pages.lastIndex && nx > 0f) nx = nx.coerceAtMost(0.34f)
                            if (index <= 0 && nx < 0f) nx = nx.coerceAtLeast(-0.34f)
                            dragX = nx.coerceIn(-1f, 1f)
                            dragY = ny.coerceIn(-1f, 1f)
                        }
                    },
            ) {
                // 壳：半透明 PVC
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            shadowElevation = 16.dp.toPx()
                            shape = RoundedCornerShape(26.dp)
                            clip = false
                        }
                        .background(Color(0x4DFFFFFF), RoundedCornerShape(26.dp))
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0x66FFFFFF), Color(0x26FFFFFF), Color(0x4DFFFFFF)),
                            ),
                            RoundedCornerShape(26.dp),
                        ),
                )
                Canvas(Modifier.fillMaxSize()) {
                    drawRoundRect(
                        color = Color(0x8CFFFFFF),
                        topLeft = Offset(1f, 1f),
                        size = Size(size.width - 2f, size.height - 2f),
                        cornerRadius = CornerRadius(25.dp.toPx()),
                        style = Stroke(1.4f),
                    )
                }

                // 页面区
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(start = 8.dp, top = 14.dp, end = 10.dp, bottom = 12.dp)
                        // 裁在书框内：转过书脊的那半张纸落在框外，不该露在书左边变成一块暗影。
                        // 用矩形裁剪而不是圆角：圆角裁剪要离屏，翻页时每帧都要重建。
                        .clipToBounds(),
                ) {
                    PageStackEdge()

                    // 底下那张：往后翻时提前摊开下一页；往前翻时就是当前这页，
                    // 等上一页从左边落回来把它盖住。
                    val basePage = pages.getOrNull(if (flipDir > 0) index + 1 else index)
                    if (basePage != null) {
                        PageSurface(
                            month, basePage, photos, photoFile, onAddPhotos, onRemovePhoto, onOpen,
                            pages = pages,
                            onJump = { jumpTo(it) },
                            onPrevMonth = onPrevMonth,
                            onNextMonth = onNextMonth,
                        )
                    }

                    // 掀起来的纸会在底下这页上压一道影子，纸越立影子越深。
                    // 只在真翻的时候挂上，翻完这一层直接摘掉，不留残影。
                    // 上面那张：正在动的纸。转到立起来为止就淡光，不做纸背——
                    // 背面对着一张纸毫无信息，转过去以后露在书外就是一坨暗影。
                    val movingPage = when {
                        flipDir > 0 -> pages.getOrNull(index)
                        flipDir < 0 -> pages.getOrNull(index - 1)
                        active.value -> pages.getOrNull(index)
                        else -> null
                    }
                    if (movingPage != null) {
                        // 纸：这一层里只有静态内容，翻动时只改变换矩阵，
                        // 纹理可以一直复用，不必每帧重画一遍文字和蕾丝。
                        Box(
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    paperPose()
                                    alpha = paperFade()
                                    // 不做离屏合成，省一次整页的额外绘制。
                                    compositingStrategy = CompositingStrategy.ModulateAlpha
                                },
                        ) {
                            PageSurface(
                                month, movingPage, photos, photoFile, onAddPhotos, onRemovePhoto, onOpen,
                                pages = pages,
                                onJump = { jumpTo(it) },
                                onPrevMonth = onPrevMonth,
                                onNextMonth = onNextMonth,
                            )
                        }

                    }
                }

                RingBinder(Modifier.fillMaxSize())
                // 翻页时先把页签收起来：书在往右让位，页签会顶出屏幕。
                // 用 derivedStateOf 收成一个布尔：手一动不会每帧重组整排页签。
                if (tabsVisible.value) {
                    ChapterTabs(
                        index = index,
                        pages = pages,
                        onPick = { jumpTo(it) },
                        modifier = Modifier.align(Alignment.CenterEnd).offset(x = 21.dp),
                    )
                }
            }
            }

            Pager(index = index, pages = pages, month = month, onJump = { jumpTo(it) })
        }
    }
}

/** 一页的类型。 */
private sealed interface BookPage {
    data object Cover : BookPage
    data class Toc(val written: Int) : BookPage
    data class Day(val day: Int, val entries: List<SereinPanel.Entry>) : BookPage
    data object Photos : BookPage
}

private fun BookPage.label(month: YearMonth): String = when (this) {
    BookPage.Cover -> "扉页"
    is BookPage.Toc -> "目录"
    BookPage.Photos -> "私人收藏"
    is BookPage.Day -> "%d 月 %02d 日".format(month.monthValue, day)
}

/** 纸页：不透明硫酸纸 + 蕾丝边 + 白描花 + 内容。 */
@Composable
private fun BoxScope.PageSurface(
    month: YearMonth,
    page: BookPage,
    photos: List<String>,
    photoFile: (String) -> java.io.File,
    onAddPhotos: () -> Unit,
    onRemovePhoto: (String) -> Unit,
    onOpen: (SereinPanel.Entry) -> Unit,
    pages: List<BookPage>,
    onJump: (Int) -> Unit,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit,
) {
    val cover = page is BookPage.Cover
    Box(
        Modifier
            .fillMaxSize()
            .background(if (cover) CoverFill else PageFill, RoundedCornerShape(4.dp)),
    ) {
        if (!cover) LaceSheet(Modifier.fillMaxSize())

        // 靠脊的装订凹槽：靠近书脊那一小段比别处暗一点，纸才像被订进去的。
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(
                        Brush.horizontalGradient(
                            0f to Color(0x1A000000),
                            0.028f to Color(0x0C000000),
                            0.085f to Color.Transparent,
                            1f to Color.Transparent,
                        ),
                    )
                },
        )

        when (page) {
            BookPage.Cover -> CoverContent(month, pages.count { it is BookPage.Day }, onPrevMonth, onNextMonth)
            is BookPage.Toc -> TocContent(month, pages, onJump)
            BookPage.Photos -> PhotoContent(photos, photoFile, onAddPhotos, onRemovePhoto)
            is BookPage.Day -> DayContent(month, page, onOpen)
        }
    }
}

/** 书页堆的厚度：几道极淡的层边。 */
@Composable
private fun PageStackEdge() {
    Canvas(Modifier.fillMaxSize()) {
        for (i in 1..3) {
            val off = i * 1.6.dp.toPx()
            drawRoundRect(
                color = Color(0x33FFFFFF),
                topLeft = Offset(off, off),
                size = Size(size.width - off * 2 + 2.dp.toPx(), size.height - off * 2 + 3.dp.toPx()),
                cornerRadius = CornerRadius(4.dp.toPx()),
                style = Stroke(1f),
            )
        }
    }
}

/** 硫酸纸的纹理：内圈双细线 + 一圈蕾丝扇形 + 两簇白描花。 */
@Composable
private fun LaceSheet(modifier: Modifier) {
    Canvas(modifier) {
        val inset = 7.dp.toPx()
        val r = 3.dp.toPx()
        val frame = Color(0x248E8778)

        drawRoundRect(
            color = frame,
            topLeft = Offset(inset, inset),
            size = Size(size.width - inset * 2, size.height - inset * 2),
            cornerRadius = CornerRadius(r),
            style = Stroke(0.9f),
        )
        val inner = inset + 3.5.dp.toPx()
        drawRoundRect(
            color = Color(0x168E8778),
            topLeft = Offset(inner, inner),
            size = Size(size.width - inner * 2, size.height - inner * 2),
            cornerRadius = CornerRadius(r),
            style = Stroke(0.7f),
        )

        val lx0 = inner + 2.5.dp.toPx()
        val ly0 = lx0
        val lx1 = size.width - lx0
        val ly1 = size.height - ly0
        val step = 7.dp.toPx()
        val petal = Color(0x2E8E8778)
        // 一圈蕾丝是两百多个小弧。一个个 drawArc 的话，翻页时每一帧都要重放两百多条
        // 绘制指令，纸一转身就掉帧。攒成一条 Path，一次描边画完。
        val lace = Path()
        fun arc(cx: Float, cy: Float, from: Float, sweep: Float) {
            lace.arcTo(
                Rect(Offset(cx - step / 2, cy - step / 2), Size(step, step)),
                from,
                sweep,
                forceMoveTo = true,
            )
        }
        var x = lx0 + step / 2
        while (x < lx1) {
            arc(x, ly0, 0f, 180f)
            arc(x, ly1, 180f, 180f)
            x += step
        }
        var y = ly0 + step / 2
        while (y < ly1) {
            arc(lx0, y, 90f, 180f)
            arc(lx1, y, 270f, 180f)
            y += step
        }
        drawPath(lace, petal, style = Stroke(0.7f))

        // 四角各开一朵小花，和封面同一套花边。
        val flourish = Color(0xB07C786C)
        cornerFlourish(Offset(inner, inner), 1f, 1f, flourish, 0.72f)
        cornerFlourish(Offset(size.width - inner, inner), -1f, 1f, flourish, 0.72f)
        cornerFlourish(Offset(inner, size.height - inner), 1f, -1f, flourish, 0.72f)
        cornerFlourish(Offset(size.width - inner, size.height - inner), -1f, -1f, flourish, 0.72f)

        flower(
            center = Offset(size.width * 0.84f, size.height * 0.80f),
            radius = size.width * 0.105f,
            color = Color(0x228E8778),
        )
        flower(
            center = Offset(size.width * 0.16f, size.height * 0.16f),
            radius = size.width * 0.070f,
            color = Color(0x198E8778),
        )
    }
}

/** 四角的小花：一条卷草、两片叶、末端三瓣花。sx/sy 决定它朝哪个角开。 */
private fun DrawScope.cornerFlourish(p: Offset, sx: Float, sy: Float, color: Color, scale: Float = 1f) {
    val u = 1.dp.toPx() * scale
    fun pt(x: Float, y: Float): Pair<Float, Float> = Pair(p.x + sx * x * u, p.y + sy * y * u)
    fun Path.m(a: Pair<Float, Float>) = moveTo(a.first, a.second)
    fun Path.q(a: Pair<Float, Float>, b: Pair<Float, Float>, c: Pair<Float, Float>) {
        moveTo(a.first, a.second)
        quadraticBezierTo(b.first, b.second, c.first, c.second)
    }

    val stem = Path().apply {
        m(pt(2f, 20f)); q(pt(2f, 12f), pt(6f, 6f), pt(16f, 5f))
        m(pt(5f, 16f)); q(pt(11f, 14f), pt(13f, 8f), pt(13f, 8f))
        m(pt(8f, 17f)); q(pt(15f, 12f), pt(18f, 7f), pt(18f, 7f))
    }
    drawPath(stem, color, style = Stroke(0.9f))
    for ((ax, ay) in listOf(20f to 4f, 22f to 7f, 17f to 7f)) {
        val (cx, cy) = pt(ax, ay)
        drawCircle(color, radius = 2f * u, center = Offset(cx, cy))
    }
}

/** 一小段横线 + 中间一颗菱形，压在标题上下。 */
private fun DrawScope.titleRule(half: Float, color: Color) {
    val cx = size.width / 2
    val cy = size.height / 2
    val gap = 7.dp.toPx()
    drawLine(color, Offset(cx - half, cy), Offset(cx - gap, cy), 0.9f)
    drawLine(color, Offset(cx + gap, cy), Offset(cx + half, cy), 0.9f)
    val r = 2.6.dp.toPx()
    drawPath(
        Path().apply {
            moveTo(cx, cy - r); lineTo(cx + r, cy); lineTo(cx, cy + r); lineTo(cx - r, cy); close()
        },
        color,
    )
}

/** 一朵简笔菊：一圈细长花瓣 + 花心 + 两笔茎叶。 */
private fun DrawScope.flower(center: Offset, radius: Float, color: Color) {
    val petals = 11
    // 十一片花瓣合成一条 Path，一次描边。
    val web = Path()
    for (i in 0 until petals) {
        val a = i * (Math.PI * 2 / petals)
        val tip = Offset(
            center.x + kotlin.math.cos(a).toFloat() * radius,
            center.y + kotlin.math.sin(a).toFloat() * radius,
        )
        web.moveTo(center.x, center.y)
        web.quadraticBezierTo(
            center.x + kotlin.math.cos(a - 0.16).toFloat() * radius * 0.55f,
            center.y + kotlin.math.sin(a - 0.16).toFloat() * radius * 0.55f,
            tip.x,
            tip.y,
        )
        web.quadraticBezierTo(
            center.x + kotlin.math.cos(a + 0.16).toFloat() * radius * 0.55f,
            center.y + kotlin.math.sin(a + 0.16).toFloat() * radius * 0.55f,
            center.x,
            center.y,
        )
    }
    drawPath(web, color, style = Stroke(0.8f))
    drawCircle(color, radius * 0.16f, center, style = Stroke(0.8f))
    drawCircle(color.copy(alpha = color.alpha * 0.6f), radius * 0.075f, center)
    drawLine(
        color.copy(alpha = color.alpha * 0.8f),
        Offset(center.x, center.y + radius * 0.9f),
        Offset(center.x + radius * 0.3f, center.y + radius * 2.0f),
        strokeWidth = 0.8f,
        cap = StrokeCap.Round,
    )
    drawLine(
        color.copy(alpha = color.alpha * 0.6f),
        Offset(center.x + radius * 0.12f, center.y + radius * 1.4f),
        Offset(center.x - radius * 0.40f, center.y + radius * 1.26f),
        strokeWidth = 0.7f,
        cap = StrokeCap.Round,
    )
}

/** 扉页：双细线框 + 四角小花 + 一个大月份。 */
@Composable
private fun BoxScope.CoverContent(
    month: YearMonth,
    written: Int,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            // 布纹：横竖两向的细密经纬，极淡。
            val step = 3.4.dp.toPx()
            val weft = Path()
            var y = step
            while (y < size.height) {
                weft.moveTo(0f, y); weft.lineTo(size.width, y)
                y += step
            }
            drawPath(weft, Color(0x070C0A08), style = Stroke(0.7f))
            val warp = Path()
            var x = step
            while (x < size.width) {
                warp.moveTo(x, 0f); warp.lineTo(x, size.height)
                x += step
            }
            drawPath(warp, Color(0x050C0A08), style = Stroke(0.6f))

            // 双细线框：外圈清楚一点，内圈像是印上去的。
            val outer = 14.dp.toPx()
            val inner = 18.dp.toPx()
            val radius = CornerRadius(3.dp.toPx())
            drawRoundRect(
                Color(0xC07C786C),
                topLeft = Offset(outer, outer),
                size = Size(size.width - outer * 2, size.height - outer * 2),
                cornerRadius = radius,
                style = Stroke(1f),
            )
            drawRoundRect(
                Color(0x5F928B7F),
                topLeft = Offset(inner, inner),
                size = Size(size.width - inner * 2, size.height - inner * 2),
                cornerRadius = radius,
                style = Stroke(0.8f),
            )
            val edge = Color(0xC07C786C)
            cornerFlourish(Offset(inner, inner), 1f, 1f, edge)
            cornerFlourish(Offset(size.width - inner, inner), -1f, 1f, edge)
            cornerFlourish(Offset(inner, size.height - inner), 1f, -1f, edge)
            cornerFlourish(Offset(size.width - inner, size.height - inner), -1f, -1f, edge)
        }

        Column(
            Modifier
                .fillMaxSize()
                .padding(start = 30.dp, end = 26.dp, top = 28.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "VOL.%02d".format(month.monthValue),
                    color = InkFaint, fontSize = 7.8.sp, letterSpacing = 2.2.sp,
                )
                Text(
                    romanYear(month.year),
                    color = InkFaint, fontSize = 7.8.sp, letterSpacing = 2.2.sp,
                )
            }

            Spacer(Modifier.weight(1f))

            val rule = Color(0xDC606C60)
            Canvas(Modifier.width(52.dp).height(9.dp)) {
                titleRule(26.dp.toPx(), rule)
            }
            Spacer(Modifier.height(3.dp))
            Text(
                monthName(month).uppercase(),
                color = InkSoft,
                fontSize = 9.5.sp,
                letterSpacing = 6.2.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(5.dp))
            Text(
                "%02d".format(month.monthValue),
                color = Ink,
                fontSize = 52.sp,
                lineHeight = 56.sp,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Light,
                letterSpacing = (-1).sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Canvas(Modifier.width(68.dp).height(9.dp)) {
                titleRule(34.dp.toPx(), rule)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                if (written > 0) "$written 篇 · 此月留白" else "空本 · 等着被写满",
                color = InkSoft,
                fontSize = 9.5.sp,
                letterSpacing = 1.4.sp,
                fontFamily = FontFamily.Serif,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "A  QUIET  MONTH",
                color = InkFaint,
                fontSize = 6.6.sp,
                letterSpacing = 2.4.sp,
            )

            Spacer(Modifier.weight(1f))

            Text(
                "归 汀",
                color = InkFaint,
                fontSize = 8.sp,
                letterSpacing = 4.sp,
                fontFamily = FontFamily.Serif,
            )
        }
    }
}

/** 2025 → MMXXV。封面上一个数字都不写年份，只留这一行罗马。 */
private fun romanYear(y: Int): String {
    val table = listOf(
        1000 to "M", 900 to "CM", 500 to "D", 400 to "CD",
        100 to "C", 90 to "XC", 50 to "L", 40 to "XL",
        10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I",
    )
    var n = y
    val sb = StringBuilder()
    for ((v, s) in table) {
        while (n >= v) {
            sb.append(s)
            n -= v
        }
    }
    return sb.toString()
}

/** 目录：本月落过笔的每一天，点一行跳过去。 */
@Composable
private fun BoxScope.TocContent(
    month: YearMonth,
    pages: List<BookPage>,
    onJump: (Int) -> Unit,
) {
    val written = pages.withIndex().filter { it.value is BookPage.Day }
    val blank = month.lengthOfMonth() - written.size
    val scroll = rememberScrollState()

    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 26.dp, end = 22.dp, top = 28.dp, bottom = 14.dp),
    ) {
        Text("CONTENTS", color = InkFaint, fontSize = 7.5.sp, letterSpacing = 3.sp)
        Spacer(Modifier.height(7.dp))
        Text(
            "%d 月 · %d 篇".format(month.monthValue, written.size),
            color = Ink,
            fontSize = 17.sp,
            fontFamily = FontFamily.Serif,
            letterSpacing = 2.sp,
        )
        Spacer(Modifier.height(12.dp))
        Canvas(Modifier.fillMaxWidth().height(1.dp)) {
            drawLine(Color(0x2E8E8778), Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 0.8f)
        }
        Spacer(Modifier.height(4.dp))

        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll),
        ) {
            if (written.isEmpty()) {
                Spacer(Modifier.height(14.dp))
                Text(
                    "这个月一页都没写。",
                    color = InkFaint,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Serif,
                )
            }
            written.forEach { item ->
                val page = item.value as BookPage.Day
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onJump(item.index) }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "%02d".format(page.day),
                        color = InkFaint,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Serif,
                        letterSpacing = 1.sp,
                    )
                    Spacer(Modifier.width(14.dp))
                    Text(
                        cleanTitle(page.entries.firstOrNull()?.title.orEmpty()).ifBlank { "无题" },
                        color = Ink.copy(alpha = 0.88f),
                        fontSize = 12.5.sp,
                        fontFamily = FontFamily.Serif,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("›", color = InkFaint.copy(alpha = 0.6f), fontSize = 11.sp)
                }
                Canvas(Modifier.fillMaxWidth().height(1.dp)) {
                    drawLine(Color(0x148E8778), Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 0.6f)
                }
            }
        }

        if (blank > 0) {
            Spacer(Modifier.height(6.dp))
            Text(
                "其余 $blank 天没有落笔",
                color = InkFaint.copy(alpha = 0.8f),
                fontSize = 8.5.sp,
                letterSpacing = 1.sp,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** 一天一页：有字就写，没有就只留一个日期。 */
@Composable
private fun BoxScope.DayContent(
    month: YearMonth,
    page: BookPage.Day,
    onOpen: (SereinPanel.Entry) -> Unit,
) {
    val scroll = rememberScrollState()
    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 26.dp, end = 24.dp, top = 26.dp, bottom = 16.dp),
    ) {
        Text(
            "%02d.%02d".format(month.monthValue, page.day),
            color = InkFaint,
            fontSize = 9.sp,
            letterSpacing = 1.6.sp,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.End,
        )

        if (page.entries.isEmpty()) {
            // 空白日：不写字，只留一条极淡的横线，像等人来填。
            Spacer(Modifier.height(38.dp))
            Canvas(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(2.dp)) {
                drawLine(Color(0x1F8E8778), Offset(0f, size.height / 2), Offset(size.width * 0.34f, size.height / 2), strokeWidth = 0.9f)
            }
            return@Column
        }

        Spacer(Modifier.height(8.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(scroll),
        ) {
            page.entries.forEachIndexed { i, entry ->
                if (i > 0) {
                    Spacer(Modifier.height(16.dp))
                    Canvas(Modifier.fillMaxWidth().height(1.dp)) {
                        drawLine(Color(0x228E8778), Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 0.6f)
                    }
                    Spacer(Modifier.height(16.dp))
                }
                Text(
                    cleanTitle(entry.title),
                    color = Ink,
                    fontSize = 16.sp,
                    lineHeight = 24.sp,
                    fontFamily = FontFamily.Serif,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.pointerInput(entry.id) {
                        detectTapGestures(onTap = { onOpen(entry) })
                    },
                )
                Spacer(Modifier.height(10.dp))
                DiaryMarkdown(
                    source = entry.body.trim(),
                    color = Ink.copy(alpha = 0.86f),
                    soft = InkSoft,
                    accent = Brass,
                    base = 12.5.sp,
                    line = 22.sp,
                    onTap = { onOpen(entry) },
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** 收藏页：两列拍立得，末尾一个虚线加号；长按可抽走一张。 */
@Composable
private fun BoxScope.PhotoContent(
    photos: List<String>,
    photoFile: (String) -> java.io.File,
    onAddPhotos: () -> Unit,
    onRemovePhoto: (String) -> Unit,
) {
    var pending by remember { mutableStateOf<String?>(null) }
    Column(
        Modifier.fillMaxSize().padding(start = 20.dp, end = 14.dp, top = 24.dp, bottom = 14.dp),
    ) {
        Text(
            "Collection",
            color = Ink,
            fontSize = 18.sp,
            fontFamily = FontFamily.Serif,
            fontStyle = FontStyle.Italic,
        )
        Spacer(Modifier.height(10.dp))
        if (photos.isEmpty()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(4.dp)
                    .pointerInput(Unit) { detectTapGestures(onTap = { onAddPhotos() }) },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.fillMaxWidth().height(140.dp).background(Color(0x0DFFFFFF), RoundedCornerShape(3.dp)),
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawRoundRect(
                            color = Color(0x338E8778),
                            cornerRadius = CornerRadius(3.dp.toPx()),
                            style = Stroke(1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 6f))),
                        )
                    }
                    Column(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("＋", color = InkSoft, fontSize = 21.sp, fontWeight = FontWeight.Light)
                        Spacer(Modifier.height(5.dp))
                        Text("塞点东西进来", color = InkSoft, fontSize = 10.sp, letterSpacing = 1.sp)
                    }
                }
            }
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val gap = 8.dp
                val cw = (maxWidth - gap) / 2
                val ch = cw * 1.24f
                androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                    columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(2),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                    verticalArrangement = Arrangement.spacedBy(gap),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(photos.size + 1) { i ->
                        if (i == photos.size) {
                            AddTile(cw, ch, onAddPhotos)
                        } else {
                            Polaroid(
                                name = photos[i],
                                file = photoFile(photos[i]),
                                width = cw,
                                height = ch,
                                tilt = ((i * 37) % 5 - 2) * 0.7f,
                                onLongPress = { pending = photos[i] },
                            )
                        }
                    }
                }
            }
        }
    }

    pending?.let { name ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pending = null },
            confirmButton = {
                Text(
                    "抽走",
                    color = Brass,
                    fontSize = 13.sp,
                    modifier = Modifier.clickable { onRemovePhoto(name); pending = null }.padding(8.dp),
                )
            },
            dismissButton = {
                Text("算了", color = InkSoft, fontSize = 13.sp, modifier = Modifier.clickable { pending = null }.padding(8.dp))
            },
            title = { Text("抽走这一张？", color = Ink, fontSize = 15.sp, fontFamily = FontFamily.Serif) },
            containerColor = Color(0xFFFDFCF9),
        )
    }
}

@Composable
private fun Polaroid(
    name: String,
    file: java.io.File,
    width: Dp,
    height: Dp,
    tilt: Float,
    onLongPress: () -> Unit,
) {
    Box(
        Modifier
            .size(width, height)
            .graphicsLayer { rotationZ = tilt }
            .background(Color(0xFFFFFFFF), RoundedCornerShape(2.dp))
            .padding(4.dp)
            .pointerInput(name) { detectTapGestures(onLongPress = { onLongPress() }) },
    ) {
        AsyncImage(
            model = file,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun AddTile(width: Dp, height: Dp, onAdd: () -> Unit) {
    Box(
        Modifier
            .size(width, height)
            .background(Color(0x0DFFFFFF), RoundedCornerShape(2.dp))
            .clickable { onAdd() },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawRoundRect(
                color = Color(0x338E8778),
                cornerRadius = CornerRadius(2.dp.toPx()),
                style = Stroke(1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 6f))),
            )
        }
        Text("＋", color = InkSoft, fontSize = 20.sp, fontWeight = FontWeight.Light)
    }
}

/** 左脊三个金属环：椭圆环穿过纸面，环上有一道高光。 */
@Composable
private fun RingBinder(modifier: Modifier) {
    Canvas(modifier) {
        val cx = 12.dp.toPx()
        val rx = 9.dp.toPx()
        val ry = 6.5.dp.toPx()
        val ys = listOf(size.height * 0.20f, size.height * 0.50f, size.height * 0.80f)
        for (y in ys) {
            drawOval(
                color = Color(0x12000000),
                topLeft = Offset(cx - rx, y - ry),
                size = Size(rx * 2, ry * 2),
                style = Stroke(3.2.dp.toPx()),
            )
            drawOval(
                color = Color(0xFFF2F1F4),
                topLeft = Offset(cx - rx, y - ry),
                size = Size(rx * 2, ry * 2),
                style = Stroke(2.6.dp.toPx()),
            )
            drawOval(
                color = Color(0xFFA9A6AC).copy(alpha = 0.55f),
                topLeft = Offset(cx - rx, y - ry),
                size = Size(rx * 2, ry * 2),
                style = Stroke(0.9.dp.toPx()),
            )
            drawArc(
                color = Color.White.copy(alpha = 0.9f),
                startAngle = 200f,
                sweepAngle = 70f,
                useCenter = false,
                topLeft = Offset(cx - rx * 0.86f, y - ry * 0.86f),
                size = Size(rx * 1.72f, ry * 1.72f),
                style = Stroke(1.1.dp.toPx(), cap = StrokeCap.Round),
            )
        }
    }
}

/** 右侧三个页签。 */
@Composable
private fun ChapterTabs(
    index: Int,
    pages: List<BookPage>,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val targets = listOf(
        "I" to 0,
        "II" to 1,
        "III" to pages.lastIndex,
    )
    Column(modifier) {
        Spacer(Modifier.height(34.dp))
        targets.forEach { (mark, target) ->
            val active = index == target
            Box(
                Modifier
                    .width(20.dp)
                    .height(32.dp)
                    .background(
                        if (active) Color(0xF2FBFAF7) else Color(0x80F6F5F1),
                        RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp),
                    )
                    .clickable { onPick(target) },
                contentAlignment = Alignment.Center,
            ) {
                Text(mark, color = if (active) Ink else InkFaint, fontSize = 9.sp)
            }
            Spacer(Modifier.height(50.dp))
        }
    }
}

/** 书内底边：这一页叫什么、第几页。换本的事交给书下面那排点。 */
@Composable
private fun Pager(
    index: Int,
    pages: List<BookPage>,
    month: YearMonth,
    onJump: (Int) -> Unit,
) {
    val label = pages.getOrNull(index)?.label(month) ?: ""

    Text(
        "$label   ·   %02d / %02d".format(index + 1, pages.size),
        color = InkSoft,
        fontSize = 9.5.sp,
        letterSpacing = 1.1.sp,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        textAlign = TextAlign.Center,
    )
}

private fun monthName(m: YearMonth): String = listOf(
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December",
)[m.monthValue - 1]

private fun cleanTitle(title: String): String {
    val t = title.trim()
    val cleaned = t.replace(
        Regex("^\\d{4}-\\d{1,2}-\\d{1,2}([ T]\\d{1,2}[-:]\\d{1,2}([-:]\\d{1,2})?)?\\s*"),
        "",
    )
    return cleaned.ifBlank { t }
}
