package com.cleo.cleos.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.cleo.cleos.ai.GroupMessageDeletion
import com.cleo.cleos.glass.*

@Composable
internal fun GroupMessageDeleteDialog(plan: GroupMessageDeletion, busy: Boolean, enabled: Boolean,
    problem: String?, onDismiss: () -> Unit, onDelete: () -> Unit) {
    val palette = LocalGlassPalette.current
    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        GlassSurface(Modifier.fillMaxWidth(), style = palette.card, contentPadding = PaddingValues(22.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(if (plan.wholeRound) "删除这一轮？" else "删除这条？", color = palette.content,
                    fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                problem?.let { Text(it, color = palette.error, fontSize = 12.sp) }
                Row(Modifier.align(Alignment.End)) {
                    TextButton(onDismiss, enabled = !busy) { Text("取消", color = palette.content) }
                    TextButton(onDelete, enabled = !busy && enabled) {
                        Text(if (busy) "正在删除…" else "删除", color = palette.error)
                    }
                }
            }
        }
    }
}
