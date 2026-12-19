package com.cleo.cleos.ui.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.data.ResumeLine
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette

/**
 * A `/resume` in the chat, drawn as what it did: the window change. What was typed after the
 * command is the first thing said in the new window, so it is shown under the title as it was.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ResumeCard(
    line: ResumeLine,
    modifier: Modifier = Modifier,
    onLongClick: () -> Unit = {},
) {
    val palette = LocalGlassPalette.current
    GlassSurface(
        modifier.combinedClickable(
            interactionSource = null,
            indication = null,
            onClick = {},
            onLongClick = onLongClick,
        ),
        style = palette.card,
        shape = GlassShape.Rounded(14.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(26.dp).clip(RoundedCornerShape(9.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Refresh, contentDescription = null,
                    tint = palette.accentContent, modifier = Modifier.size(17.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text("换窗", color = palette.content, fontSize = 13.sp)
                Text(
                    line.words.ifEmpty { "接上上一窗的记忆" },
                    color = palette.contentSecondary, fontSize = 11.sp, lineHeight = 16.sp,
                )
            }
        }
    }
}
