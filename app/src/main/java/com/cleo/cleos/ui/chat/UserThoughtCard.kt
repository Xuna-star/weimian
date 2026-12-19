package com.cleo.cleos.ui.chat

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.data.UserThought
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.ThinkingHeartbeat

/**
 * The person's own thinking, folded above their message — the same shape as the TA's activity
 * card, so a turn reads the same from either side. It sits above the bubble because it was
 * written before the words were sent: the thoughts come first, then what was said.
 *
 * Only shown on the person's own messages, and only when they wrote something.
 */
@Composable
internal fun UserThoughtCard(thought: UserThought, maxWidth: Dp, modifier: Modifier = Modifier) {
    val palette = LocalGlassPalette.current
    val body = remember(thought) { thought.think.trim() }
    if (body.isEmpty()) return
    var open by rememberSaveable(thought) { mutableStateOf(false) }
    val angle by animateFloatAsState(
        if (open) 180f else 0f,
        spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
        label = "thought-chevron",
    )
    GlassSurface(
        modifier.widthIn(max = maxWidth),
        style = palette.card,
        shape = GlassShape.Rounded(16.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 3.dp),
    ) {
        Column(Modifier.animateContentSize(spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow))) {
            Row(
                Modifier
                    .then(if (open) Modifier.fillMaxWidth() else Modifier)
                    .widthIn(min = 28.dp).heightIn(min = 22.dp)
                    .semantics {
                        contentDescription = "想了想"
                        stateDescription = if (open) "已展开" else "已收起"
                    }
                    .clickable(role = Role.Button, onClickLabel = if (open) "收起" else "展开") {
                        open = !open
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThinkingHeartbeat(false, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("想了想", color = palette.contentSecondary, fontSize = 13.sp)
                Spacer(Modifier.width(4.dp))
                Icon(
                    Icons.Rounded.ExpandMore, contentDescription = null,
                    tint = palette.contentSecondary,
                    modifier = Modifier.size(14.dp).graphicsLayer { rotationZ = angle },
                )
            }
            if (open) {
                Spacer(Modifier.height(4.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(palette.content.copy(alpha = 0.08f)))
                SelectionContainer {
                    Text(
                        body,
                        color = palette.contentSecondary,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            }
        }
    }
}
