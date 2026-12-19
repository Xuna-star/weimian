package com.cleo.cleos.ui.records

import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cleo.cleos.glass.GlassButton
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.glass.LocalWallpaperBackdrop
import com.cleo.cleos.ui.theme.SereinThemeStore
import com.cleo.cleos.ui.theme.SereinUiThemes
import com.cleo.cleos.ui.theme.glassPalette
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** 一个细雨换景主题：名字与色板样点。 */
internal data class SereinThemeOption(val name: String, val swatch: Color)

/**
 * 换景弹窗：沿用软件自带的磨砂玻璃卡片（GlassSurface + card 样式），
 * 主题列表、当前选中与八音盒都由页面里的 `window.storyThemeState()` 提供，
 * 点选后调用 `window.storyChoose(i)` 让街景、书房、书本和阅读页一起换。
 * 原先网页内的米白卡片已经移除，这里不再依赖任何网页弹窗样式。
 */
@Composable
internal fun SereinThemeDialog(webView: WebView?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var options by remember { mutableStateOf<List<SereinThemeOption>>(emptyList()) }
    var current by remember { mutableStateOf(-1) }
    var original by remember { mutableStateOf(false) }
    var music by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var tries by remember { mutableStateOf(0) }

    fun readState() {
        val wv = webView
        if (wv == null) {
            failed = true
            return
        }
        wv.evaluateJavascript("window.storyThemeState?window.storyThemeState():''") { raw ->
            val json = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull()
            val root = json?.let { runCatching { JSONObject(it) }.getOrNull() }
            if (root == null) {
                failed = true
                return@evaluateJavascript
            }
            failed = false
            current = root.optInt("current", -1)
            original = root.optBoolean("original", current == 7)
            music = root.optBoolean("music", false)
            val arr: JSONArray = root.optJSONArray("themes") ?: JSONArray()
            options = buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    add(SereinThemeOption(item.optString("name"), swatchColor(item.optString("sample"))))
                }
            }
        }
    }

    LaunchedEffect(webView) { readState() }
    // 街景模型还在解析时页面脚本尚未注册接口，稍等再读；最多重试十次。
    LaunchedEffect(options.isEmpty(), failed, tries) {
        if (options.isEmpty() && tries < 10) {
            delay(350)
            tries++
            readState()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        CompositionLocalProvider(LocalContentColor provides LocalGlassPalette.current.content) {
        val p = LocalGlassPalette.current
        val wallpaper = LocalWallpaperBackdrop.current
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
                    Row(
                        Modifier.fillMaxWidth().padding(start = 6.dp, end = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "细雨 · 换景",
                                color = p.content,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.sp,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text("外景、书房和书页一起换", color = p.contentSecondary, fontSize = 11.5.sp)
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
                    if (options.isEmpty()) {
                        Text(
                            if (failed && tries >= 10) "没能读到主题列表，请返回后再试" else "正在读取主题…",
                            color = p.contentSecondary,
                            fontSize = 12.5.sp,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 18.dp),
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (current in 0..6) {
                                GlassButton(onClick = {
                                    webView?.evaluateJavascript("window.storyModel?.(${!original})", null)
                                    onDismiss()
                                }, backdrop = wallpaper, style = p.topBar, modifier = Modifier.fillMaxWidth()) {
                                    Text(if (original) "切回主题建模 · 保留配色" else "切换原版建模 · 保留配色")
                                }
                            }
                            options.forEachIndexed { i, option ->
                                ThemeOptionRow(option, selected = i == current) {
                                    // 等模型加载成功后由桥接统一提交。
                                    webView?.evaluateJavascript("window.storyChoose?.($i)", null)
                                    onDismiss()
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        GlassButton(
                            onClick = {
                                webView?.evaluateJavascript("window.storyMusic?.()") { result ->
                                    music = result == "true"
                                }
                            },
                            backdrop = wallpaper,
                            modifier = Modifier.fillMaxWidth(),
                            style = p.chrome,
                            contentColor = p.content,
                            shape = GlassShape.Rounded(15.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 11.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("八音盒", fontSize = 13.sp)
                                Spacer(Modifier.weight(1f))
                                Text(
                                    if (music) "关闭" else "开启",
                                    color = if (music) p.accentContent else p.contentSecondary,
                                    fontSize = 12.5.sp,
                                    fontWeight = if (music) FontWeight.Medium else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun ThemeOptionRow(option: SereinThemeOption, selected: Boolean, onClick: () -> Unit) {
    val p = LocalGlassPalette.current
    val tint = if (selected) p.accentContent else p.content
    GlassButton(
        onClick = onClick,
        backdrop = LocalWallpaperBackdrop.current,
        modifier = Modifier.fillMaxWidth(),
        style = if (selected) p.topBarTitle else p.topBar,
        contentColor = tint,
        shape = GlassShape.Rounded(15.dp),
        contentPadding = PaddingValues(horizontal = 13.dp, vertical = 11.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(15.dp)
                    .shadow(1.dp, CircleShape, clip = false)
                    .clip(CircleShape)
                    .background(option.swatch)
                    .border(1.dp, Color.White.copy(alpha = 0.72f), CircleShape),
            )
            Spacer(Modifier.width(11.dp))
            Text(
                option.name,
                color = tint,
                fontSize = 13.5.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                Icon(
                    Icons.Rounded.Check,
                    contentDescription = "当前主题",
                    tint = tint,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

private fun swatchColor(value: String): Color =
    runCatching { Color(android.graphics.Color.parseColor(value)) }.getOrDefault(Color(0xFFC9A26B))
