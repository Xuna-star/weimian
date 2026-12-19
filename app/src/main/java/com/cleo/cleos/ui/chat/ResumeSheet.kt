package com.cleo.cleos.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette

/**
 * What sending `/resume` can do, asked before anything goes out: start a new window, or enter one
 * in this conversation. The gateway carries the material picked on Serein's 换窗 page either way.
 */
@Composable
internal fun ResumeSheet(
    draft: ChatViewModel.ResumeDraft,
    onPick: (newWindow: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalGlassPalette.current
    Dialog(onDismissRequest = onDismiss) {
        GlassSurface(
            Modifier.fillMaxWidth(),
            style = palette.card,
            shape = GlassShape.Rounded(24.dp),
            contentPadding = PaddingValues(18.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("换窗", color = palette.content, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Text(
                    "Serein 会把你在换窗页选好的资料带进来：窗影、最近的 Event 和 Scene。",
                    color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 18.sp,
                )
                if (!draft.onGateway) {
                    Box(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.content.copy(alpha = 0.06f))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Text(
                            "当前聊天地址和记忆库不是同一个域名，这条命令大概不会生效。模型地址要填成网关，形如 https://你的域名/v1。",
                            color = palette.contentSecondary, fontSize = 11.sp, lineHeight = 16.sp,
                        )
                    }
                }
                if (draft.line.words.isNotEmpty()) {
                    Text(
                        "换过去先说的第一句：${draft.line.words}",
                        color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 18.sp,
                    )
                }
                Pick(
                    title = "开一个新窗",
                    line = "这个对话留在原处，新窗从这里接上记忆",
                    plus = true,
                    onClick = { onPick(true) },
                )
                Pick(
                    title = "就在这窗接上",
                    line = "上下文继续累加，旧消息也一起发给 TA",
                    plus = false,
                    onClick = { onPick(false) },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) {
                        Text("取消", color = palette.contentSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun Pick(title: String, line: String, plus: Boolean, onClick: () -> Unit) {
    val palette = LocalGlassPalette.current
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.content.copy(alpha = 0.05f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(30.dp).clip(RoundedCornerShape(10.dp))
                .background(palette.accentContent.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (plus) Icons.Rounded.Add else Icons.Rounded.ArrowForward,
                contentDescription = null,
                tint = palette.accentContent,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = palette.content, fontSize = 14.sp)
            Spacer(Modifier.height(2.dp))
            Text(line, color = palette.contentSecondary, fontSize = 11.sp, lineHeight = 16.sp)
        }
    }
}
