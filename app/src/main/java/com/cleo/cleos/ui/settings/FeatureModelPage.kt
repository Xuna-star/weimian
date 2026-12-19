package com.cleo.cleos.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import com.cleo.cleos.data.FEATURE_MODEL_MAX
import com.cleo.cleos.glass.LocalGlassPalette

/**
 * 功能模型：不陪伴聊天、只在旁边干活的那些请求用哪个模型。
 *
 * 折叠前情提要要把整段对话读一遍，翻译要在通话里逐句发，这两件事都是"量不小、要求不高"，
 * 用对话那个最贵的模型做是纯浪费。可换一整套地址和 Key 又太麻烦，所以这里只换模型名：
 * 地址与 Key 仍用这位 TA 的，同一家服务里挑一个便宜的就够（见 [com.cleo.cleos.data.FeatureModel]）。
 *
 * 留空就是跟随对话模型，和加这个设置之前完全一样。
 */
@Composable
internal fun FeatureModelPage(vm: SettingsViewModel) {
    val palette = LocalGlassPalette.current

    Section("总结用什么") {
        Text(
            "前情提要是在后台批量折叠的：一次要把攒下的几十条读一遍、写回一段。这类活对模型要求不高，" +
                "用对话那个贵的模型做，花的钱和得到的东西不成比例。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        OutlinedTextField(
            shape = SettingsFieldShape,
            value = vm.recapModel,
            onValueChange = { vm.recapModel = it.take(FEATURE_MODEL_MAX) },
            label = { Text("总结模型（留空 = 跟随对话模型）") },
            placeholder = { Text("例如 deepseek-v4-flash") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    Section("翻译用什么") {
        Text(
            "消息译文、思考译文、通话字幕都用这一个。通话字幕是逐句翻的，最费次数；" +
                "换成一个便宜的模型，通话中一直开着字幕也不心疼。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        OutlinedTextField(
            shape = SettingsFieldShape,
            value = vm.translateModel,
            onValueChange = { vm.translateModel = it.take(FEATURE_MODEL_MAX) },
            label = { Text("翻译模型（留空 = 跟随对话模型）") },
            placeholder = { Text("例如 glm-4.6-flash") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    Section("为什么这样最省") {
        Text(
            "这里只填模型名，地址和 Key 还是这位 TA 的那一套 —— 不用再配一套连接，也不会有第二份密钥要管。" +
                "同一个服务商里换一个便宜型号，单价立刻下来，调用次数一条都没多。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        Text(
            "填错了不会影响聊天：只是这一次总结或翻译失败，正文和上下文照旧。名字要和这家服务商文档里写的一致，" +
                "带不带前缀都行，按你平时填模型名的习惯来。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
    }
}
