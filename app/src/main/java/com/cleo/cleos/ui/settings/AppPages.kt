package com.cleo.cleos.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.BugReport
import com.cleo.cleos.ui.common.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.CrashLog
import com.cleo.cleos.R
import com.cleo.cleos.Releases
import com.cleo.cleos.ai.Voice
import com.cleo.cleos.data.GlassMode
import com.cleo.cleos.data.PatRecord
import com.cleo.cleos.data.Pats
import com.cleo.cleos.data.SplitMode
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.chat.ChatType
import com.cleo.cleos.ui.chat.PatDialog
import com.cleo.cleos.ui.common.Avatar
import com.cleo.cleos.ui.common.avatarLetter
import com.cleo.cleos.ui.common.SlidingCapsuleTabs
import com.cleo.cleos.ui.common.systemMotionEnabled
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 聊天看起来什么样：字号、间距、排版、用量、思考卡片、头像，以及拍一拍的手感。 */
@Composable
internal fun DisplayPage(vm: SettingsViewModel, onFitFrame: (String, String?, String) -> Unit) {
    val palette = LocalGlassPalette.current
    val settings by vm.settings.collectAsStateWithLifecycle()

    Section("字号") {
        val type = ChatType(settings.chatTextSize)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ChatType.SIZES.forEach { size ->
                val label = when (size) {
                    14 -> "小"
                    15 -> "标准"
                    16 -> "大"
                    else -> "特大"
                }
                Chip("$label $size", selected = settings.chatTextSize == size) { vm.setChatTextSize(size) }
            }
        }
        // What a bubble looks like at that size.
        GlassSurface(
            style = palette.bubble,
            shape = GlassShape.Rounded(20.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text("今天也辛苦啦。晚饭吃了吗？我刚才还在想，要不要提醒你早点睡。", color = palette.content, style = type.body)
        }
    }

    Section("消息间距") { MessageSpacingControls(settings.messageSpacing, vm::setMessageSpacing) }

    Section("分段方式") {
        val mode = settings.splitMode
        SlidingCapsuleTabs(
            labels = SplitMode.entries.map { it.title },
            selectedIndex = mode.ordinal,
            motion = systemMotionEnabled(),
        ) { index -> vm.setSplitMode(SplitMode.entries[index].id) }
        Text(mode.description, color = palette.content, fontSize = 14.sp, lineHeight = 21.sp)
        Text(
            "对所有 TA 的私聊文字生效。标点分段由 App 在回复写完后切分，最多 8 条，不影响语音、通话、群聊和信件。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
    }

    ListCard("消息排版") {
        ExplainedSwitch("公式与基础排版", "显示数学公式、加粗、列表和代码", "默认开启，只改变显示，不改写聊天记录。兼容常见 LaTeX 文字颜色、粗体和三档字号，中文也能显示。回复生成时先显示原文，完成后排版；公式点开可左右查看，长按消息仍可复制原文。不支持的公式保留原样。", settings.messageRichText, vm::setMessageRichText)
        if (settings.messageRichText) {
            ExplainedSwitch("允许文字颜色", "默认关闭，文字跟随当前主题", "开启后显示消息中明确指定的颜色，并调整为适合当前主题的深浅。不执行网页或脚本，不加载远程字体、图片；不改变模型设置或用量。", settings.messageColors, vm::setMessageColors)
        }
    }

    ListCard("用量显示") {
        ExplainedSwitch(
            "显示 Token 与缓存用量",
            "在 TA 的回复下显示用量，点开查看明细",
            "默认关闭，所有 TA 共用。开启后显示接口返回的 Token、缓存命中和思考用量；没有返回的数据不显示。关闭只隐藏用量行和明细，不影响接口计费，不删除已经记录的用量；重新开启后也能查看旧消息的用量。",
            settings.showTokenUsage,
        ) { vm.setShowTokenUsage(it) }
    }

    ListCard("思考卡片") {
        ExplainedSwitch(
            "显示思考卡片",
            "与工具记录一起收起，点开查看思考内容",
            "接口返回的思考内容会与这一轮的工具记录合在小玻璃按钮里，不显示用时，也不会自动展开。材质跟随玻璃实验室的「卡片」。关掉只隐藏思考部分，工具记录仍可查看，不改变模型的深度思考设置。" +
                "想过什么也照旧存在聊天记录里，随时打开这个开关就能重新看到。",
            settings.showThought,
        ) { vm.setShowThought(it) }
    }

    // Moved here from the home page, where they sat among the TA's things.
    ListCard("头像") {
        ExplainedSwitch("聊天里显示头像", "消息旁边放上各自的头像", null, settings.chatAvatars) { vm.setChatAvatars(it) }
        ExplainedSwitch("默认展开语音文字", "关闭时显示紧凑语音条，长按选择“语音转文字”展开；展开或收起都不影响播放", null, settings.expandVoiceText, vm::setExpandVoiceText)
        if (settings.chatAvatars) {
            RowDivider(inset = 0.dp)
            ExplainedSwitch(
                "每条都显示",
                "像微信那样每条消息都带头像",
                "像微信那样每条消息都带头像；关着时，连着的几条只在最后一条旁边放一个。",
                settings.avatarEachMessage,
            ) { vm.setAvatarEachMessage(it) }
        }
        RowDivider(inset = 0.dp)
        ExplainedSwitch(
            "方形头像",
            "聊天和朋友圈里的头像改成圆角方形",
            "改聊天界面里消息旁边的头像（含消息下的表情回应），以及朋友圈里的头像。其他页面、群聊和通话里的头像仍是圆形。",
            settings.avatarSquare,
        ) { vm.setAvatarSquare(it) }
        if (settings.avatarSquare) {
            // What it will look like beside a bubble, moved by the slider right below it.
            val corner = settings.avatarCorner.coerceIn(0, 16)
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Avatar(settings.userAvatar, avatarLetter(vm.userName, "我"), 34.dp, shape = RoundedCornerShape(corner.dp))
                Text("方形头像的圆角，0 是正方的", color = palette.contentSecondary, fontSize = 12.sp)
            }
            SettingSlider(
                value = corner.toFloat(),
                valueRange = 0f..16f,
                step = 1f,
                label = "圆角",
                valueText = { "${it.roundToInt()} dp" },
                onValueChange = { vm.setAvatarCorner(it.roundToInt()) },
            )
        }
        RowDivider(inset = 0.dp)
        // 头像框 (a QQ-style frame around the avatar): one for me, one for each TA, each its own picture.
        val companions by vm.companions.collectAsStateWithLifecycle()
        var frameFor by remember { mutableStateOf<Long?>(null) }
        var framePicking by remember { mutableStateOf(false) }
        // When a new frame is picked, open the calibration page instead of applying a fixed 1.4x fit.
        val framePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            val who = frameFor
            framePicking = false
            if (uri != null && who != null) {
                val saved = { file: String ->
                    val ta = if (who != 0L) companions.find { it.id == who } else null
                    val avatar = if (who == 0L) settings.userAvatar else ta?.avatar
                    val letter = if (who == 0L) avatarLetter(vm.userName, "我")
                                 else ta?.avatarEmoji ?: avatarLetter(ta?.name ?: "", "TA")
                    onFitFrame(file, avatar, letter)
                }
                if (who == 0L) vm.setUserFrame(uri, saved) else vm.setTaFrame(who, uri, saved)
            }
        }
        Text("头像框", color = palette.content, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp))
        Text(
            "自己上传一张图，套在头像外面。只在聊天和朋友圈里显示；透明底（PNG）的图最好看。选好后会进入调整页，可拖动缩放对准头像，每个框各自记住位置。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        val shape = if (settings.avatarSquare) RoundedCornerShape(settings.avatarCorner.dp) else androidx.compose.foundation.shape.CircleShape
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Avatar(settings.userAvatar, avatarLetter(vm.userName, "我"), 34.dp, shape = shape, frame = settings.userAvatarFrame)
            Text(vm.userName.ifBlank { "我" }, color = palette.content, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Chip(if (framePicking && frameFor == 0L) "选图中…" else "换图", selected = false) {
                if (!vm.frameBusy) { frameFor = 0L; framePicking = true; framePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            }
            if (settings.userAvatarFrame != null) Chip("调整", selected = false) {
                onFitFrame(settings.userAvatarFrame!!, settings.userAvatar, avatarLetter(vm.userName, "我"))
            }
            if (settings.userAvatarFrame != null) Chip("移除", selected = false) { vm.clearFrame(null) }
        }
        companions.forEach { ta ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Avatar(ta.avatar, ta.avatarEmoji ?: avatarLetter(ta.name, "TA"), 34.dp, shape = shape,
                    frame = settings.taAvatarFrames[ta.id.toString()])
                Text(ta.name.ifBlank { "TA" }, color = palette.content, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Chip(if (framePicking && frameFor == ta.id) "选图中…" else "换图", selected = false) {
                    if (!vm.frameBusy) { frameFor = ta.id; framePicking = true; framePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                }
                if (settings.taAvatarFrames[ta.id.toString()] != null) Chip("调整", selected = false) {
                    onFitFrame(settings.taAvatarFrames[ta.id.toString()]!!, ta.avatar, ta.avatarEmoji ?: avatarLetter(ta.name, "TA"))
                }
                if (settings.taAvatarFrames[ta.id.toString()] != null) Chip("移除", selected = false) { vm.clearFrame(ta.id) }
            }
        }
        vm.frameError?.let { Text(it, color = palette.error, fontSize = 12.sp) }
    }

    // 拍一拍: a double tap on an avatar says it, and the long press in the chat opens the very
    // same dialog — here as well, since a double tap is not a thing anyone is told to try.
    ListCard("拍一拍") {
        var editing by remember { mutableStateOf(false) }
        val said = Pats.line(PatRecord(Pats.AI, 1, settings.patVerb, settings.patSuffix), vm.aiName)
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("双击头像拍一下", color = palette.content, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(
                    "现在拍出来是「$said」。TA 不会为它单独回话，下次你说话时才知道。",
                    color = palette.contentSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
            Spacer(Modifier.width(8.dp))
            Chip("改一改", selected = false) { editing = true }
        }
        RowDivider(inset = 0.dp)
        ExplainedSwitch("拍的时候震一下", "拍一下时手机跟着轻轻震一下", null, settings.patBuzz) { vm.setPatBuzz(it) }
        if (editing) {
            PatDialog(
                aiName = vm.aiName,
                verb = settings.patVerb,
                suffix = settings.patSuffix,
                buzz = settings.patBuzz,
                onSave = { verb, suffix, buzz ->
                    vm.setPat(verb, suffix, buzz)
                    editing = false
                },
                onDismiss = { editing = false },
            )
        }
    }
}

/** The service a voice message is turned into words by, before the TA reads it. */
@Composable
internal fun VoiceInputPage(vm: SettingsViewModel) {
    val palette = LocalGlassPalette.current
    val hasVoiceKey by vm.hasVoiceKey.collectAsStateWithLifecycle()
    Section("转文字的服务") {
        Text(
            "在聊天里按住输入框右边的话筒说话，松开就发，往上滑再松开是取消。语音先转成文字再给 TA 看，" +
                "所以要接一个转文字的服务，和聊天的模型分开选。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Voice.presets.forEach { p ->
                Chip(p.name, selected = vm.voiceBaseUrl.trimEnd('/') == p.baseUrl) { vm.applyVoicePreset(p) }
            }
        }
        Field("接口地址", vm.voiceBaseUrl, { vm.voiceBaseUrl = it }, keyboardType = KeyboardType.Uri)
        Field("模型", vm.voiceModel, { vm.voiceModel = it })
        SecretKeyField(
            value = vm.voiceKeyInput,
            onValueChange = { vm.voiceKeyInput = it },
            hasSavedKey = hasVoiceKey,
            contextKey = vm.voiceBaseUrl,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (vm.voiceKeyInput.isNotBlank()) Chip("保存 Key", selected = true) { vm.saveVoiceKey() }
            if (vm.voiceBaseUrl.isNotBlank()) Chip(if (vm.voiceTesting) "正在试…" else "试一下", selected = false) { vm.testVoice() }
        }
        Text(
            if (hasVoiceKey) "这个地址的 Key 已经有了。" else "Key 跟着地址存：和哪个 TA 聊天用的是同一个地址，就不用再填。模型名以服务商的说明为准。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        vm.voiceResult?.let { Text(it, color = palette.content, fontSize = 13.sp, lineHeight = 19.sp) }
    }
}

/** The wallpaper, the glass over it, and the colour of the person's own bubbles. */
@Composable
internal fun LookPage(vm: SettingsViewModel, onOpenLab: () -> Unit, onOpenBubbleLab: () -> Unit) {
    val palette = LocalGlassPalette.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val wallpaperPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.setWallpaper(uri)
    }

    Section("壁纸") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip(if (vm.wallpaperBusy) "正在换…" else "换壁纸", selected = false) {
                if (!vm.wallpaperBusy) {
                    wallpaperPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
            }
            if (settings.wallpaper != null) Chip("用回默认", selected = false) { vm.resetWallpaper() }
        }
        vm.wallpaperError?.let { Text(it, color = palette.error, fontSize = 13.sp) }
    }

    Section("玻璃") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("跟随壁纸", selected = settings.glassMode == GlassMode.Auto) { vm.setGlassMode(GlassMode.Auto) }
            Chip("浅色", selected = settings.glassMode == GlassMode.Light) { vm.setGlassMode(GlassMode.Light) }
            Chip("深色", selected = settings.glassMode == GlassMode.Dark) { vm.setGlassMode(GlassMode.Dark) }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .clickable(interactionSource = null, indication = null, onClickLabel = "打开", onClick = onOpenLab),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("玻璃实验室", color = palette.content, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text("拖一块玻璃，看每个参数在做什么", color = palette.contentSecondary, fontSize = 12.sp)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = palette.contentSecondary)
        }
    }

    Section("气泡") {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onOpenBubbleLab), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("气泡实验室", color = palette.content, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                val choices = com.cleo.cleos.ui.chat.BubbleThemes.choices.toMap()
                Text("我：${choices[settings.myBubbleTheme] ?: "默认玻璃"} · TA：${choices[settings.taBubbleThemes[vm.companionId.toString()]] ?: "默认玻璃"}",
                    color = palette.contentSecondary, fontSize = 12.sp)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = palette.contentSecondary)
        }
    }
}

/** Backups out and back in, and memory in from anywhere else. */
@Composable
internal fun DataPage(vm: SettingsViewModel) {
    val palette = LocalGlassPalette.current
    var pendingRestore by remember { mutableStateOf<Uri?>(null) }
    var confirmUndo by remember { mutableStateOf(false) }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.exportBackup(uri)
    }
    val restorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        pendingRestore = uri
    }
    val memoryPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importMemoryFile(uri)
    }
    val deepSeekPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.previewDeepSeek(uri)
    }

    Section("备份") {
        Text(
            "把每个 TA、聊天、日记、信、收藏、待办、专注记录、表情包、图片和语音打包成一个文件。换手机、重装之前先导出一份。API Key 不会导出。未结束的专注会保存为中断记录。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(if (vm.backupBusy) "正在处理…" else "导出备份", selected = false) {
                if (!vm.backupBusy && !vm.memoryBusy && !vm.desktopTransfer.busy) exportPicker.launch("cleos-备份-${java.time.LocalDate.now()}.zip")
            }
            Chip("从备份恢复", selected = false) {
                if (!vm.backupBusy && !vm.memoryBusy && !vm.desktopTransfer.busy) restorePicker.launch(arrayOf("application/zip", "application/octet-stream"))
            }
        }
        if (vm.canUndoRestore) {
            Chip("撤销上次恢复", selected = false) { confirmUndo = true }
        }
    }

    DesktopTransferSection(vm.desktopTransfer,vm.backupBusy || vm.memoryBusy)

    Section("从别的 app 搬过来") {
        Chip("导入 DeepSeek 聊天", selected = false) {
            if (!vm.memoryBusy && !vm.backupBusy && !vm.desktopTransfer.busy) deepSeekPicker.launch(arrayOf("*/*"))
        }
        Text(
            "选一个文件，三样都认：角色卡（PNG 图片卡也认；一张新开一个 TA，文件里几张就开几个，别的东西都归第一个）、" +
                "世界书（进「设定」，聊天时 TA 自己去查）、历史聊天（支持 Operit JSON、Chatbox V3 ZIP 的文字内容，归当前 TA）。" +
                "设定里已经有的条目不会重复进来。普通截图需要先提取文字；可直接导入的 PNG 角色卡要内嵌角色资料。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        // Any type: a file passed along through a chat app often comes back without a JSON type.
        Chip(if (vm.memoryBusy) "正在导入…" else "选个文件", selected = false) {
            if (!vm.memoryBusy && !vm.backupBusy && !vm.desktopTransfer.busy) memoryPicker.launch(arrayOf("*/*"))
        }
        vm.memoryMessage?.let { Text(it, color = palette.content, fontSize = 13.sp, lineHeight = 19.sp) }
    }
    vm.deepSeekPreview?.let { DeepSeekImportDialog(it, vm::closeDeepSeekPreview, vm::importDeepSeek) }

    vm.backupMessage?.let { message ->
        Section(null) { Text(message, color = palette.content, fontSize = 13.sp, lineHeight = 19.sp) }
    }

    pendingRestore?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingRestore = null },
            title = { Text("用这份备份替换现在的内容？") },
            text = {
                Text("现在的 TA、聊天、日记、信、收藏和待办会被备份里的内容替换掉。恢复之前会自动把现在的留一份，恢复完可以撤销。")
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingRestore = null
                    vm.restoreBackup(uri)
                }) { Text("恢复") }
            },
            dismissButton = { TextButton(onClick = { pendingRestore = null }) { Text("取消") } },
        )
    }

    if (confirmUndo) {
        AlertDialog(
            onDismissRequest = { confirmUndo = false },
            title = { Text("撤销上次恢复？") },
            text = { Text("回到恢复之前的 TA、聊天、日记和待办。恢复之后新写的会没有。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmUndo = false
                    vm.undoRestore()
                }) { Text("撤销") }
            },
            dismissButton = { TextButton(onClick = { confirmUndo = false }) { Text("取消") } },
        )
    }
}

/**
 * The WeChat code to pay the developer through. A phone can't scan its own screen, so the code
 * can be kept in the gallery, and picked from there in WeChat's scanner.
 */
@Composable
private fun TipDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var said by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("请开发者喝杯奶茶") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Image(
                    painterResource(R.drawable.tip_qr),
                    contentDescription = "微信收款码",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp),
                )
                Text(
                    said ?: "在这台手机上付的话：先存到相册，再打开微信「扫一扫」，点右上角的相册选这张图。",
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
            }
        },
        confirmButton = { TextButton(onClick = { scope.launch { said = saveTipCode(context) } }) { Text("存到相册") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

/** Copies the code into the gallery, under Pictures/Cleos; what to tell the person comes back. */
// This drawable-nodpi PNG is copied as encoded bytes, without density scaling or re-encoding.
@android.annotation.SuppressLint("ResourceType")
private suspend fun saveTipCode(context: Context): String = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "Cleos-milk-tea.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Cleos")
        // Hidden from the gallery until it is all there.
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = runCatching { resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) }.getOrNull()
        ?: return@withContext "相册没让存。截个图也一样能扫。"
    runCatching {
        resolver.openOutputStream(uri)!!.use { out -> context.resources.openRawResource(R.drawable.tip_qr).use { it.copyTo(out) } }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        "存好了，在相册的「Cleos」里。打开微信「扫一扫」，点右上角的相册选它就行。"
    }.getOrElse {
        runCatching { resolver.delete(uri, null, null) }
        "没存上（${it.message ?: it.javaClass.simpleName}）。截个图也一样能扫。"
    }
}

/**
 * 这个版本是什么，以及它站在谁的肩膀上。
 *
 * 原作自带的发行渠道（蓝奏云更新、请原作者喝奶茶）在这个二次修改版里没有意义，已经去掉；
 * 闪退记录、后台出错与工具诊断搬到了「遇到问题」，这一页只留声明。
 */
@Composable
internal fun AboutPage(onOpenDiagnostics: () -> Unit) {
    val palette = LocalGlassPalette.current
    val context = LocalContext.current
    val appName = stringResource(R.string.app_name)
    val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() }
    var showNotices by remember { mutableStateOf(false) }

    Section("$appName ${version.orEmpty()}") {
        Text(
            "$appName 是基于 Cleos 的二次修改版，不是原作官方发布，也不代表原作者的立场。" +
                "改动集中在对话与上下文的组织、记忆与照片的携带方式、设置页的结构，以及界面外观；" +
                "具体改了什么，以仓库里的提交为准。",
            color = palette.content,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        Text(
            "原作 Cleos 由 jqzhang921-sudo 与贡献者创作，采用 Apache-2.0 开源协议；" +
                "本版本保留原作者的署名与全部第三方许可，自己的改动同样按 Apache-2.0 开放。" +
                "这个版本免费，没有收费版本，也不在任何应用商店上架。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        Text(
            "聊天、日记和待办都只存在这台手机上，API Key 用系统密钥库加密；除了你自己配置的接口，不上传任何内容。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
    }

    Section("遇到问题") {
        Entry(Icons.Rounded.BugReport, "排错记录", "闪退、后台出错、工具诊断") { onOpenDiagnostics() }
    }

    Section("许可与版权") {
        // Credit the data's licence asks for, where the people who get the app can see it.
        Text(
            "语音条「在耳边」用的是 J. M. Arend、A. Neidhardt、C. Pörschmann 发布的 Neumann KU100 近场 HRIR 数据" +
                "（Zenodo，doi:10.5281/zenodo.4297951，CC BY 4.0；只留了三档距离、换了存法），" +
                "做法移植自 binaural-voice（github.com/Saekisui/binaural-voice，MIT）。其余第三方组件的许可全文如下。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        Chip("看许可全文", selected = false) { showNotices = true }
    }

    if (showNotices) {
        // Read from the files that ship with the app, so what is shown is what the licences say, word for word.
        val notices = remember {
            NOTICES.joinToString("\n\n————\n\n") { path ->
                runCatching { context.assets.open(path).use { it.readBytes().decodeToString() } }.getOrDefault("")
            }
        }
        AlertDialog(
            onDismissRequest = { showNotices = false },
            title = { Text("许可与版权") },
            text = {
                Text(
                    notices,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = { TextButton(onClick = { showNotices = false }) { Text("好") } },
        )
    }
}
