package com.cleo.cleos.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.ai.Recap
import com.cleo.cleos.ai.Prompt
import com.cleo.cleos.data.RecapRules
import com.cleo.cleos.data.RecapSection
import com.cleo.cleos.data.RecapTrigger
import com.cleo.cleos.glass.LocalGlassPalette
import kotlin.math.roundToInt

/**
 * What the TA keeps, and how it forgets. A page of its own: folding timing, how long pictures
 * keep going with each turn, and the rules a 前情提要 is written by. The chat page keeps one
 * line that opens this, so the things said often are still found at a glance.
 */
@Composable
internal fun RecapPage(vm: SettingsViewModel) {
    val palette = LocalGlassPalette.current
    val settings by vm.settings.collectAsStateWithLifecycle()

    Section("什么时候开始忘") {
        // Two ways to decide when the oldest messages are folded: a count, or how full the model's
        // context is. The count is what a window in messages means; the share is what the model is
        // actually limited by, and it notices a pasted chapter where a count would not.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("按条数", selected = vm.recapTrigger == RecapTrigger.COUNT) { vm.recapTrigger = RecapTrigger.COUNT }
            Chip("按上下文占用", selected = vm.recapTrigger == RecapTrigger.CONTEXT) { vm.recapTrigger = RecapTrigger.CONTEXT }
        }
        if (vm.recapTrigger == RecapTrigger.COUNT) {
            SettingSlider(
                value = vm.historySize.toFloat(),
                valueRange = 10f..200f,
                step = 10f,
                label = "原样带上最近",
                valueText = { "${it.roundToInt()} 条" },
                onValueChange = { vm.historySize = it.roundToInt() },
            )
            Text(
                "更早的，TA 会自己整理成前情提要带着，不会一下子忘掉；在聊天里往上翻，能看到分界的那一行，点开能看、能改。原样带得越多，细节记得越清楚，每次花的 token 也越多。",
                color = palette.contentSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        } else {
            SettingSlider(
                value = vm.recapPercent.toFloat(),
                valueRange = RecapTrigger.PERCENT_MIN.toFloat()..RecapTrigger.PERCENT_MAX.toFloat(),
                step = 5f,
                label = "聊到上下文这么满就折叠",
                valueText = { "${it.roundToInt()}%" },
                onValueChange = { vm.recapPercent = it.roundToInt() },
            )
            Text("模型的上下文窗口", color = palette.content, fontSize = 14.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RecapTrigger.WINDOWS.forEach { window ->
                    Chip(RecapTrigger.label(window), selected = vm.contextWindow == window) { vm.contextWindow = window }
                }
            }
            Text(
                "按占用算，一句「嗯」和贴进来一章东西不再算一样多：聊天内容占到窗口的这个比例，就把最早的消息并进前情提要。" +
                    "除了聊天记录，还会留出约 12k tokens 给系统提示、世界书、前情提要和这次回复；" +
                    "窗口选得比实际小会折得偏早，选得比实际大可能把请求撑爆。",
                color = palette.contentSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        }
    }

    Section("照片带几轮") {
        val rounds = vm.pictureRounds
        SettingSlider(
            value = rounds.toFloat(),
            valueRange = 0f..Prompt.PICTURE_ROUNDS_MAX.toFloat(),
            step = 1f,
            label = "照片跟着走几轮",
            valueText = { if (it.roundToInt() == 0) "只留一句说明" else "${it.roundToInt()} 轮" },
            onValueChange = { vm.pictureRounds = it.roundToInt() },
        )
        Text(
            "带得越久，TA 越不会对着旧照片犯傻；但每一轮都要重新传一次图，token 是线性涨的。" +
                "另外每轮最多带 ${Prompt.MAX_IMAGES} 张（刚发的那一条整条带），你连着发很多张时，更早的会先退成编号。" +
                "0 轮等于全程只认「发过图」这件事，不看画面。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
    }

    Section("前情提要怎么写") {
        Text(
            "这里不预设规则。总规则管整体怎么写，小节管记住哪些东西；都不写，TA 只把新旧记录并成一段。标题和说明都空的不会带进去。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        // The layer above the sections: what a recap is for as a whole. The sections say what to
        // keep; this says how it is written, and it is the only place one rule can cover them all.
        OutlinedTextField(
            shape = SettingsFieldShape,
            value = vm.recapRule,
            onValueChange = { vm.recapRule = it.take(RecapRules.RULE_MAX) },
            label = { Text("总的规则（可留空）") },
            placeholder = { Text("比如：先写约定和称呼，再写最近发生的事；不确定的略过，不要自己补。") },
            minLines = 3,
            maxLines = 8,
            modifier = Modifier.fillMaxWidth(),
        )
        vm.recapSections.forEachIndexed { i, section ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(palette.content.copy(alpha = 0.05f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("小节 ${i + 1}", color = palette.content, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Chip(if (section.enabled) "启用" else "停用", selected = section.enabled) {
                        vm.recapSections = vm.recapSections.mapIndexed { j, s -> if (j == i) s.copy(enabled = !s.enabled) else s }
                    }
                    TextButton(onClick = { vm.recapSections = vm.recapSections.filterIndexed { j, _ -> j != i } }) {
                        Text("删除")
                    }
                }
                OutlinedTextField(
                    shape = SettingsFieldShape,
                    value = section.title,
                    onValueChange = { text -> vm.recapSections = vm.recapSections.mapIndexed { j, s -> if (j == i) s.copy(title = text.take(RecapRules.TITLE_MAX)) else s } },
                    label = { Text("标题") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    shape = SettingsFieldShape,
                    value = section.instruction,
                    onValueChange = { text -> vm.recapSections = vm.recapSections.mapIndexed { j, s -> if (j == i) s.copy(instruction = text.take(RecapRules.INSTRUCTION_MAX)) else s } },
                    label = { Text("说明") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (vm.recapSections.size < RecapRules.MAX_SECTIONS) {
            TextButton(onClick = { vm.recapSections = vm.recapSections + RecapSection(id = "s-${System.nanoTime()}") }) {
                Text("加一条小节")
            }
        }
    }

    // Not a setting: what the settings above add up to, for when something is folded earlier
    // than it should be or a picture goes missing.
    Section("调试") {
        var open by rememberSaveable { mutableStateOf(false) }
        TextButton(onClick = { open = !open }) {
            Text(if (open) "收起" else "看看这些设置现在是什么样")
        }
        if (open) {
            val byCount = settings.recapTrigger != RecapTrigger.CONTEXT
            val kept = if (byCount) settings.historySize else 0
            val said = settings.recapSections.count { it.enabled && it.saysAnything }
            Text(
                buildString {
                    append("折叠时机：")
                    append(if (byCount) "按条数，${settings.historySize} 条" else "按上下文，${settings.recapPercent}%")
                    append('\n')
                    append("原样带上：")
                    if (byCount) {
                        append("最近 $kept 条；再往上每 ${Recap.step(settings.historySize)} 条折一次")
                    } else {
                        append("${
                            Recap.budget(settings)
                        } tokens 以内，窗口 ${RecapTrigger.label(settings.contextWindow)}，从头按整轮装")
                    }
                    append('\n')
                    append("照片：")
                    append(if (settings.pictureRounds == 0) "不带画面" else "最近 ${settings.pictureRounds} 轮，每轮最多 ${Prompt.MAX_IMAGES} 张")
                    append('\n')
                    append("前情提要：不超过 ${Recap.LENGTH} 字 · 小节 $said 条 · 总规则 ${settings.recapRule.trim().length} 字")
                },
                color = palette.contentSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
        }
    }
}
