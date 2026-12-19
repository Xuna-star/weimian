package com.cleo.cleos.ui.records

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.AppContainer
import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.SereinPanel
import com.cleo.cleos.glass.LocalGlassPalette
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

/**
 * 日记页：一个月一本活页本，透明壳直接浮在壁纸上（不画自己的底）。
 *
 * 页序：扉页 → 本月每天一页（没写的留白） → 私人收藏（可塞照片）。
 * 左右拖动翻页；翻到最后一页继续左滑 = 下一本，第一页继续右滑 = 上一本。
 */
@Composable
fun DiaryWall(
    entries: List<SereinPanel.Entry>,
    bottomInset: Dp,
    container: AppContainer,
    settings: AppSettings,
    onOpen: (SereinPanel.Entry) -> Unit,
) {
    val scope = rememberCoroutineScope()

    val months = remember(entries) { monthSpan(entries) }
    var monthIndex by remember(months) { mutableStateOf(0) }
    LaunchedEffect(months) { if (monthIndex >= months.size) monthIndex = 0 }
    val current = months.getOrNull(monthIndex)

    val monthKey = current?.toString()
    val photos = monthKey?.let { settings.diaryPhotos[it] } ?: emptyList()

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(9),
    ) { uris ->
        if (uris.isEmpty() || monthKey == null) return@rememberLauncherForActivityResult
        scope.launch {
            val names = uris.mapNotNull { uri ->
                runCatching { container.images.import(uri, maxEdge = 1600, prefix = "diary-photo-").file }.getOrNull()
            }
            if (names.isNotEmpty()) {
                container.settings.update { s ->
                    val old = s.diaryPhotos[monthKey] ?: emptyList()
                    s.copy(diaryPhotos = s.diaryPhotos + (monthKey to (old + names).distinct()))
                }
            }
        }
    }

    val monthEntries = remember(entries, monthKey) {
        if (monthKey == null) entries else entries.filter { it.date.startsWith(monthKey) }
    }

    Column(Modifier.fillMaxSize().padding(bottom = bottomInset)) {
        // 只有一行月份，没有箭头；换本靠左右滑。
        val p = LocalGlassPalette.current
        Column(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                current?.let { monthEn(it).uppercase() } ?: "DIARY",
                color = p.content,
                fontSize = 17.sp,
                fontWeight = FontWeight.Light,
                fontFamily = FontFamily.Serif,
                letterSpacing = 5.sp,
                textAlign = TextAlign.Center,
            )
            if (current != null) {
                Text(
                    "${current.year} · 收录 ${monthEntries.size} 篇",
                    color = p.contentSecondary,
                    fontSize = 9.sp,
                    letterSpacing = 2.sp,
                )
            }
        }

        if (current != null) {
            DiaryBook(
                month = current,
                entries = monthEntries,
                photos = photos,
                photoFile = { name -> container.images.file(name) },
                onOpen = onOpen,
                onAddPhotos = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                onRemovePhoto = { name ->
                    if (monthKey != null) {
                        scope.launch {
                            container.settings.update { s ->
                                val left = (s.diaryPhotos[monthKey] ?: emptyList()).filterNot { it == name }
                                s.copy(
                                    diaryPhotos = if (left.isEmpty()) s.diaryPhotos - monthKey
                                    else s.diaryPhotos + (monthKey to left),
                                )
                            }
                            container.images.delete(listOf(name))
                        }
                    }
                },
                // months 最新在前：index 越大越早
                onNextMonth = { if (monthIndex > 0) monthIndex-- },
                onPrevMonth = { if (monthIndex < months.size - 1) monthIndex++ },
                modifier = Modifier.weight(1f),
            )

            // 书外面、书的下方：一排小圆点，一本一个月，划到哪亮到哪，点一下换本。
            MonthDots(
                count = months.size,
                index = monthIndex,
                onPick = { monthIndex = it },
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("这个月还没有留下字", color = LocalGlassPalette.current.contentSecondary, fontSize = 12.sp)
            }
        }
    }
}

private fun monthEn(m: YearMonth): String = listOf(
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December",
)[m.monthValue - 1]

/**
 * 书下方那排点：一颗一本。左早右晚，当前这本大一号。
 * 点哪本翻哪本，位置按当前索引实时亮，翻书翻到头也会同步过去。
 */
@Composable
private fun MonthDots(count: Int, index: Int, onPick: (Int) -> Unit) {
    if (count <= 1) return
    val p = LocalGlassPalette.current

    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 8.dp)) {
        // 每个点占的宽度一样，当前那颗只是画得大一点，不会把旁边的挤歪。
        val slot = (maxWidth / count).coerceIn(5.dp, 16.dp)
        val dot = (slot * 0.30f).coerceIn(2.6.dp, 4.6.dp)

        Row(
            Modifier
                .align(Alignment.Center)
                .height(18.dp)
                .pointerInput(count, slot) {
                    detectTapGestures { off ->
                        val col = (off.x / slot.toPx()).toInt().coerceIn(0, count - 1)
                        onPick(count - 1 - col) // 最左边是最早那本
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(count) { col ->
                val target = count - 1 - col
                val on = target == index
                Box(
                    Modifier.width(slot).height(18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(if (on) dot * 1.7f else dot)
                            .background(
                                if (on) p.content.copy(alpha = 0.8f)
                                else p.content.copy(alpha = 0.26f),
                                CircleShape,
                            ),
                    )
                }
            }
        }
    }
}

/** 从最早一篇到最新一篇，连续排月（最多 36 个月），最新在前。 */
private fun monthSpan(entries: List<SereinPanel.Entry>): List<YearMonth> {
    val all = entries.mapNotNull { e ->
        runCatching { YearMonth.from(LocalDate.parse(e.date.take(10))) }.getOrNull()
    }
    if (all.isEmpty()) return emptyList()
    val first = all.min()
    val last = all.max()
    val out = ArrayList<YearMonth>()
    var m = last
    while (m >= first && out.size < 36) {
        out += m
        m = m.minusMonths(1)
    }
    return out
}
