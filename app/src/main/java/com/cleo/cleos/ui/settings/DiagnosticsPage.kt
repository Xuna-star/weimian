package com.cleo.cleos.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.CrashLog
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.appContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 出问题时能带走的东西：接口与工具的精简诊断、上次闪退的位置、后台没做成的那件事。
 *
 * 原来这三块挤在「关于」里，把一页声明撑成了排查手册。它们只有出事时才有人看，所以单独一页，
 * 关于页留一行入口。
 */
@Composable
internal fun DiagnosticsPage() {
    val palette = LocalGlassPalette.current
    val context = LocalContext.current
    val c = appContainer()
    val scope = rememberCoroutineScope()

    var diagnosticHint by remember { mutableStateOf<String?>(null) }
    var diagnosticBusy by remember { mutableStateOf(false) }
    fun copyDiagnostic(pinned: Boolean) {
        if (diagnosticBusy) return
        diagnosticBusy = true
        scope.launch {
            try {
                val report = withContext(Dispatchers.IO) { c.toolDiagnostics.report(pinned) }
                if (report == null) {
                    diagnosticHint = if (pinned) "还没有保留的异常。若刚才出现了问题，可以先点「标记刚才的问题」。" else "还没有记录，正常聊一次后再看。"
                } else {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("工具诊断", report))
                    diagnosticHint = "复制好了，发送前可以先看一眼。"
                }
            } finally { diagnosticBusy = false }
        }
    }

    Section("工具诊断") {
        Text(
            "自动在这台手机上保留最近的精简记录，以及首次接口或 MCP 异常。偶发时不用连电脑，在这里复制就行；" +
                "如果没有报错、但 TA 说不能用工具，可以立即标记刚才的问题。",
            color = palette.content, fontSize = 12.sp, lineHeight = 18.sp,
        )
        Text(
            "记录模型名、工具名、数量、错误类别和降级档位；不记录 Key、聊天正文、工具参数或原始响应。" +
                "只占约 192 KB，循环更新，不自动上传，也不进入备份。异常保留到你清除或重新标记。",
            color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 18.sp,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("复制异常记录", selected = false) { copyDiagnostic(true) }
            Chip("复制最近记录", selected = false) { copyDiagnostic(false) }
            Chip("标记刚才的问题", selected = false) {
                if (!diagnosticBusy) {
                    diagnosticBusy = true
                    scope.launch {
                        try {
                            val kept = withContext(Dispatchers.IO) { c.toolDiagnostics.pin(); c.toolDiagnostics.report(true) != null }
                            diagnosticHint = if (kept) "已保留当前现场，可以复制异常记录。" else "还没有记录，正常聊一次后再看。"
                        } finally { diagnosticBusy = false }
                    }
                }
            }
            Chip("清除记录", selected = false) {
                if (!diagnosticBusy) {
                    diagnosticBusy = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { c.toolDiagnostics.clear() }
                            diagnosticHint = "已清除；之后会重新记录并捕获首次异常。"
                        } finally { diagnosticBusy = false }
                    }
                }
            }
        }
        diagnosticHint?.let { Text(it, color = palette.contentSecondary, fontSize = 12.sp) }
    }

    // The last crash, to send to whoever makes the app (CrashLog): there only after one.
    var crash by remember { mutableStateOf(CrashLog.read(context)) }
    var crashHint by remember { mutableStateOf<String?>(null) }
    crash?.let { text ->
        Section("上次闪退") {
            Text(
                "App 上次闪退了（${text.lineSequence().first().substringAfter("，").substringBefore(" 闪退")}）。" +
                    "复制下来发给做 App 的人，就能知道是哪里出的错；里面是出错的位置，不是聊天内容，发之前也可以先看一眼。",
                color = palette.content, fontSize = 12.sp, lineHeight = 18.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("复制闪退记录", selected = false) {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("闪退记录", text))
                    crashHint = "复制好了。"
                }
                Chip("清掉", selected = false) {
                    CrashLog.clear(context)
                    crash = null
                    crashHint = null
                }
            }
            crashHint?.let { Text(it, color = palette.contentSecondary, fontSize = 12.sp) }
        }
    }

    // Something that failed out of sight and was let go of, with the app going on (CrashLog.note).
    var note by remember { mutableStateOf(CrashLog.readNote(context)) }
    var noteHint by remember { mutableStateOf<String?>(null) }
    note?.let { text ->
        Section("后台出错") {
            Text(
                "后台有件事没做成（${text.lineSequence().first().substringAfter("，").substringBefore(" 后台出错")}）：" +
                    "App 没有退出，就是那件事被丢下了。复制下来发给做 App 的人，就能知道是哪里出的错；" +
                    "里面是出错的位置，不是聊天内容，发之前也可以先看一眼。",
                color = palette.content, fontSize = 12.sp, lineHeight = 18.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("复制出错记录", selected = false) {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("出错记录", text))
                    noteHint = "复制好了。"
                }
                Chip("清掉", selected = false) {
                    CrashLog.clearNote(context)
                    note = null
                    noteHint = null
                }
            }
            noteHint?.let { Text(it, color = palette.contentSecondary, fontSize = 12.sp) }
        }
    }

    if (crash == null && note == null) {
        Section("没有出错记录") {
            Text(
                "这台手机上还没有留下闪退或后台出错的记录。真出事时这里会自己出现，不用提前打开什么。",
                color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 18.sp,
            )
        }
    }
}
