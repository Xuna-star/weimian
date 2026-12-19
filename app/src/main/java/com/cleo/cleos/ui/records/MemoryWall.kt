package com.cleo.cleos.ui.records

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.cleo.cleos.AppContainer
import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.ui.chat.MessageText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.data.SereinPanel
import kotlinx.coroutines.launch
import java.io.File

/**
 * 记忆墙：几根暖色灯串横过，串着暖黄小灯泡（带光晕）；一张张拍立得照片用木夹子
 * 夹在灯串上，照片是暖色相纸 + 简笔插画 + 手写感标题 + 日期，错落倾斜、有远近景深。
 * 背景留空（透明），由外部 / 用户自己换背景。点照片弹全文卡。
 */
@Composable
fun MemoryWall(
    entries: List<SereinPanel.Entry>,
    bottomInset: Dp,
    panel: SereinPanel,
    container: AppContainer,
    settings: AppSettings,
) {
    if (entries.isEmpty()) return
    val scope = rememberCoroutineScope()
    // 记录点开的是哪张卡（含序号），这样全文卡头图和墙上那张用同一张照片。
    var opened by remember { mutableStateOf<Pair<SereinPanel.Entry, Int>?>(null) }

    // 拍立得相纸里的图画自定义：可多选一批照片，复用 ImageStore，文件名写进 AppSettings。
    // 每张卡按稳定伪随机从这批图里取一张，相邻卡不重复、重开也不变。
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(12)) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                runCatching {
                    val stored = uris.map { container.images.import(it, maxEdge = 1200, prefix = "polaroid-") }
                    container.settings.update { it.copy(polaroidPhotos = stored.map { p -> p.file }) }
                }
            }
        }
    }
    val customFiles = settings.polaroidPhotos
        .mapNotNull { container.images.file(it) }
        .filter { it.exists() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = maxWidth
        Box(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = bottomInset + 16.dp),
        ) {
            StringWall(
                entries = entries,
                width = w,
                customFiles = customFiles,
                onPick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                onReset = { scope.launch { container.settings.update { it.copy(polaroidPhotos = emptyList()) } } },
                photoCount = customFiles.size,
                onOpen = { entry, idx -> opened = entry to idx },
            )
        }
    }
    // 点卡片：弹一张拍立得全文卡，联网拉全文并把字段都渲染出来。
    opened?.let { (entry, idx) ->
        PolaroidFullCard(
            entry = entry,
            panel = panel,
            photo = pickPhoto(customFiles, idx),
            onDismiss = { opened = null },
        )
    }
}

/** 按卡片索引从图库里稳定取一张：相邻不重复，打乱顺序，重开不变。 */
private fun pickPhoto(files: List<java.io.File>, index: Int): java.io.File? {
    if (files.isEmpty()) return null
    if (files.size == 1) return files[0]
    // 互质步长跳位，避免相邻卡取到同一张；index 来自卡片序号，稳定。
    val step = 1 + (files.size * 2) / 3
    return files[(index * step + index / files.size) % files.size]
}

/** 灯串 + 挂在上面的拍立得卡。 */
@Composable
private fun StringWall(
    entries: List<SereinPanel.Entry>,
    width: Dp,
    customFiles: List<File>,
    onPick: () -> Unit,
    onReset: () -> Unit,
    photoCount: Int,
    onOpen: (SereinPanel.Entry, Int) -> Unit,
) {
    val perString = 3
    val strings = (entries.size + perString - 1) / perString
    val stringH = 236.dp
    val topPad = 18.dp
    val sag = 26.dp // 绳子下垂量，与 Canvas 里的 drawString 共用
    val barH = 40.dp
    val totalH = topPad + barH + stringH * strings + 24.dp

    // 相纸图画自定义入口：紧贴灯串上方，低调的小胶囊。
    PhotoControlBar(
        modifier = Modifier.fillMaxWidth().height(barH).padding(horizontal = 16.dp),
        photoCount = photoCount,
        onPick = onPick,
        onReset = onReset,
    )
    Box(Modifier.fillMaxWidth().height(totalH - barH)) {
        // 电线 + 灯泡：一整层 Canvas，画在卡片后面。坐标相对本 Box（已在控制条下方）。
        Canvas(Modifier.fillMaxWidth().height(totalH - barH)) {
            val w = width.toPx()
            for (s in 0 until strings) {
                val y0 = (topPad + stringH * s + 14.dp).toPx()
                drawString(w, y0, sag.toPx(), s)
            }
        }

        // 拍立得照片卡：夹子锚定在绳子曲线上，卡片从夹子往下垂。
        entries.forEachIndexed { i, entry ->
            val s = i / perString
            val slot = i % perString
            val countThis = minOf(perString, entries.size - s * perString)
            val seg = width / (countThis + 1)
            val y0 = topPad + stringH * s + 14.dp

            val jx = ((memHash01(i, 11) - 0.5f) * 30f).dp
            val cx = seg * (slot + 1) + jx
            // 二次贝塞尔求绳子在 cx 处的 y：P0=(-10,y0) P1=(w/2,y0+2sag) P2=(w+10,y0)。
            // t≈(cx+10)/(w+20)，y=y0+4·sag·t·(1-t)。夹子骑在这个点上，不会再浮空。
            val t = ((cx + 10.dp) / (width + 20.dp)).coerceIn(0f, 1f)
            val ropeY = y0 + sag * (4f * t * (1f - t))
            val cardTop = ropeY
            val tilt = (memHash01(i, 13) - 0.5f) * 16f

            // 远近景深：约 1/4 的卡片当作"后排"，缩小、变淡。
            val back = memHash01(i, 14) > 0.74f
            val scale = if (back) 0.78f else 1f
            val alpha = if (back) 0.62f else 1f

            PolaroidCard(
                entry = entry,
                index = i,
                x = cx,
                top = cardTop,
                tilt = tilt,
                scale = scale,
                alpha = alpha,
                photo = pickPhoto(customFiles, i),
                onOpen = { onOpen(entry, i) },
            )
        }
    }
}

/** 相纸图画自定义入口：左边文字提示，右边「换图」/「还原」小胶囊。 */
@Composable
private fun PhotoControlBar(
    modifier: Modifier,
    photoCount: Int,
    onPick: () -> Unit,
    onReset: () -> Unit,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (photoCount > 0) "拍立得相纸 · $photoCount 张随机" else "拍立得相纸 · 简笔画",
            color = Color(0xFF7C6E5C),
            fontSize = 12.sp,
            fontFamily = FontFamily.Serif,
            modifier = Modifier.weight(1f),
        )
        Text(
            if (photoCount > 0) "换图" else "放照片",
            color = Color(0xFF8A6B3E),
            fontSize = 11.sp,
            fontFamily = FontFamily.Serif,
            modifier = Modifier
                .clickable { onPick() }
                .background(Color(0x33B98D5A), RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 5.dp),
        )
        if (photoCount > 0) {
            Spacer(Modifier.width(10.dp))
            Text(
                "还原",
                color = Color(0xFF9A8C7A),
                fontSize = 11.sp,
                fontFamily = FontFamily.Serif,
                modifier = Modifier
                    .clickable { onReset() }
                    .padding(horizontal = 6.dp, vertical = 5.dp),
            )
        }
    }
}

/**
 * 一根灯串：微微下垂的深色电线 + 若干暖黄灯泡，每个灯泡带三层径向光晕。
 * 灯泡在绳上的位置固定（按绳索引 stall），和卡片错开，不会全被卡挡住。
 */
private fun DrawScope.drawString(w: Float, y0: Float, sag: Float, seed: Int) {
    val path = Path().apply {
        moveTo(-10f, y0)
        quadraticBezierTo(w / 2f, y0 + sag * 2f, w + 10f, y0)
    }
    // 电线：深色芯 + 一点高光。
    drawPath(path, Color(0xFF4A4038).copy(alpha = 0.55f), style = Stroke(width = 2.2f, cap = StrokeCap.Round))

    val bulbs = 7
    for (k in 0..bulbs) {
        val t = k / bulbs.toFloat()
        // 二次贝塞尔求点，与卡片夹子用同一条曲线。
        val inv = 1f - t
        val px = inv * inv * -10f + 2 * inv * t * (w / 2f) + t * t * (w + 10f)
        val py = inv * inv * y0 + 2 * inv * t * (y0 + sag * 2f) + t * t * y0
        // 灯泡垂下一点点。
        val drop = 5f + ((k + seed) % 3) * 2f
        val bx = px
        val by = py + drop
        // 外层大光晕 → 内层亮芯。
        drawCircle(
            Brush.radialGradient(
                listOf(
                    Color(0xFFFFE9A8).copy(alpha = 0.34f),
                    Color(0xFFFFD98A).copy(alpha = 0.10f),
                    Color(0xFFFFD98A).copy(alpha = 0f),
                ),
                center = Offset(bx, by),
                radius = 46f,
            ),
            radius = 46f,
            center = Offset(bx, by),
        )
        drawCircle(Color(0xFFFFF3C4).copy(alpha = 0.95f), radius = 5.6f, center = Offset(bx, by))
        drawCircle(Color.White.copy(alpha = 0.9f), radius = 2.2f, center = Offset(bx - 1.2f, by - 1.4f))
        // 灯座小帽。
        drawLine(
            Color(0xFF4A4038).copy(alpha = 0.5f),
            start = Offset(px, py),
            end = Offset(bx, by - 5f),
            strokeWidth = 1.4f,
        )
    }
}

/** 一张拍立得照片：木夹子 + 白边相纸 + 暖色插画 + 手写标题 + 日期。 */
@Composable
private fun BoxScope.PolaroidCard(
    entry: SereinPanel.Entry,
    index: Int,
    x: Dp,
    top: Dp,
    tilt: Float,
    scale: Float,
    alpha: Float,
    photo: File?,
    onOpen: () -> Unit,
) {
    val cardW = 118.dp
    val photoH = 104.dp
    val cardH = photoH + 42.dp

    // 夹子跨在绳子上（绳子在 y=0），相纸从绳子下方垂下。夹子拆前后两片：
    // 后片画在相纸下层（下半被纸遮住），前片画在相纸上层（压住纸的顶端），
    // 于是看起来“一半在绳后、一半在纸前”，真正夹住了绳子与相纸。
    val paperTop = 4.dp
    val clipTop = (-7).dp
    Box(
        Modifier
            .offset(x = x - cardW / 2, y = top)
            .width(cardW)
            .graphicsLayer {
                rotationZ = tilt
                scaleX = scale
                scaleY = scale
                // 缩放围绕顶部绳子处，夹子位置不变，后排小卡也咬在绳子上。
                transformOrigin = TransformOrigin(0.5f, 0f)
                this.alpha = alpha
            },
    ) {
        // ① 夹子后片（左半）：在相纸下面，下半被相纸盖住。
        Box(
            Modifier
                .offset(x = 48.dp, y = clipTop)
                .width(12.dp)
                .height(15.dp)
                .graphicsLayer { rotationZ = -7f }
                .background(Brush.horizontalGradient(listOf(Color(0xFF9A7040), Color(0xFFBC9060))), RoundedCornerShape(2.dp))
                .border(0.5.dp, Color(0xFF7E5A32).copy(alpha = 0.7f), RoundedCornerShape(2.dp)),
        )

        // ② 相纸：白边 + 暖色照片区 + 标题 + 日期，带投影。
        Column(
            Modifier
                .offset(y = paperTop)
                .width(cardW)
                .height(cardH)
                .shadow(elevation = 10.dp, shape = RoundedCornerShape(2.dp), clip = false)
                .pointerInput(entry.id) { detectTapGestures(onTap = { onOpen() }) }
                .background(Color(0xFFFBF7EF), RoundedCornerShape(2.dp))
                .padding(start = 7.dp, end = 7.dp, top = 7.dp, bottom = 5.dp),
        ) {
            // 照片区：自定义图铺满裁切；否则暖色渐变底 + 简笔插画。米白相纸外壳不变。
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(photoH)
                    .background(photoBrush(index), RoundedCornerShape(1.dp)),
            ) {
                if (photo != null) {
                    AsyncImage(
                        model = photo,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    )
                } else {
                    Canvas(Modifier.fillMaxSize()) { drawDoodle(index, size.width, size.height) }
                }
            }
            Spacer(Modifier.height(6.dp))
            // 手写感标题：一到两行。
            Text(
                previewText(entry.title),
                color = Color(0xFF4A4038),
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Medium,
                lineHeight = 14.sp,
                maxLines = 2,
                textAlign = TextAlign.Start,
            )
            Spacer(Modifier.height(2.dp))
            val d = prettyDate(entry.date)
            if (d.isNotBlank()) {
                Text(d, color = Color(0xFF9A8C7A), fontSize = 8.sp, fontFamily = FontFamily.Serif)
            }
        }

        // ③ 夹子前片（右半）：在相纸上面，压住纸的顶端 + 金属簧。
        Box(
            Modifier
                .offset(x = 58.dp, y = clipTop)
                .width(12.dp)
                .height(15.dp)
                .graphicsLayer { rotationZ = 7f }
                .shadow(elevation = 3.dp, shape = RoundedCornerShape(2.dp), clip = false)
                .background(Brush.horizontalGradient(listOf(Color(0xFFD2A670), Color(0xFFB08148))), RoundedCornerShape(2.dp))
                .border(0.5.dp, Color(0xFF7E5A32).copy(alpha = 0.75f), RoundedCornerShape(2.dp)),
        ) {
            // 金属簧：跨在两片之间。
            Box(
                Modifier
                    .offset(x = (-3).dp, y = 5.dp)
                    .width(5.dp)
                    .height(6.dp)
                    .background(Brush.horizontalGradient(listOf(Color(0xFFCFCFCF), Color(0xFF8E8E8E))), RoundedCornerShape(1.dp)),
            )
        }
    }
}

/** 每张卡的暖色相纸渐变，按索引轮换几种。 */
private fun photoBrush(index: Int): Brush {
    val sets = listOf(
        listOf(Color(0xFFF6D9A8), Color(0xFFE9B98A)),
        listOf(Color(0xFFF3E2C0), Color(0xFFDCC79E)),
        listOf(Color(0xFFF0C9B4), Color(0xFFDDA98E)),
        listOf(Color(0xFFEDE0C4), Color(0xFFCDBE98)),
        listOf(Color(0xFFF4D2B0), Color(0xFFE0B48F)),
        listOf(Color(0xFFE8DCC6), Color(0xFFC9BCA2)),
    )
    val c = sets[index % sets.size]
    return Brush.linearGradient(c)
}

/**
 * 照片上的简笔插画：月亮、碗、星星、杯子、山、叶子……纯线条，米白色半透明，
 * 呼应参考图那种暖色卡片上的手绘符号。按索引选一种。
 */
private fun DrawScope.drawDoodle(index: Int, w: Float, h: Float) {
    val ink = Color(0xFFFFF7E8).copy(alpha = 0.86f)
    val stroke = Stroke(width = 2.6f, cap = StrokeCap.Round)
    val cx = w / 2f
    val cy = h / 2f
    when (index % 6) {
        0 -> { // 月牙 + 小星
            drawCircle(ink.copy(alpha = 0.5f), radius = h * 0.28f, center = Offset(cx, cy - 4f))
            drawCircle(
                Color(0xFFF6D9A8),
                radius = h * 0.24f,
                center = Offset(cx + h * 0.11f, cy - h * 0.06f),
            )
            drawStar(Offset(cx + h * 0.3f, cy - h * 0.28f), 7f, ink)
        }
        1 -> { // 一碗热汤
            val bw = w * 0.34f
            drawArc(
                ink, 0f, 180f, false,
                topLeft = Offset(cx - bw / 2, cy - 6f),
                size = androidx.compose.ui.geometry.Size(bw, bw * 0.5f),
                style = stroke,
            )
            drawLine(ink, Offset(cx - bw / 2 - 6f, cy - 6f), Offset(cx + bw / 2 + 6f, cy - 6f), 2.6f)
            for (k in -1..1) {
                val sx = cx + k * 12f
                drawLine(
                    ink.copy(alpha = 0.7f),
                    Offset(sx, cy - 14f),
                    Offset(sx + 5f, cy - 30f),
                    2f, cap = StrokeCap.Round,
                )
            }
        }
        2 -> { // 星星 + 光点
            drawStar(Offset(cx, cy), h * 0.24f, ink)
            drawStar(Offset(cx - h * 0.32f, cy - h * 0.26f), 5f, ink.copy(alpha = 0.7f))
            drawStar(Offset(cx + h * 0.34f, cy + h * 0.22f), 4f, ink.copy(alpha = 0.7f))
        }
        3 -> { // 杯子
            val cw = w * 0.26f
            drawRoundRect(
                ink,
                topLeft = Offset(cx - cw / 2, cy - 14f),
                size = androidx.compose.ui.geometry.Size(cw, h * 0.3f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f, 6f),
                style = stroke,
            )
            drawArc(
                ink, -90f, 180f, false,
                topLeft = Offset(cx + cw / 2 - 2f, cy - 6f),
                size = androidx.compose.ui.geometry.Size(20f, 26f),
                style = stroke,
            )
            drawLine(ink.copy(alpha = 0.6f), Offset(cx - 10f, cy - 26f), Offset(cx - 6f, cy - 38f), 2f)
            drawLine(ink.copy(alpha = 0.6f), Offset(cx + 6f, cy - 26f), Offset(cx + 10f, cy - 38f), 2f)
        }
        4 -> { // 远山 + 太阳
            drawCircle(ink.copy(alpha = 0.8f), radius = 12f, center = Offset(cx + h * 0.26f, cy - h * 0.22f))
            val m = Path().apply {
                moveTo(cx - w * 0.4f, cy + h * 0.16f)
                lineTo(cx - h * 0.1f, cy - h * 0.16f)
                lineTo(cx + h * 0.14f, cy + h * 0.1f)
                lineTo(cx + w * 0.4f, cy - h * 0.1f)
            }
            drawPath(m, ink, style = stroke)
        }
        5 -> { // 叶子
            val leaf = Path().apply {
                moveTo(cx - h * 0.28f, cy + h * 0.26f)
                quadraticBezierTo(cx, cy - h * 0.34f, cx + h * 0.3f, cy - h * 0.22f)
                quadraticBezierTo(cx + h * 0.1f, cy + h * 0.18f, cx - h * 0.28f, cy + h * 0.26f)
            }
            drawPath(leaf, ink, style = stroke)
            drawLine(
                ink.copy(alpha = 0.7f),
                Offset(cx - h * 0.28f, cy + h * 0.26f),
                Offset(cx + h * 0.26f, cy - h * 0.2f),
                1.8f,
            )
        }
    }
}

private fun DrawScope.drawStar(c: Offset, r: Float, color: Color) {
    val p = Path()
    for (k in 0 until 10) {
        val a = -Math.PI / 2 + k * Math.PI / 5
        val rr = if (k % 2 == 0) r else r * 0.45f
        val x = c.x + Math.cos(a).toFloat() * rr
        val y = c.y + Math.sin(a).toFloat() * rr
        if (k == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close()
    drawPath(p, color)
}

/** 稳定伪随机 [0,1)，同一张卡每次重组落点不变。 */
private fun memHash01(i: Int, salt: Int): Float {
    var x = (i * 374761393 + salt * 668265263) and 0x7fffffff
    x = (x xor (x shr 13)) * 1274126177
    x = x and 0x7fffffff
    return (x % 10000) / 10000f
}

private fun previewText(title: String): String = title.trim().take(26).ifBlank { "一段记忆" }

private fun prettyDate(date: String): String {
    if (date.length < 10) return date
    val y = date.take(4)
    val m = date.substring(5, 7).toIntOrNull() ?: return date
    val d = date.substring(8, 10).toIntOrNull() ?: return date
    return "$y 年 $m 月 $d 日"
}

/**
 * 点记忆卡弹出的拍立得全文卡：白边相纸 + 暖色插画头图 + 手写标题，
 * 下方把记忆的全部字段渲染出来（正文、领域、日期、更新时间、版本、线索），
 * 正文由 read_memory 联网拉取，拉不到时退回列表里的 cues。
 */
@Composable
private fun PolaroidFullCard(
    entry: SereinPanel.Entry,
    panel: SereinPanel,
    photo: File?,
    onDismiss: () -> Unit,
) {
    var full by remember(entry) { mutableStateOf(entry) }
    var loading by remember(entry) { mutableStateOf(entry.ref.isNotBlank()) }
    var cueExtra by remember(entry) { mutableStateOf(panel.cleanForDisplay(entry.body)) }
    // 来源清单：收起状态、是否在拉取、已拿到的条目。
    var sourcesOpen by remember(entry) { mutableStateOf(false) }
    var sourcesLoading by remember(entry) { mutableStateOf(false) }
    var shownSources by remember(entry) {
        mutableStateOf(entry.sources)
    }
    val sourceScope = rememberCoroutineScope()

    LaunchedEffect(entry) {
        if (entry.ref.isNotBlank()) {
            val r = runCatching { panel.scene(entry.ref) }.getOrNull()
            if (r != null) {
                full = r
                // 列表里带的 cues 单独留着，全文里没有就仍显示。
                if (r.body.isBlank()) full = r.copy(body = panel.cleanForDisplay(entry.body))
            }
            loading = false
        }
    }

    val seed = entry.id.hashCode()
    val ink = Color(0xFF4A4038)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0x99000000))
                .clickable { onDismiss() }
                .padding(horizontal = 24.dp, vertical = 52.dp),
            contentAlignment = Alignment.Center,
        ) {
            // 拍立得相纸。
            Column(
                Modifier
                    .fillMaxWidth()
                    .wrapContentHeight()
                    .clickable(enabled = false) {}
                    .graphicsLayer { rotationZ = -1f }
                    .shadow(elevation = 18.dp, shape = RoundedCornerShape(3.dp), clip = false)
                    .background(Color(0xFFFBF7EF), RoundedCornerShape(3.dp))
                    .padding(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 18.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                // 顶部夹子。
                Box(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .offset(y = (-10).dp)
                        .width(26.dp)
                        .height(16.dp)
                        .shadow(elevation = 3.dp, shape = RoundedCornerShape(2.dp), clip = false)
                        .background(
                            Brush.horizontalGradient(listOf(Color(0xFFA97C48), Color(0xFFD2A670))),
                            RoundedCornerShape(2.dp),
                        ),
                )
                // 头图：自定义图铺满裁切；否则暖色插画，和墙上卡片同一套。
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .background(photoBrush(kotlin.math.abs(seed)), RoundedCornerShape(2.dp)),
                ) {
                    if (photo != null) {
                        AsyncImage(
                            model = photo,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        )
                    } else {
                        Canvas(Modifier.fillMaxSize()) {
                            drawDoodle(kotlin.math.abs(seed), size.width, size.height)
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                // 标题：手写衬线。
                Text(
                    full.title,
                    color = ink,
                    fontSize = 19.sp,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 26.sp,
                )
                Spacer(Modifier.height(4.dp))
                // 领域徽标。
                if (full.badge.isNotBlank()) {
                    Text(
                        "✦ " + full.badge,
                        color = Color(0xFFB98D5A),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Serif,
                    )
                }
                Spacer(Modifier.height(12.dp))
                if (loading) {
                    CircularProgressIndicator(
                        color = Color(0xFFB98D5A),
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp),
                    )
                } else {
                    // 正文。
                    if (full.body.isNotBlank()) {
                        SectionLabel("正文")
                        MessageText(
                            full.body,
                            color = ink,
                            style = TextStyle(fontSize = 14.sp, lineHeight = 22.sp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                    // 字段表：日期 / 更新时间 / 版本 / 评论数 / 绑定来源数。
                    Field("日期", full.date.ifBlank { "—" })
                    if (full.updatedAt.isNotBlank()) Field("更新于", full.updatedAt)
                    if (full.revision.isNotBlank()) Field("版本", full.revision)
                    if (full.comments.isNotBlank()) Field("评论数", full.comments)
                    // 来源：默认收起，点开才拉原文片段，避免一打开就铺满整屏内部记录。
                    val sourceCount = full.sources.size
                        .takeIf { it > 0 } ?: full.boundSources.trim().toIntOrNull() ?: 0
                    if (sourceCount > 0) {
                        Spacer(Modifier.height(8.dp))
                        SourceSection(
                            count = sourceCount,
                            open = sourcesOpen,
                            loading = sourcesLoading,
                            sources = shownSources,
                            onToggle = {
                                sourcesOpen = !sourcesOpen
                                if (sourcesOpen && shownSources.isEmpty() && !sourcesLoading) {
                                    sourcesLoading = true
                                    sourceScope.launch {
                                        shownSources = panel.memorySources(full.ref, full.sources, full.title)
                                        sourcesLoading = false
                                    }
                                }
                            },
                        )
                    }
                    // 列表线索（cues）作为补充。
                    // 列表摘要若是同一段文字的截断版，就不再重复一遍。
                    val cueWorth = cueExtra.isNotBlank() &&
                        !full.body.contains(cueExtra) && !cueExtra.contains(full.body)
                    if (cueWorth) {
                        Spacer(Modifier.height(8.dp))
                        SectionLabel("线索")
                        Text(
                            cueExtra,
                            color = Color(0xFF7C6E5C),
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Serif,
                            lineHeight = 18.sp,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    "点空白处关闭",
                    color = Color(0xFFB4A794),
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Serif,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        color = Color(0xFFB98D5A),
        fontSize = 11.sp,
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.SemiBold,
    )
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun Field(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, color = Color(0xFF9A8C7A), fontSize = 11.sp, fontFamily = FontFamily.Serif, modifier = Modifier.width(52.dp))
        Text(value, color = Color(0xFF4A4038), fontSize = 11.sp, fontFamily = FontFamily.Serif, modifier = Modifier.weight(1f))
    }
}

/**
 * 「来源 N 条」：默认只占一行，点开才去拉当时的对话原文。
 * 记忆是总结出来的，来源是它的出处，属于想知道才看的细节，不该一上来就铺满整张卡。
 */
@Composable
private fun SourceSection(
    count: Int,
    open: Boolean,
    loading: Boolean,
    sources: List<SereinPanel.MemorySource>,
    onToggle: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .background(Color(0x12B98D5A))
                .clickable { onToggle() }
                .padding(horizontal = 9.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "来源 $count 条",
                color = Color(0xFF9A6F3E),
                fontSize = 11.sp,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (open) "收起" else "点开看看",
                color = Color(0xFF9A8C7A),
                fontSize = 10.sp,
                fontFamily = FontFamily.Serif,
                modifier = Modifier.weight(1f),
            )
            Text(if (open) "▴" else "▾", color = Color(0xFFB4A794), fontSize = 10.sp)
        }
        if (!open) return@Column
        Spacer(Modifier.height(6.dp))
        when {
            loading -> Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(
                    color = Color(0xFFB98D5A),
                    strokeWidth = 1.6.dp,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "正在翻找当时的对话…",
                    color = Color(0xFF9A8C7A),
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Serif,
                )
            }

            sources.isEmpty() -> Text(
                "这条记忆只留下了来源编号，没存原话。",
                color = Color(0xFF9A8C7A),
                fontSize = 11.sp,
                fontFamily = FontFamily.Serif,
                modifier = Modifier.padding(vertical = 4.dp),
            )

            else -> sources.forEach { SourceItem(it) }
        }
    }
}

@Composable
private fun SourceItem(src: SereinPanel.MemorySource) {
    // 素材（场景/日记/叙事卷）显示类型，对话消息显示「第 N 段」。
    val kind = when (src.kind) {
        "scene" -> "场景"
        "diary" -> "日记"
        "narrative" -> "叙事卷"
        "" -> ""
        else -> src.kind
    }
    val who = when (src.role.lowercase()) {
        "user", "human", "我" -> "我"
        "assistant", "ai", "model", "bot" -> "对方"
        else -> src.role
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 5.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(Color(0x0B4A4038))
            .padding(horizontal = 9.dp, vertical = 7.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (kind.isBlank()) "第 ${src.index} 段" else kind,
                color = Color(0xFFB98D5A),
                fontSize = 10.sp,
                fontFamily = FontFamily.Serif,
            )
            if (who.isNotBlank()) {
                Text(
                    " · $who",
                    color = Color(0xFF8C7E6C),
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Serif,
                )
            }
            Spacer(Modifier.weight(1f))
            if (src.time.isNotBlank()) {
                Text(
                    src.time.take(16),
                    color = Color(0xFFB4A794),
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Serif,
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            src.excerpt.ifBlank {
                // 只拿到编号时给出能对上号的信息，至少知道翻哪一段。
                val conv = src.conversationId.ifBlank { "—" }
                val msg = src.messageId.take(8).ifBlank { "—" }
                "对话 $conv · 消息 $msg"
            },
            color = Color(0xFF4A4038),
            fontSize = 12.sp,
            lineHeight = 18.sp,
            fontFamily = FontFamily.Serif,
        )
    }
}
