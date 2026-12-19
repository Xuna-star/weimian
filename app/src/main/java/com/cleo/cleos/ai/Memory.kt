package com.cleo.cleos.ai


/**
 * The kinds of thing a TA keeps in mind. Fixed, not free tags: left to choose freely, a
 * model files the same thing as a habit one day and as daily life the next, and months
 * later nothing lines up. Four are about the person; the fifth is about the TA, what they
 * did and found out about themselves, which is what makes them the same one from day to day.
 */
object MemoryKinds {
    data class Kind(
        val key: String,
        /** How the model reads the heading. */
        val heading: String,
        /** How the person reads it on the memory page. */
        val label: String,
        /** What goes in it, for the tool's parameter. */
        val help: String,
    )

    val all = listOf(
        Kind("profile", "对方的基本情况", "关于你", "名字、怎么称呼对方、基本情况。几乎不变的那些。"),
        Kind("interest", "对方在意的事", "你在意的事", "在意的事：兴趣、正在做的事、反复提起的东西。"),
        Kind("recent", "对方最近的情况", "你最近的情况", "近期状况。会过期：过时了要改写或删掉，别留着变成假话。"),
        Kind(
            "rapport",
            "对方希望你怎么相处",
            "相处方式",
            "对方说过希望你怎么对待对方。写具体行为（「不喜欢被反问」），不写性格判断（「是个理性的人」）：那是标签，你会去演它。",
        ),
        Kind(
            "self",
            "关于你自己",
            "TA 自己的事",
            "你自己的事：做过什么、发现了自己什么、改过哪个判断。写经历，不写自我标签（「我是个细心的助手」）：那是角色，你会去演它。",
        ),
    )

    fun of(key: String?): Kind? = all.firstOrNull { it.key == key }

    fun order(key: String): Int = all.indexOfFirst { it.key == key }.let { if (it < 0) all.size else it }

    /**
     * Topics per kind. Bounded on purpose: a full kind makes the TA merge or drop instead of piling
     * up. It was 5, until more room was asked for along with a longer persona; every topic's line
     * goes with every message, so 10 and not more: 50 lines, a few thousand characters.
     */
    const val PER_KIND = 10

    /**
     * Details per topic. They stay out of the chat until the topic is opened, so more cost nothing
     * per message; past this, opening one is a burden of its own. A letter takes them along, within
     * [MemoryDigest.LETTER_DETAILS].
     */
    const val DETAILS = 30

    /** What a topic's line may hold, and what one detail may: the same bounds whoever writes them. */
    const val NAME_MAX = 30
    const val SUMMARY_MAX = 120
    const val DETAIL_MAX = 300
}
