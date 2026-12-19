package com.cleo.cleos.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.cleo.cleos.data.LOOKS_MAX
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.appContainer

/**
 * The page behind the 生图设置 entry under the 拍照片和生图 switch: the model that makes
 * pictures, where to ask, and the two faces a picture is locked to. The TA's references are the
 * ones of the TA the settings are open on; another TA is picked at the top of the settings.
 */
@Composable
internal fun ImageGenPage(vm: SettingsViewModel) {
    val palette = LocalGlassPalette.current
    Section("生图") {
        Text("生图开关关着时，这里改了也不生效。", color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 18.sp)
        ImageGenSection(vm)
    }
}

/** What the page is made of; kept whole so the order of its parts is written once. */
@Composable
internal fun ImageGenSection(vm: SettingsViewModel) {
    val palette = LocalGlassPalette.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val tas by vm.companions.collectAsStateWithLifecycle()
    val hasKey by vm.hasImageKey.collectAsStateWithLifecycle()
    val ta = tas.firstOrNull { it.id == vm.companionId }
    // Who the next picked picture is a reference for: null is the person's own face.
    var pickFor by remember { mutableStateOf<Long?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { vm.addLook(it, pickFor) }
    }
    fun pick(taId: Long?) {
        pickFor = taId
        picker.launch("image/*")
    }
    val own = settings.imageBaseUrl.isBlank()

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Field("生图模型", settings.imageModel, { vm.setImageModel(it) })
        Text("要能画图的模型，名字以服务商的说明为准，例如 gpt-image-1、gemini-2.5-flash-image、seedream-4.0。按服务商自己的价格计费。",
            color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 18.sp)
        Field("生图接口地址", settings.imageBaseUrl, { vm.setImageBaseUrl(it) }, keyboardType = KeyboardType.Uri)
        Text("填到 /v1 为止，例如 https://api.example.com/v1；不带 /v1 也会自己再试一次。",
            color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 18.sp)
        if (!own) {
            SecretKeyField(
                value = vm.imageKeyInput,
                onValueChange = { vm.imageKeyInput = it },
                hasSavedKey = hasKey,
                contextKey = settings.imageBaseUrl,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (vm.imageKeyInput.isNotBlank()) Chip("保存 Key", selected = true) { vm.saveImageKey() }
                TestPicture(vm)
            }
        } else {
            TestPicture(vm)
        }
        Text(
            if (own) "地址留空，就在这位 TA 聊天用的接口生图，用它的 Key。"
            else if (hasKey) "这个地址的 Key 已经有了。" else "另填了地址，就要为这个地址另存一个 Key。",
            color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 18.sp,
        )
        vm.imageTestResult?.let { Text(it, color = palette.content, fontSize = 13.sp, lineHeight = 19.sp) }

        Looks(
            "TA 的外貌参考" + (ta?.let { " · ${it.name}" } ?: " · 还没有 TA"),
            "锁住 TA 的脸。" + (if (ta == null) "先在设置顶部选一位 TA。" else "正面、光线均匀、脸部清楚的照片最好，最多 $LOOKS_MAX 张。点缩略图删除。"),
            settings.taLooks[vm.companionId.toString()].orEmpty(),
            busy = vm.lookBusy, canAdd = ta != null,
            onAdd = { pick(vm.companionId.takeIf { it > 0 }) },
            onRemove = { vm.removeLook(it, vm.companionId) },
        )
        Looks(
            "我的外貌参考",
            "锁住你的脸。生成 TA 的照片时不发送，只有生成你的照片或你们的合照时才带上。最多 $LOOKS_MAX 张，点缩略图删除。",
            settings.userLooks,
            busy = vm.lookBusy, canAdd = true,
            onAdd = { pick(null) },
            onRemove = { vm.removeLook(it, null) },
        )
        vm.lookError?.let { Text(it, color = palette.error, fontSize = 12.sp, lineHeight = 18.sp) }
    }
}

@Composable
private fun TestPicture(vm: SettingsViewModel) {
    Chip(if (vm.imageTesting) "正在画…" else "画一张试试", selected = false) { vm.testImageGen() }
}

/** The references of one face, as small pictures; tapping one removes it. */
@Composable
private fun Looks(title: String, hint: String, files: List<String>, busy: Boolean, canAdd: Boolean, onAdd: () -> Unit, onRemove: (String) -> Unit) {
    val palette = LocalGlassPalette.current
    val c = appContainer()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = palette.content, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            files.forEach { file ->
                Box(
                    Modifier.size(64.dp).clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = !busy) { onRemove(file) },
                ) {
                    AsyncImage(
                        model = c.images.file(file), contentDescription = "外貌参考图",
                        contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        Modifier.align(Alignment.TopEnd).padding(4.dp).size(18.dp)
                            .background(palette.error, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { Text("×", color = Color.White, fontSize = 12.sp, lineHeight = 12.sp) }
                }
            }
            if (canAdd && files.size < LOOKS_MAX) {
                TextButton(onClick = onAdd, enabled = !busy) {
                    Text(if (busy) "处理中…" else if (files.isEmpty()) "上传参考图" else "再加一张", color = palette.content)
                }
            }
        }
        Text(hint, color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 18.sp)
    }
}
