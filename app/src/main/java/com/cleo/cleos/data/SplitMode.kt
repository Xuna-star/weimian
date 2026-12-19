package com.cleo.cleos.data

/** Who cuts a plain reply into separate chat bubbles. */
enum class SplitMode(val id: String, val title: String, val description: String) {
    Model("model", "模型决定", "TA 自己决定要不要分几条说，按原本的说话方式来。"),
    Punctuation("punctuation", "标点分段", "TA 写完一整段，App 按句末标点切成几条气泡；代码块保持完整。"),
    ;

    companion object {
        fun of(value: String?): SplitMode = entries.firstOrNull { it.id == value } ?: Model
    }
}
