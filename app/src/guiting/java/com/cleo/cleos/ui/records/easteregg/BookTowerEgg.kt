package com.cleo.cleos.ui.records.easteregg

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp

/*
 * 归汀包里没有彩蛋。
 *
 * 「黢黑木柜」那一版的源码在 weimian 源集里（app/src/weimian/java/.../easteregg/），
 * 归汀包编译时根本看不到它，打出来的 APK 里一个字节都没有。这个空壳只是让共用的
 * StoryShelf 在两个 flavor 下都能编译过：StoryShelf 里彩蛋分支本来就按包名关了，
 * 归汀包永远不会走到这里。
 *
 * 假如哪天误走到，也什么都不画，不会出现空白画布或者崩溃。
 */
@Composable
fun BookTowerEgg(
    @Suppress("UNUSED_PARAMETER") titles: List<String>,
    @Suppress("UNUSED_PARAMETER") towerHeight: Dp,
    @Suppress("UNUSED_PARAMETER") onOpen: (Int) -> Unit,
) {
}
