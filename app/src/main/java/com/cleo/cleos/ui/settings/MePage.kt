package com.cleo.cleos.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.data.MeProfile
import com.cleo.cleos.data.MeStage
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.Avatar
import com.cleo.cleos.ui.common.avatarLetter
import com.cleo.cleos.ui.home.AvatarCropDialog

/**
 * 我的资料: the person's own face and facts, as the TA is told them.
 *
 * A page of its own rather than a card on the TA's page, because it is not about the TA: it is
 * shared by every TA, and it is the one place in the app that answers "who is on the other end".
 * What is written here goes into the system prompt beside the name ([MeProfile.said]), which is
 * why the fields are facts rather than a diary — the 关于我 box is the only long one.
 */
@Composable
internal fun MePage(vm: SettingsViewModel) {
    val palette = LocalGlassPalette.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val me = vm.me
    var cropping by remember { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) cropping = uri
    }

    Section("头像") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(settings.userAvatar, avatarLetter(vm.userName, "我"), 64.dp)
            Spacer(Modifier.width(16.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Chip(if (settings.userAvatar != null) "换一张" else "选一张", selected = false) {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
                if (settings.userAvatar != null) {
                    Chip("用回首字", selected = false) { vm.clearMyAvatar() }
                }
            }
        }
        Text(
            "你的气泡边上、主页和动态里都是这张脸。每个 TA 也可以单独换自己那份。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
    }

    Section("我是谁") {
        Field("名字", vm.userName, { vm.userName = it })
        OutlinedTextField(
            shape = SettingsFieldShape,
            value = me.nickname,
            onValueChange = { if (it.length <= MeProfile.NICKNAME_MAX) vm.me = me.copy(nickname = it) },
            label = { Text("TA 怎么叫你") },
            placeholder = { Text("可以留空") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            DayNumber("月", me.birthMonth) { vm.me = me.copy(birthMonth = it) }
            DayNumber("日", me.birthDay) { vm.me = me.copy(birthDay = it) }
            val day = me.birthday()
            val half = me.birthMonth > 0 || me.birthDay > 0
            Text(
                when {
                    day != null -> "生日是 $day"
                    half -> "这个日子不存在，看看月日写对了没"
                    else -> "生日可以只填月日"
                },
                color = if (day == null && half) palette.error else palette.contentSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.weight(1f),
            )
        }
        Field("住在哪座城市", me.city, { if (it.length <= MeProfile.CITY_MAX) vm.me = me.copy(city = it) })
    }

    Section("现在") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MeStage.ALL.forEach { id ->
                Chip(MeStage.label(id).orEmpty(), selected = me.stage == id) {
                    vm.me = me.copy(stage = if (me.stage == id) "" else id)
                }
            }
        }
        Text(
            "点一下选中，再点一下取消。不选也没什么，只是 TA 不会知道你现在是在上学还是在上班。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
    }

    Section("关于我") {
        OutlinedTextField(
            shape = SettingsFieldShape,
            value = me.about,
            onValueChange = { if (it.length <= MeProfile.ABOUT_MAX) vm.me = me.copy(about = it) },
            placeholder = { Text("喜欢什么、受不了什么、最近在忙什么。写你想让它知道的，不用写得很正式。") },
            minLines = 4,
            maxLines = 10,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "这些会和你的名字一起写进 TA 的设定，每轮都看得到。",
                color = palette.contentSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                "${me.about.length} / ${MeProfile.ABOUT_MAX}",
                color = if (me.about.length >= MeProfile.ABOUT_MAX) palette.error else palette.contentSecondary,
                fontSize = 12.sp,
                textAlign = TextAlign.End,
            )
        }
    }

    cropping?.let { uri ->
        AvatarCropDialog(
            uri = uri,
            onDismiss = { cropping = null },
            onCropped = { picture ->
                cropping = null
                vm.setMyAvatar(picture)
            },
        )
    }
}

/**
 * One half of a birthday. Two boxes rather than one free-text field: "3-14", "3.14" and
 * "三月十四" all mean the same day to a person and three different strings to storage.
 */
@Composable
private fun DayNumber(label: String, value: Int, onChange: (Int) -> Unit) {
    OutlinedTextField(
        shape = SettingsFieldShape,
        value = if (value == 0) "" else value.toString(),
        onValueChange = { text ->
            val digits = text.filter { it.isDigit() }.take(2)
            onChange(digits.toIntOrNull() ?: 0)
        },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.width(78.dp),
    )
}
