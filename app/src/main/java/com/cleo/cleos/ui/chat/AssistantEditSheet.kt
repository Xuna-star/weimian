package com.cleo.cleos.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.cleo.cleos.data.MessageThoughts
import com.cleo.cleos.data.db.MessageEntity
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette

/**
 * Changing what the TA said, or what it thought — for a line it never quite got right. Saving
 * writes the stored turn only: nothing is sent, no new reply is asked for, and the rest of the
 * chat stays as it was.
 */
@Composable
internal fun AssistantEditSheet(
    message: MessageEntity,
    onDismiss: () -> Unit,
    onSave: (text: String, thought: String?, done: (String?) -> Unit) -> Unit,
) {
    val palette = LocalGlassPalette.current
    var text by rememberSaveable(message.id) { mutableStateOf(message.content) }
    var thought by remember(message.id) {
        mutableStateOf(MessageThoughts.decode(message.thought)?.text.orEmpty())
    }
    var saving by remember(message.id) { mutableStateOf(false) }
    var problem by remember(message.id) { mutableStateOf<String?>(null) }
    val scroll = rememberScrollState()

    Dialog(onDismissRequest = { if (!saving) onDismiss() }) {
        GlassSurface(
            Modifier.fillMaxWidth(),
            style = palette.card,
            shape = GlassShape.Rounded(24.dp),
            contentPadding = PaddingValues(18.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("编辑这条回复", color = palette.content, fontSize = 16.sp)
                Text(
                    "只改已经存下来的文字，不会重新请求回答，也不会动后面的聊天。",
                    color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 18.sp,
                )
                EditorBox("正文", text, { text = it.take(MAX_TEXT) }, palette) { "${text.length} / $MAX_TEXT" }
                EditorBox("思考", thought, { thought = it.take(MAX_THOUGHT) }, palette, minHeight = 72) {
                    "${thought.length} / $MAX_THOUGHT"
                }
                problem?.let { Text(it, color = palette.error, fontSize = 12.sp, lineHeight = 18.sp) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss, enabled = !saving) {
                        Text("取消", color = palette.contentSecondary)
                    }
                    TextButton(
                        enabled = !saving && text.isNotBlank(),
                        onClick = {
                            saving = true
                            problem = null
                            onSave(text, thought.trim().ifBlank { null }) { why ->
                                saving = false
                                if (why == null) onDismiss() else problem = why
                            }
                        },
                    ) {
                        Text(if (saving) "正在保存…" else "保存", color = palette.accentContent)
                    }
                }
            }
        }
    }
}

private const val MAX_TEXT = 40_000
private const val MAX_THOUGHT = 40_000

@Composable
private fun EditorBox(
    title: String,
    value: String,
    onChange: (String) -> Unit,
    palette: com.cleo.cleos.glass.GlassPalette,
    minHeight: Int = 120,
    counter: () -> String,
) {
    val scroll = rememberScrollState()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, color = palette.contentSecondary, fontSize = 12.sp)
        Box(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(palette.content.copy(alpha = 0.06f))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            if (value.isEmpty()) {
                Text("（空）", color = palette.contentSecondary.copy(alpha = 0.55f), fontSize = 14.sp)
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                textStyle = TextStyle(color = palette.content, fontSize = 14.sp, lineHeight = 20.sp),
                cursorBrush = SolidColor(palette.accentContent),
                modifier = Modifier.fillMaxWidth().heightIn(min = minHeight.dp).verticalScroll(scroll),
            )
        }
        Text(counter(), color = palette.contentSecondary, fontSize = 11.sp, modifier = Modifier.fillMaxWidth())
    }
}
