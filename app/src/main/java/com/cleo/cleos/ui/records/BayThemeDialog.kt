package com.cleo.cleos.ui.records

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cleo.cleos.glass.GlassButton
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.glass.LocalWallpaperBackdrop
import com.cleo.cleos.ui.theme.SereinUiThemes
import androidx.compose.material3.LocalContentColor

/** Native glass picker for the bay window: eight complete scene sets, no web dialog. */
@Composable
internal fun BayThemeDialog(current: Int, onDismiss: () -> Unit, onChoose: (Int) -> Unit, dream: Boolean = false, mood: Boolean = false, star: Boolean = false) {
    val p = LocalGlassPalette.current
    val wallpaper = LocalWallpaperBackdrop.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        CompositionLocalProvider(LocalContentColor provides p.content) {
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.20f))
                    .clickable(interactionSource = null, indication = null) { onDismiss() }
                    .systemBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                GlassSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 420.dp)
                        .heightIn(max = maxHeight)
                        .shadow(16.dp, RoundedCornerShape(26.dp), clip = false)
                        .pointerInput(Unit) { detectTapGestures { } },
                    style = p.card,
                    shape = GlassShape.Rounded(26.dp),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 18.dp, bottom = 14.dp),
                ) {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                        Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(if (star) "细雨 · 记忆·星" else if (mood) "细雨 · 心绪" else if (dream) "细雨 · 梦境" else "细雨 · 窗景", color = p.content, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
                                Spacer(Modifier.height(2.dp))
                                Text(if (star) "八套星穹 · 星云、星座与天文台陈设" else if (mood) "八套花房 · 花藤、瓶中物与窗外雨景" else if (dream) "八套梦境 · 帷幔、星轨、月光与初雨原版" else "八套窗景，各自完整的帘幔、玻璃与远景", color = p.contentSecondary, fontSize = 11.5.sp)
                            }
                            GlassButton(
                                onClick = onDismiss,
                                backdrop = wallpaper,
                                style = p.bar,
                                contentColor = p.content,
                                shape = GlassShape.Capsule,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            ) { Text("关闭", fontSize = 12.5.sp) }
                        }
                        Spacer(Modifier.height(12.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            SereinUiThemes.all.forEachIndexed { i, colors ->
                                val selected = i == current
                                GlassButton(
                                    onClick = { onChoose(i) },
                                    backdrop = wallpaper,
                                    modifier = Modifier.fillMaxWidth(),
                                    style = if (selected) p.topBarTitle else p.topBar,
                                    contentColor = if (selected) p.accentContent else p.content,
                                    shape = GlassShape.Rounded(15.dp),
                                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 11.dp),
                                ) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(16.dp).background(colors.velvet, CircleShape))
                                        Spacer(Modifier.width(9.dp))
                                        Text(colors.name, fontSize = 13.sp, maxLines = 1)
                                        Spacer(Modifier.weight(1f))
                                        if (selected) {
                                            Icon(Icons.Rounded.Check, contentDescription = "当前主题", tint = p.accentContent, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (star) "仅本次观星生效，不会更改记忆或全局主题" else if (mood) "切换主题不会更改心绪记录" else if (dream) "切换主题不会更改梦境记录" else "翻看真实窗影不会改掉这里选好的主题",
                            color = p.contentSecondary,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}
