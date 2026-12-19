package com.cleo.cleos.data

import java.time.YearMonth

/**
 * Who the person is, as far as the TA is told: written on 我的资料, read into the system prompt.
 *
 * The name is not here. It is [AppSettings.userName], the field the whole app reads for the
 * letter on the avatar and the signature in a group chat; a second copy would be a second
 * answer to "what are you called". Everything else the person might want the TA to know is
 * here, and all of it is optional: an empty profile adds nothing to the prompt, so a person
 * who never opens the page pays neither tokens nor attention for it.
 */
data class MeProfile(
    /** What the person likes being called, when it is not their name. */
    val nickname: String = "",
    /** 生日: month and day, 0 when not said. No year — the TA has no use for an age. */
    val birthMonth: Int = 0,
    val birthDay: Int = 0,
    val city: String = "",
    /** One of [MeStage]'s ids, or empty. */
    val stage: String = "",
    /** The person's own words about themselves; the longest part, and read last. */
    val about: String = "",
) {
    /** Nothing said: the page shows its hint instead of a summary, and the prompt stays as it was. */
    val isBlank: Boolean
        get() = nickname.isBlank() && !hasBirthday && city.isBlank() &&
            stage.isBlank() && about.isBlank()

    /**
     * Whether the two numbers are a day some year has. February gets 29, because people are
     * born on it; nobody is born on 2 月 31 日, and told as a fact it would be a wrong one.
     */
    val hasBirthday: Boolean
        get() = birthMonth in 1..12 && birthDay in 1..YearMonth.of(LEAP_YEAR, birthMonth).lengthOfMonth()

    /** "3 月 14 日", or null when it was not said or does not read as a day. */
    fun birthday(): String? = if (hasBirthday) "$birthMonth 月 $birthDay 日" else null

    /** One hand's worth of what the TA was told, for the page's own summary. */
    fun summary(): String? {
        val bits = buildList {
            if (nickname.isNotBlank()) add("叫${nickname.trim()}")
            birthday()?.let { add("生日 $it") }
            if (city.isNotBlank()) add("住在${city.trim()}")
            MeStage.label(stage)?.let(::add)
        }
        return bits.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /**
     * The line that goes into the system prompt, or null when there is nothing to say.
     *
     * Written as one paragraph of facts rather than a list, and with the "don't recite" brake:
     * a model handed five bullet points about someone tends to work them into the first reply
     * ("你是杭州人吧？" three times), which reads as a form letter, not as someone who knows you.
     */
    fun said(): String? {
        val facts = buildList {
            if (nickname.isNotBlank()) add("叫对方「${nickname.trim()}」就可以")
            birthday()?.let { add("对方的生日是 $it") }
            if (city.isNotBlank()) add("对方住在${city.trim()}")
            MeStage.saying(stage)?.let(::add)
        }
        val head = facts.joinToString("；")
        // Their own words, closed with a stop so the brake does not run into the last word.
        val mine = about.trim().takeIf { it.isNotEmpty() }?.let { words ->
            val end = words.lastOrNull()
            if (end == '。' || end == '！' || end == '？' || end == '.' || end == '!' || end == '?') words else "$words。"
        }
        val told = when {
            head.isEmpty() -> mine?.let { "和你说话的人这样介绍自己：$it" }
            mine == null -> "关于和你说话的人：$head。"
            else -> "关于和你说话的人：$head。对方这样介绍自己：$mine"
        }
        return told?.plus("这些是对方自己说的，自然用上，不要逐条提起。")
    }

    companion object {
        /** A year February 29 exists in, so a leap-day birthday reads as one. */
        private const val LEAP_YEAR = 2000

        const val NICKNAME_MAX = 20
        const val CITY_MAX = 20
        const val ABOUT_MAX = 300

        /** What is worth storing, whatever the editor holds. */
        fun normalized(me: MeProfile): MeProfile {
            // Month and day stand or fall together: half a birthday is not a fact, and storing
            // one would show a month in a box with nothing beside it after a restart.
            val whole = me.hasBirthday
            return MeProfile(
                nickname = me.nickname.trim().take(NICKNAME_MAX),
                birthMonth = if (whole) me.birthMonth else 0,
                birthDay = if (whole) me.birthDay else 0,
                city = me.city.trim().take(CITY_MAX),
                stage = MeStage.normalized(me.stage),
                about = me.about.trim().take(ABOUT_MAX),
            )
        }
    }
}

/**
 * What the person is doing with their days, as a set of answers rather than a text field:
 * every TA should read the same thing, and "上班" typed three ways is three different facts
 * to a model. Empty is a valid answer — not everyone wants to say.
 */
object MeStage {
    const val SCHOOL = "school"
    const val WORK = "work"
    const val FREE = "free"
    const val HOME = "home"

    val ALL = listOf(SCHOOL, WORK, FREE, HOME)

    /** The word on the chip, or null for an id this app does not know. */
    fun label(id: String?): String? = when (id) {
        SCHOOL -> "上学"
        WORK -> "上班"
        FREE -> "自由职业"
        HOME -> "在家"
        else -> null
    }

    fun normalized(id: String?): String = id?.takeIf { it in ALL }.orEmpty()

    /** How the prompt says it; second person, as the rest of the prompt speaks to the TA. */
    fun saying(id: String): String? = when (id) {
        SCHOOL -> "对方还在上学"
        WORK -> "对方已经在上班"
        FREE -> "对方做自由职业，时间自己安排"
        HOME -> "对方暂时在家，没有上班或上学"
        else -> null
    }
}
