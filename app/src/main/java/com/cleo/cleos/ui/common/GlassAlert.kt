package com.cleo.cleos.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette

/**
 * The app's [androidx.compose.material3.AlertDialog], drawn as a piece of glass.
 *
 * Every page used to show the platform's white card here, which lands on the wallpaper like a
 * sticker. The signature is deliberately the same as Material's, so a page only has to import
 * this one instead of the M3 one and its dialogs become glass without being rewritten.
 *
 * The window takes the whole screen and lets insets through: the keyboard is then measured
 * here and the card lifts by exactly its height, which a fitted window never does.
 */
@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    shape: Shape = RoundedCornerShape(26.dp),
    containerColor: Color = Color.Transparent,
    iconContentColor: Color = Color.Unspecified,
    titleContentColor: Color = Color.Unspecified,
    textContentColor: Color = Color.Unspecified,
    tonalElevation: Dp = 0.dp,
    properties: DialogProperties = DialogProperties(),
) {
    val p = LocalGlassPalette.current
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .imePadding()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 28.dp, vertical = 26.dp),
            contentAlignment = Alignment.Center,
        ) {
            GlassSurface(
                modifier = modifier.fillMaxWidth().widthIn(max = 440.dp).heightIn(max = maxHeight),
                // The heavier grade: body text sits right on the refracted wallpaper and goes
                // soft on the lighter glass, and its edges bend less at this size.
                style = p.notice,
                shape = GlassShape.Rounded(26.dp),
                contentPadding = PaddingValues(20.dp),
            ) {
                // The body scrolls inside the card and the buttons stay where they are: a long
                // call transcript used to push 「删除」 off the bottom of the screen. When the
                // keyboard comes up the card is remeasured against the smaller space, so the
                // same thing keeps the buttons reachable.
                Column {
                    Column(
                        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (icon != null) {
                            CompositionLocalProvider(
                                LocalContentColor provides if (iconContentColor == Color.Unspecified) p.accentContent else iconContentColor,
                            ) { icon() }
                        }
                        if (title != null) {
                            CompositionLocalProvider(
                                LocalContentColor provides if (titleContentColor == Color.Unspecified) p.content else titleContentColor,
                            ) {
                                ProvideTextStyle(LocalTextStyle.current.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold)) {
                                    title()
                                }
                            }
                        }
                        if (text != null) {
                            CompositionLocalProvider(
                                LocalContentColor provides if (textContentColor == Color.Unspecified) p.contentSecondary else textContentColor,
                            ) {
                                ProvideTextStyle(LocalTextStyle.current.copy(fontSize = 14.sp, lineHeight = 21.sp)) {
                                    text()
                                }
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        dismissButton?.invoke()
                        confirmButton()
                    }
                }
            }
        }
    }
}
