package com.cleo.cleos.ai

/** The request stopped before an answer arrived. Its thought remains separate from the body. */
internal object ReplyFailure {
    /** The provider stopped at its output limit: the reply on screen is only a part of it. */
    const val LENGTH_LIMITED = "这次回复被输出长度上限截断了，内容可能不完整。"

    fun message(error: String?, body: String, reasoning: String, network: Boolean): String? =
        if (error != null && network && body.isBlank() && reasoning.isNotBlank())
            "思考时连接中断，尚未生成回复。\n$error"
        else error
}
