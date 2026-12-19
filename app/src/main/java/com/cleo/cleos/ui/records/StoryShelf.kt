package com.cleo.cleos.ui.records

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cleo.cleos.data.SereinPanel
import com.cleo.cleos.ui.records.easteregg.BookTowerEgg
import kotlin.math.hypot
import com.cleo.cleos.ui.chat.MessageText

/**
 * 叙事卷：一卷卷故事像书一样立在书架上，木架板 + 书脊 + 封面 + 书页白边 + 投影，
 * 高低错落、轻微倾斜。点一本书展开成竖向羊皮卷，白色纸面看全文。背景留空由用户自己换。
 */
@Composable
fun StoryShelf(
    entries: List<SereinPanel.Entry>,
    bottomInset: Dp,
) {
    if (entries.isEmpty()) return
    // 彩蛋只在未眠包（com.chat.cleos.xun）启用，归汀包连触发区都不渲染。
    val eggEnabled = LocalContext.current.packageName == "com.chat.cleos.xun"
    var preview by remember { mutableStateOf<SereinPanel.Entry?>(null) }
    var opened by remember { mutableStateOf<SereinPanel.Entry?>(null) }
    // 未眠包彩蛋：书架左上角连点 7 次切换「黢黑木柜」事故版。
    // 状态与正式书架互不干扰，只在需要时决定渲染哪一版。
    var egg by remember { mutableStateOf(false) }
    var eggTaps by remember { mutableStateOf(0) }
    var eggLastTap by remember { mutableStateOf(0L) }
    val titles = entries.map { cleanEntryTitle(it.title) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val h = maxHeight
        Box(
            Modifier
                .fillMaxSize()
                .padding(bottom = bottomInset + 16.dp),
        ) {
            if (egg) {
                BookTowerEgg(
                    titles = titles,
                    towerHeight = h - bottomInset - 16.dp,
                    onOpen = { preview = entries[it] },
                )
            } else {
                BookTower3D(
                    titles = titles,
                    towerHeight = h - bottomInset - 16.dp,
                    onOpen = { preview = entries[it] },
                )
            }
            // 隐蔽触发区：仅限未眠包。左上角一小块透明区域，连点 7 次切版。
            // Canvas 的点击仍照常派发，这块区域没有书，不会误开卷。
            if (eggEnabled) {
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .width(52.dp)
                        .height(52.dp)
                        .pointerInput(Unit) {
                            detectTapGestures {
                                val now = SystemClock.elapsedRealtime()
                                val span = now - eggLastTap
                                eggTaps = if (span in 0..1200L) eggTaps + 1 else 1
                                eggLastTap = now
                                if (eggTaps >= 7) {
                                    egg = !egg
                                    eggTaps = 0
                                    eggLastTap = 0L
                                }
                            }
                        }
                )
            }
        }
    }
    preview?.let { entry ->
        BookFlipDialog(
            entry = entry,
            onDismiss = { preview = null },
            onOpenDetail = { opened = entry; preview = null },
        )
    }
    opened?.let { entry ->
        OpenScrollDialog(entry = entry, onDismiss = { opened = null })
    }
}

/**
 * 书塔：所有叙事卷摞在页面中下部，每多一本就往上叠一本，歪歪扭扭不规则。
 * 每本书按 3D 盒子建模（封面 / 书脊 / 书口三面），整摞绕竖轴 Y 旋转——横拖可
 * 360° 转着看书名，书脊上的标题跟着透视变形。点某本展开羊皮卷。
 */
@Composable
private fun Bookshelf(
    entries: List<SereinPanel.Entry>,
    width: Dp,
    viewHeight: Dp,
    onOpen: (SereinPanel.Entry) -> Unit,
) {
    if (entries.isEmpty()) return
    val density = LocalDensity.current
    var yaw by remember { mutableStateOf(0f) }

    val n = entries.size
    val bookW = 176.dp
    val bookD = 46.dp
    val layer = 26.dp
    val stackH = layer * n + bookD + 10.dp
    val baseY = (viewHeight * 0.74f).coerceAtLeast(stackH + 24.dp)
    val centerX = width / 2
    val stackTop = baseY - stackH

    // 每本书：书脊左上角 x、底边 y、厚度；从下往上累积叠高，左右错位、厚度微变。
    val books = remember(entries, width, viewHeight) {
        var bottom = baseY - 8.dp
        entries.indices.map { i ->
            val thick = layer + ((shelfHash(i, 44) - 0.5f) * 7f).dp
            val x0 = centerX - bookW / 2 + ((shelfHash(i, 41) - 0.5f) * 52f).dp
            val item = Triple(x0, bottom, thick)
            bottom -= thick
            item
        }
    }

    Box(
        Modifier
            .fillMaxWidth()
            .height(viewHeight)
            // 横拖旋转整摞书。
            .pointerInput(Unit) {
                detectHorizontalDragGestures { _, drag ->
                    yaw = (yaw + drag * 0.5f).coerceIn(-72f, 72f)
                }
            }
            // 点某本书展开羊皮卷（用未旋转的布局坐标命中）。
            .pointerInput(Unit) {
                detectTapGestures { off ->
                    val x = with(density) { off.x.toDp() }
                    val y = with(density) { off.y.toDp() }
                    for (i in 0 until n) {
                        val (bx, by, th) = books[i]
                        if (y in (by - th)..by && x in (bx - 4.dp)..(bx + bookW + 24.dp)) {
                            onOpen(entries[i])
                            break
                        }
                    }
                }
            },
    ) {
        // 旋转层：绕竖轴旋转，带透视；书名随书脊面一起做 3D 变形。
        Box(
            Modifier
                .fillMaxWidth()
                .height(stackH)
                .offset(y = stackTop)
                .graphicsLayer {
                    rotationY = yaw
                    cameraDistance = 820f
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0.5f)
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val L = bookW.toPx()
                val eyx = 0.46f * bookD.toPx()
                val eyy = -0.34f * bookD.toPx()
                // 从底往上画：上面的书自然盖住下面书的封面。
                for (i in 0 until n) {
                    val x0 = books[i].first.toPx()
                    val y0 = (books[i].second - stackTop).toPx()
                    val th = books[i].third.toPx()
                    val cover = coverColors(i)
                    val cTop = cover[0]
                    val cDeep = cover[1]

                    // 右侧书口（书页）：米白 + 页纹。
                    drawPath(
                        Path().apply {
                            moveTo(x0 + L, y0)
                            lineTo(x0 + L + eyx, y0 + eyy)
                            lineTo(x0 + L + eyx, y0 + eyy - th)
                            lineTo(x0 + L, y0 - th)
                            close()
                        },
                        Brush.linearGradient(listOf(Color(0xFFF6EFE0), Color(0xFFE2D4BA))),
                    )
                    for (k in 1..4) {
                        val f = k / 5f
                        drawLine(
                            Color(0x4A8A7255),
                            Offset(x0 + L + eyx * f, y0 + eyy * f - 1f),
                            Offset(x0 + L + eyx * f, y0 + eyy * f - th + 1f),
                            1f,
                        )
                    }

                    // 顶面（封面）：向后上方倾斜的平行四边形 + 烫金框。
                    drawPath(
                        Path().apply {
                            moveTo(x0, y0 - th)
                            lineTo(x0 + L, y0 - th)
                            lineTo(x0 + L + eyx, y0 - th + eyy)
                            lineTo(x0 + eyx, y0 - th + eyy)
                            close()
                        },
                        Brush.linearGradient(listOf(cTop, cDeep)),
                    )
                    drawPath(
                        Path().apply {
                            moveTo(x0 + L * 0.08f, y0 - th + eyy * 0.10f)
                            lineTo(x0 + L * 0.92f, y0 - th + eyy * 0.10f)
                            lineTo(x0 + L * 0.92f + eyx * 0.80f, y0 - th + eyy * 0.80f)
                            lineTo(x0 + L * 0.08f + eyx * 0.80f, y0 - th + eyy * 0.80f)
                            close()
                        },
                        Color(0x4AFFE9BE),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.2f),
                    )

                    // 书脊面（正面）：矩形 + 上下烫金线。
                    drawRect(
                        Brush.linearGradient(listOf(cDeep, cTop, cDeep)),
                        topLeft = Offset(x0, y0 - th),
                        size = Size(L, th),
                    )
                    drawLine(Color(0x88FFE9BE), Offset(x0, y0 - th + 2f), Offset(x0 + L, y0 - th + 2f), 1f)
                    drawLine(Color(0x66FFE9BE), Offset(x0, y0 - 2f), Offset(x0 + L, y0 - 2f), 1f)
                }
            }
            // 书脊标题：叠加到书脊矩形上，随旋转层做 3D 透视，清洗掉日期只留名称。
            for (i in 0 until n) {
                val x0 = books[i].first
                val y0 = books[i].second - stackTop
                val th = books[i].third
                Text(
                    cleanEntryTitle(entries[i].title),
                    color = Color(0xFFFBF2DF),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .offset(x = x0 + 4.dp, y = y0 - th)
                        .width(bookW - 8.dp)
                        .height(th)
                        .wrapContentHeight(Alignment.CenterVertically),
                )
            }
        }
    }
}

/** 清洗标题：去掉开头的日期时间前缀（如 2026-09-24 14-19-22 ），只留名称。 */
private fun cleanEntryTitle(title: String): String {
    val t = title.trim()
    val cleaned = t.replace(
        Regex("^\\d{4}-\\d{1,2}-\\d{1,2}([ T]\\d{1,2}[-:]\\d{1,2}([-:]\\d{1,2})?)?\\s*"),
        "",
    )
    return cleaned.ifBlank { t }
}

/**
 * 书架上点书后的中间层：一本可拖着转的 3D 书。轻点才进入全文卷轴，
 * 所以误触不会直接把人扔进长文，也符合「点书 → 翻看 → 再看详情」的顺序。
 */
@Composable
private fun BookFlipDialog(
    entry: SereinPanel.Entry,
    onDismiss: () -> Unit,
    onOpenDetail: () -> Unit,
) {
    val cover = coverColors(entry.title.hashCode() and 0x7fffffff)[1]
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0x99211E1B))
                .clickable { onDismiss() },
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 96.dp),
            ) {
                BookSingle3D(
                    title = cleanEntryTitle(entry.title),
                    cover = cover,
                    onTap = onOpenDetail,
                )
            }
            Text(
                "拖动转一转 · 轻点展开全文",
                color = Color(0xFFE8DCC6),
                fontSize = 13.sp,
                fontFamily = FontFamily.Serif,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 56.dp),
            )
        }
    }
}

/**
 * 点书后展开成竖向羊皮卷：上下木轴 + 白色纸面，从上往下展开。
 * 标题在首，正文居中，"记录于"作为尾部落款。手机上比横向双页更好读。
 */
@Composable
private fun OpenScrollDialog(
    entry: SereinPanel.Entry,
    onDismiss: () -> Unit,
) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    val reveal by animateFloatAsState(
        targetValue = if (visible) 1f else 0.82f,
        animationSpec = tween(durationMillis = 300),
    )
    val fade by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = 220),
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0x99211E1B))
                .clickable { onDismiss() }
                .padding(horizontal = 24.dp, vertical = 44.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 420.dp)
                    // 整卷先裁成同一个圆角、铺一层纸色底：
                    // 卷边和纸面原本各自圆角半径不一致，四个角会漏出背景的深色缺口，
                    // 像被啃掉一角。统一裁剪 + 白底之后，角上永远是纸，不是背景。
                    .shadow(elevation = 16.dp, shape = RoundedCornerShape(4.dp), clip = false)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFFFFFFFF))
                    .graphicsLayer {
                        scaleY = reveal
                        alpha = fade
                    }
                    .clickable(enabled = false) {},
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // 纸张顶部自然向后卷起（与纸面同宽，无木轴无球）。
                ParchmentCurl(top = true)
                // 白色羊皮纸：可竖向滚动的正文。
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 260.dp, max = 520.dp)
                        .scrollPaper()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 30.dp),
                ) {
                    Text(
                        cleanEntryTitle(entry.title),
                        color = Color(0xFF2F2A25),
                        fontSize = 22.sp,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 30.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    Box(
                        Modifier
                            .width(44.dp)
                            .height(2.dp)
                            .background(Color(0xFFCDBB9C)),
                    )
                    Spacer(Modifier.height(10.dp))
                    if (entry.badge.isNotBlank()) {
                        Text(
                            entry.badge,
                            color = Color(0xFF9A8B76),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Serif,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(14.dp))
                    }
                    // 正文
                    if (entry.body.isNotBlank()) {
                        MessageText(
                            entry.body,
                            color = Color(0xFF3B3631),
                            style = TextStyle(fontSize = 15.sp, lineHeight = 26.sp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Text(
                            "这一卷还没有写下内容。",
                            color = Color(0xFF9C9286),
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Serif,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center,
                        )
                    }
                    // 尾部落款
                    ScrollSignature(entry.date)
                    Spacer(Modifier.height(18.dp))
                    Text(
                        "点空白处合上卷轴",
                        color = Color(0xFFBDB4A6),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Serif,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                    )
                }
                // 纸张底部自然向后卷起。
                ParchmentCurl(top = false)
            }
        }
    }
}

/**
 * 纸张自然卷曲的端部：纸向后翻卷形成的圆柱状卷边，与纸面同宽、无木杆无球。
 * 用竖向明暗渐变模拟卷起纸面的受光与背光，两端收圆，顶部一道高光，下方一缕投影。
 */
@Composable
private fun ParchmentCurl(top: Boolean) {
    val curlH = 24.dp
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(curlH),
    ) {
        val w = size.width
        val h = size.height
        // 与整卷裁切半径一致（4dp）。卷边端面本来就被卷成圆柱、正面看不到圆弧，
        // 之前按高度取 10dp 圆角，反而在四角啃出缺口。
        val r = 4.dp.toPx()
        // 卷边占满整个自身高度；贴纸面的一端收成纯白，与纸面无缝相接，不留暗缝。
        // 外缘一侧做背光→受光→纯白的卷曲明暗，做出纸张向外翻卷的体积感。
        val shades = listOf(
            Color(0xFFDCD2BF), // 卷起的外缘（背光）
            Color(0xFFFFFFFF), // 受光
            Color(0xFFFDFCFA), // 过渡
            Color(0xFFFFFFFF), // 贴纸面：纯白，无缝
        )
        val colors = if (top) shades else shades.asReversed()
        drawRoundRect(
            brush = Brush.verticalGradient(colors, startY = 0f, endY = h),
            topLeft = Offset.Zero,
            size = Size(w, h),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r),
        )
        // 外缘高光细线，让卷曲更自然。
        val hy = if (top) 2f else h - 2f
        drawLine(
            color = Color(0xAAFFFFFF),
            start = Offset(r + 2f, hy),
            end = Offset(w - r - 2f, hy),
            strokeWidth = 1.2f,
        )
    }
}

/** 卷轴尾部落款：记录于 + 日期，右对齐。 */
@Composable
private fun ScrollSignature(date: String) {
    Spacer(Modifier.height(30.dp))
    Box(
        Modifier
            .fillMaxWidth()
            .padding(end = 8.dp),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Column(horizontalAlignment = Alignment.End) {
            Box(
                Modifier
                    .width(52.dp)
                    .height(1.dp)
                    .background(Color(0xFFD9CDB8)),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "记录于",
                color = Color(0xFFAE9F8A),
                fontSize = 11.sp,
                fontFamily = FontFamily.Serif,
            )
            if (date.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    date,
                    color = Color(0xFF6B5F50),
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Serif,
                )
            }
        }
    }
}

/** 羊皮纸白色纸面：从纯白起的极浅渐变，与上下卷边同色，不在自身接缝处投影。 */
private fun Modifier.scrollPaper(): Modifier = this.then(
    Modifier.background(
        Brush.verticalGradient(
            listOf(Color(0xFFFFFFFF), Color(0xFFFDFDFC), Color(0xFFF9F9F7)),
        ),
    ),
)

/** 书名竖排：中文逐字、英文按词，最多 7 组。 */
private fun verticalTitle(title: String): List<String> {
    val t = title.trim().ifBlank { "叙事卷" }
    val groups = mutableListOf<String>()
    var word = ""
    for (ch in t) {
        if (ch.isLetterOrDigit() && ch < '一') {
            word += ch
        } else {
            if (word.isNotBlank()) { groups += word; word = "" }
            groups += ch.toString()
        }
    }
    if (word.isNotBlank()) groups += word
    return groups.take(7)
}

/** 封面配色：低饱和的旧书色。 */
private fun coverColors(index: Int): List<Color> {
    val sets = listOf(
        listOf(Color(0xFFB4705A), Color(0xFF8E5140)), // 赭红
        listOf(Color(0xFF6E8A7A), Color(0xFF4E6859)), // 墨绿
        listOf(Color(0xFF7C7FA6), Color(0xFF5A5E86)), // 靛蓝
        listOf(Color(0xFFC09A5E), Color(0xFF967340)), // 驼黄
        listOf(Color(0xFFA4708A), Color(0xFF7E5068)), // 绛紫
        listOf(Color(0xFF6E8496), Color(0xFF4E6678)), // 青灰
    )
    return sets[index % sets.size]
}

/** 稳定伪随机 [0,1)。 */
private fun shelfHash(i: Int, salt: Int): Float {
    var x = (i * 374761393 + salt * 668265263) and 0x7fffffff
    x = (x xor (x shr 13)) * 1274126177
    x = x and 0x7fffffff
    return (x % 10000) / 10000f
}
