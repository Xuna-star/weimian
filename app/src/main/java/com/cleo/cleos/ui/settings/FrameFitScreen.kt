package com.cleo.cleos.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.cleo.cleos.data.AvatarFrameFit
import kotlin.math.roundToInt
import com.cleo.cleos.glass.GlassIconButton
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.GlassPage
import com.cleo.cleos.ui.common.GlassTopBar
import com.cleo.cleos.ui.common.TopBarHeight
import com.cleo.cleos.ui.common.appContainer
import com.cleo.cleos.ui.common.avatarLetter

/**
 * 头像框校准页：中央一个大头像，头像框叠在上面。拖动框、用滑块缩放，直到对准，
 * 点“保存”把这套 [AvatarFrameFit] 写进设置；返回则丢弃。
 *
 * [frameFile] 是 ImageStore 里的头像框文件名；[avatarFile]/[letter] 用来画底下的头像；
 * [shape] 决定头像是圆还是圆角方块，和它在应用里真正显示时一致。
 */
@Composable
fun FrameFitScreen(
    frameFile: String,
    avatarFile: String?,
    letter: String,
    square: Boolean,
    corner: Int,
    initial: AvatarFrameFit,
    onSave: (AvatarFrameFit) -> Unit,
    onBack: () -> Unit,
) {
    val c = appContainer()
    val palette = LocalGlassPalette.current
    val density = LocalDensity.current
    val avatarSize: Dp = 260.dp
    val avatarPx = with(density) { avatarSize.toPx() }

    var scale by remember { mutableStateOf(initial.scale) }
    var offsetX by remember { mutableStateOf(initial.offsetX) }
    var offsetY by remember { mutableStateOf(initial.offsetY) }

    BackHandler { onBack() }

    val shape = if (square) RoundedCornerShape(corner.dp) else CircleShape

    GlassPage(
        overlay = { backdrop ->
            GlassTopBar(
                title = "调整头像框",
                subtitle = "拖动头像框对准，或缩放后点保存",
                backdrop = backdrop,
                leading = { GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "返回", onBack, backdrop) },
            )
        },
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(top = TopBarHeight + 12.dp, bottom = 28.dp)
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "把头像框拖到合适位置，用下面的滑块调整大小。框会按这套参数在所有地方显示。",
                color = palette.contentSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )

            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                // Touch target for dragging lives on the frame itself; the avatar underneath is just a preview.
                Box(contentAlignment = Alignment.Center) {
                    Box(
                        Modifier
                            .size(avatarSize)
                            .clip(shape)
                            .background(palette.accent)
                            .border(avatarSize * 0.02f, Color.White.copy(alpha = 0.25f), shape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (avatarFile != null) {
                            AsyncImage(
                                model = c.images.file(avatarFile),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            val s = if (letter.codePointCount(0, letter.length) > 1) 0.3f else 0.4f
                            Text(letter, color = Color.White, fontSize = (avatarSize.value * s).sp)
                        }
                    }
                    AsyncImage(
                        model = c.images.file(frameFile),
                        contentDescription = "头像框，可拖动",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .requiredSize(avatarSize * scale)
                            .offset(x = avatarSize * offsetX, y = avatarSize * offsetY)
                            .pointerInput(Unit) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    offsetX = (offsetX + dragAmount.x / avatarPx).coerceIn(-2f, 2f)
                                    offsetY = (offsetY + dragAmount.y / avatarPx).coerceIn(-2f, 2f)
                                }
                            },
                    )
                }
            }

            Text(AvatarFrameFit(scale, offsetX, offsetY).describe(), color = palette.content, fontSize = 13.sp)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("缩放", color = palette.contentSecondary, fontSize = 13.sp)
                SettingSlider(
                    value = scale,
                    valueRange = AvatarFrameFit.MIN_SCALE..AvatarFrameFit.MAX_SCALE,
                    valueText = { "${(it * 100).roundToInt()}%" },
                    onValueChange = { scale = it.coerceIn(AvatarFrameFit.MIN_SCALE, AvatarFrameFit.MAX_SCALE) },
                    onLiveChange = { scale = it.coerceIn(AvatarFrameFit.MIN_SCALE, AvatarFrameFit.MAX_SCALE) },
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Chip("复位", selected = false) {
                    scale = AvatarFrameFit.DEFAULT_SCALE
                    offsetX = 0f
                    offsetY = 0f
                }
                Chip("取消", selected = false, onClick = onBack)
                Chip("保存", selected = true) {
                    onSave(AvatarFrameFit(scale, offsetX, offsetY).normalized())
                }
            }
        }
    }
}
