package com.cleo.cleos.ui.records

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/* ── 把日记正文按 Markdown 排版 ──────────────────────────────────────────
 * 只负责“写得像一本书”，不追求 CommonMark 全量：没有表格、图片、脚注。
 * 字仍是衬线，标题按级收细，符号用短横和圆点，避免把纸页变成网页。
 * 间距按块类型分开算：段落之间留气口，列表项之间收紧，标题上下留白最多。
 */

@Composable
internal fun DiaryMarkdown(
    source: String,
    color: Color,
    soft: Color,
    accent: Color,
    base: TextUnit,
    line: TextUnit,
    modifier: Modifier = Modifier,
    onTap: (() -> Unit)? = null,
) {
    val blocks = remember(source) { DiaryMd.parse(source) }
    if (blocks.isEmpty()) return
    // 点击空白处等于“打开全文”；正文里的链接由 Text 自己先吃掉，不会被这里抢走。
    val tap = if (onTap != null) modifier.pointerInput(onTap) {
        detectTapGestures(onTap = { onTap() })
    } else modifier

    Column(tap.fillMaxWidth()) {
        blocks.forEachIndexed { index, block ->
            when (block) {
                is MdBlock.Heading -> {
                    val scale = when (block.level) {
                        1 -> 1.50f
                        2 -> 1.32f
                        3 -> 1.14f
                        else -> 1.02f
                    }
                    Text(
                        text = inline(block.text, color, accent, base, bold = block.level <= 2),
                        color = if (block.level <= 2) color else color.copy(alpha = 0.9f),
                        fontSize = base * scale,
                        lineHeight = line * scale,
                        letterSpacing = if (block.level == 1) 0.6.sp else 0.3.sp,
                        fontFamily = FontFamily.Serif,
                    )
                }

                is MdBlock.Para -> Text(
                    text = inline(block.text, color, accent, base),
                    color = color,
                    fontSize = base,
                    lineHeight = line,
                    fontFamily = FontFamily.Serif,
                )

                is MdBlock.Item -> Row(Modifier.fillMaxWidth()) {
                    if (block.level > 0) Spacer(Modifier.width((block.level * 12).dp))
                    Text(
                        text = itemMarker(block),
                        color = if (block.checked == true) accent else soft,
                        fontSize = base,
                        lineHeight = line,
                        fontFamily = if (block.checked == null) FontFamily.Serif else FontFamily.Monospace,
                        modifier = Modifier.width(15.dp),
                    )
                    Text(
                        text = inline(block.text, color, accent, base),
                        color = if (block.checked == true) color.copy(alpha = 0.55f) else color,
                        fontSize = base,
                        lineHeight = line,
                        fontFamily = FontFamily.Serif,
                        textDecoration = if (block.checked == true) TextDecoration.LineThrough else null,
                        modifier = Modifier.weight(1f),
                    )
                }

                is MdBlock.Quote -> Text(
                    text = inline(block.text, soft, accent, base),
                    color = soft,
                    fontSize = base,
                    lineHeight = line,
                    fontFamily = FontFamily.Serif,
                    modifier = Modifier
                        .fillMaxWidth()
                        .drawBehind {
                            val x = 1.dp.toPx()
                            drawLine(
                                color = soft.copy(alpha = 0.45f),
                                start = Offset(x, 3.dp.toPx()),
                                end = Offset(x, size.height - 3.dp.toPx()),
                                strokeWidth = 1.4.dp.toPx(),
                            )
                        }
                        .padding(start = 12.dp),
                )

                is MdBlock.Code -> Box(
                    Modifier
                        .fillMaxWidth()
                        .background(Color(0x0D3B3936), RoundedCornerShape(3.dp))
                        .padding(horizontal = 9.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = block.text,
                        color = color.copy(alpha = 0.88f),
                        fontSize = base * 0.9f,
                        lineHeight = line * 0.94f,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                    )
                }

                MdBlock.Rule -> Box(Modifier.fillMaxWidth().height(1.dp), Alignment.Center) {
                    Box(
                        Modifier
                            .width(34.dp)
                            .height(1.dp)
                            .background(soft.copy(alpha = 0.5f)),
                    )
                }
            }
            if (index < blocks.lastIndex) {
                Spacer(Modifier.height(gapBetween(block, blocks[index + 1], base)))
            }
        }
    }
}

/** 块与块之间的气口：标题留得多，列表项之间收紧，其余按正文的 0.72 倍。 */
private fun gapBetween(prev: MdBlock, next: MdBlock, base: TextUnit): Dp = when {
    next is MdBlock.Heading && next.level == 1 -> 19.dp
    next is MdBlock.Heading -> 16.dp
    prev is MdBlock.Heading -> 9.dp
    prev is MdBlock.Item && next is MdBlock.Item ->
        // 同一个列表里紧凑；从无序换到有序是另起一组，得断开。
        if (prev.ordered == next.ordered) 3.5.dp else 9.dp
    prev is MdBlock.Rule || next is MdBlock.Rule -> 13.dp
    prev is MdBlock.Code || next is MdBlock.Code -> 11.dp
    else -> (base.value * 0.72f).dp
}

private fun itemMarker(item: MdBlock.Item): String = when {
    item.checked == true -> "✓"
    item.checked == false -> "□"
    item.ordered -> "${item.number}."
    item.level == 0 -> "·"
    item.level == 1 -> "◦"
    else -> "▪"
}

/** 行内样式转成 AnnotatedString；链接只认 http(s)，其余原样留着。 */
private fun inline(
    text: String,
    color: Color,
    accent: Color,
    base: TextUnit,
    bold: Boolean = false,
): AnnotatedString {
    val spans = DiaryMd.spans(text)
    return buildAnnotatedString {
        spans.forEach { span ->
            val style = SpanStyle(
                color = if (span.link != null) accent else color,
                fontFamily = if (span.code) FontFamily.Monospace else FontFamily.Serif,
                fontWeight = if (span.bold || bold) FontWeight.SemiBold else FontWeight.Normal,
                fontStyle = if (span.italic) FontStyle.Italic else FontStyle.Normal,
                fontSize = if (span.code) base * 0.92f else TextUnit.Unspecified,
                background = if (span.code) Color(0x0F3B3936) else Color.Unspecified,
                textDecoration = when {
                    span.link != null -> TextDecoration.Underline
                    span.strike -> TextDecoration.LineThrough
                    else -> null
                },
            )
            if (span.link != null) {
                withLink(LinkAnnotation.Url(span.link)) {
                    withStyle(style) { append(span.text) }
                }
            } else {
                withStyle(style) { append(span.text) }
            }
        }
    }
}
