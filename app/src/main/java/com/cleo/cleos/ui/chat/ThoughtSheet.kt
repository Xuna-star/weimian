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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.cleo.cleos.data.UserThought
import com.cleo.cleos.data.UserThoughts
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette

/**
 * One box: what the person wants the TA to know about the message they are about to send.
 * Empty sends nothing at all; whatever is typed stays a draft until 带上, and is kept while the
 * sheet is closed and reopened.
 */
@Composable
internal fun ThoughtSheet(
    initial: UserThought,
    onDismiss: () -> Unit,
    onSave: (UserThought) -> Unit,
) {
    val palette = LocalGlassPalette.current
    var draft by rememberSaveable(initial) { mutableStateOf(initial.think) }
    val scroll = rememberScrollState()
    Dialog(onDismissRequest = onDismiss) {
        GlassSurface(
            Modifier.fillMaxWidth(),
            style = palette.card,
            shape = GlassShape.Rounded(24.dp),
            contentPadding = PaddingValues(18.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("想了想", color = palette.content, fontSize = 16.sp)
                Text(
                    "写给你自己看，也写给 TA 看。发出去后 TA 会读到，但不会当成你说的话。空着就什么都不带。",
                    color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 18.sp,
                )
                Box(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.content.copy(alpha = 0.06f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    if (draft.isEmpty()) {
                        Text("比如：加班到十点，有点委屈但不想直接抱怨；其实想让你先问我今天怎么样。",
                            color = palette.contentSecondary.copy(alpha = 0.55f),
                            fontSize = 14.sp, lineHeight = 20.sp)
                    }
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = it.take(UserThoughts.MAX) },
                        textStyle = TextStyle(color = palette.content, fontSize = 14.sp, lineHeight = 20.sp),
                        cursorBrush = SolidColor(palette.accentContent),
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth()
                            .heightIn(min = 96.dp)
                            .verticalScroll(scroll),
                    )
                }
                Text("${draft.length} / ${UserThoughts.MAX}", color = palette.contentSecondary,
                    fontSize = 11.sp, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { draft = "" }) {
                        Text("清空", color = palette.contentSecondary)
                    }
                    TextButton(onClick = onDismiss) {
                        Text("取消", color = palette.contentSecondary)
                    }
                    TextButton(onClick = { onSave(UserThoughts.normalize(UserThought(draft))) }) {
                        Text("带上", color = palette.accentContent)
                    }
                }
            }
        }
    }
}
