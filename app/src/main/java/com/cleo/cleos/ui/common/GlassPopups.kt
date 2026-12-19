package com.cleo.cleos.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cleo.cleos.glass.GlassPalette
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassStyle
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette

/**
 * The card style as a popup menu can use it.
 *
 * A dropdown lives in its own window, and that window is only a few dp bigger than the
 * card (see the padding in [GlassMenu]). Refraction asks for backdrop up to a full reach
 * outside the outline — beyond the window it is clipped away, comes back near-black, and
 * the card ends up framed by a grey band (or, when the channel split is on, a warm line).
 * A menu is small enough that no one misses the bend, so the reach is cut to 1dp: every
 * sample then stays inside the window, and the edge is only tint and specular.
 */
fun popupGlassStyle(p: GlassPalette): GlassStyle =
    p.card.copy(refraction = 1.dp, bevel = 8.dp, dispersion = 0f)

/**
 * A popup menu that is a piece of the app's glass instead of the platform's white card.
 * DropdownMenu still owns the anchoring and dismissal; only its container is made
 * transparent so the glass shows, which is what 朋友圈 does with its own menu.
 */
@Composable
fun GlassMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        containerColor = Color.Transparent,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        GlassSurface(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp).widthIn(min = 148.dp),
            style = popupGlassStyle(LocalGlassPalette.current),
            shape = GlassShape.Rounded(18.dp),
            contentPadding = PaddingValues(vertical = 6.dp),
        ) {
            Column(content = content)
        }
    }
}

/** One line of a [GlassMenu]: a label, tappable across its whole width. */
@Composable
fun GlassMenuRow(
    label: String,
    danger: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val p = LocalGlassPalette.current
    val ink = if (danger) p.error else p.content
    Text(
        label,
        color = ink.copy(alpha = if (enabled) 1f else 0.4f),
        fontSize = 14.sp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
    )
}

/**
 * The same glass as the cards, as a dialog: a title, whatever fields belong to it, and two
 * buttons. Used where a white Material dialog would sit on the wallpaper like a sticker.
 */
@Composable
fun GlassDialog(
    onDismissRequest: () -> Unit,
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    dismissLabel: String? = "取消",
    confirmEnabled: Boolean = true,
    danger: Boolean = false,
    /** A plain paragraph under the title, in the style every glass dialog uses for one. */
    message: String? = null,
    body: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val p = LocalGlassPalette.current
    Dialog(
        onDismissRequest = onDismissRequest,
        // The window takes the whole screen and lets insets through, so the keyboard can be
        // measured here and the card lifted by exactly its height. With the default (a
        // fitted window) the IME is applied by the platform and this card never moves.
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier.fillMaxSize()
                .imePadding()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 30.dp, vertical = 28.dp),
            contentAlignment = Alignment.Center,
        ) {
            GlassSurface(
                modifier = Modifier.fillMaxWidth(),
                // 对话框是浮层，用更实的一档玻璃：文字直接压在壁纸的折射上会发虚，
                // 这一档的不透明度够高，边缘的弯曲也更收敛。
                style = p.notice,
                shape = GlassShape.Rounded(26.dp),
                contentPadding = PaddingValues(20.dp),
            ) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(title, color = p.content, fontSize = 17.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                    if (message != null) {
                        Text(message, color = p.contentSecondary, fontSize = 14.sp, lineHeight = 21.sp)
                    }
                    body?.invoke(this)
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        if (dismissLabel != null) DialogText(dismissLabel, p.contentSecondary) { onDismissRequest() }
                        DialogText(
                            confirmLabel,
                            if (danger) p.error else p.accentContent,
                            enabled = confirmEnabled,
                            onClick = onConfirm,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DialogText(
    label: String,
    color: Color,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Text(
        label,
        color = color.copy(alpha = if (enabled) 1f else 0.38f),
        fontSize = 15.sp,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}
