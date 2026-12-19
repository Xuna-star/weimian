package com.cleo.cleos.data

import com.cleo.cleos.data.db.MessageEntity

object MessageEdits {
    fun eligible(m: MessageEntity) = m.role == "user" && m.letterId == null && m.note == null && m.audio == null &&
        m.call == null && m.toolCalls == null && m.content.isNotBlank() && StickerText.without(m.content).isNotBlank()

    /**
     * A reply can be corrected too, and its thinking with it. Edited in place: no new answer is
     * asked for, so the turns after it stay where they are.
     */
    fun assistantEligible(m: MessageEntity) = m.role == "assistant" && m.letterId == null && m.note == null &&
        m.call == null && m.audio == null && (m.content.isNotBlank() || !m.thought.isNullOrBlank())

    fun problem(current: MessageEntity?, original: MessageEntity, text: String): String? = when {
        current == null || current.conversationId != original.conversationId -> "这条消息已经不存在了"
        !eligible(current) -> "这条消息不能编辑"
        current.content != original.content -> "消息已经被修改，请重新打开编辑"
        text.isBlank() -> "消息内容不能为空"
        text.trim() == current.content -> "内容还没有变化"
        else -> null
    }
}
