package com.cleo.cleos.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.glass.LocalGlassPalette

/**
 * 电话和通知怎么提醒：要不要上岛、回复的时候挂不挂，以及（未眠包）细雨页在不在底栏。
 * 这些是所有 TA 共用的显示方式，跟聊天内容无关，所以从目录里单独开一页，不再挤在入口列表中间。
 */
@Composable
internal fun CallsPage(vm: SettingsViewModel) {
    val palette = LocalGlassPalette.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current

    ListCard("电话") {
        ExplainedSwitchWithIcon(
            Icons.Rounded.Call,
            "通话上岛",
            "通话显示在屏幕顶部，回好了也短暂提示",
            "在支持 Live Updates 的手机上（如澎湃 4.0），把通话提升为系统岛/状态胶囊；TA 回好了也会短暂挂一下。" +
                "实际是否显示、长什么样由系统决定，可在系统设置的超级岛里给本应用开启。关掉后不再请求提升。",
            settings.islandEnabled,
        ) { vm.setIslandEnabled(it) }
        if (settings.islandEnabled) {
            RowDivider(inset = 0.dp)
            ExplainedSwitchWithIcon(
                Icons.Rounded.ChatBubbleOutline,
                "回复中也挂岛",
                "关掉：回复时只显示普通通知",
                "开着：TA 写回复的整段时间，屏幕顶部都挂着岛——但通知栏里那条会被系统画成深色的活动卡，" +
                    "和旁边的玻璃通知明显不同（澎湃的规则，第三方改不了底色）。" +
                    "关掉：回复期间只在通知栏留一条普通浅色通知，回好后仍会短暂上岛提示「N 条新消息」。",
                settings.replyIslandEnabled,
            ) { vm.setReplyIslandEnabled(it) }
        }
    }

    if (context.packageName == "com.chat.cleos.xun") {
        ListCard("底栏") {
            ExplainedSwitchWithIcon(
                Icons.Rounded.AutoStories,
                "细雨页",
                if (settings.sereinTabVisible) "显示在底栏" else "已从底栏隐藏",
                "关掉后底栏不再显示细雨页，从聊天、世界、主页之间直接切换；这里可以随时开回来。" +
                    "只影响底栏入口，细雨的数据和连接都不变。",
                settings.sereinTabVisible,
            ) { vm.setSereinTabVisible(it) }
        }
    }

    Text(
        "这些开关在所有 TA 之间共用：它们决定的是手机怎么提醒你，不是谁在跟你说话。",
        color = palette.contentSecondary,
        fontSize = 12.sp,
        lineHeight = 18.sp,
    )
}
