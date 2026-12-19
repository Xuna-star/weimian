package com.cleo.cleos.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.glass.Backdrop
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.GlassFloatingPanel

/**
 * The models this TA can answer with, opened from the line under its name in the chat.
 * Same glass panel and anchor as the 人物菜单, so it stays inside the chat and samples it.
 */
@Composable
internal fun ModelSwitcher(
    visible: Boolean,
    anchor: Rect,
    backdrop: Backdrop,
    models: List<String>,
    current: String,
    loading: Boolean,
    note: String?,
    modifier: Modifier = Modifier,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
    onReload: () -> Unit,
) {
    val palette = LocalGlassPalette.current
    GlassFloatingPanel(
        visible, backdrop, "模型菜单", onDismiss, modifier, anchor,
        width = 248.dp, maxPanelHeight = 392.dp,
    ) {
        val rowShape = RoundedCornerShape(18.dp)
        Column {
            when {
                loading -> Text(
                    "正在读取模型…",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
                    color = palette.contentSecondary,
                    fontSize = 13.sp,
                )
                models.isEmpty() -> Text(
                    note ?: "这家服务没有给出模型列表。",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
                    color = palette.contentSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
                else -> LazyColumn(
                    Modifier.weight(1f, fill = false).selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(models, key = { it }) { id ->
                        val selected = id == current
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(rowShape)
                                .then(if (selected) Modifier.background(palette.accentContent.copy(alpha = 0.13f)) else Modifier)
                                .selectable(selected = selected, enabled = visible, role = Role.RadioButton, onClick = { onPick(id) })
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                id,
                                modifier = Modifier.weight(1f),
                                color = if (selected) palette.accentContent else palette.content,
                                fontSize = 14.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            if (selected) Icon(Icons.Rounded.Check, null, Modifier.size(17.dp), tint = palette.accentContent)
                        }
                    }
                }
            }
            HorizontalDivider(
                Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                color = palette.content.copy(alpha = 0.12f),
            )
            Row(
                Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(rowShape)
                    .clickable(enabled = visible, role = Role.Button, onClick = onReload)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp), tint = palette.accentContent)
                }
                Text("重新读取列表", color = palette.content, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
