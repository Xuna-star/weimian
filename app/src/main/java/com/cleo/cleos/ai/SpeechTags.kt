package com.cleo.cleos.ai

import com.cleo.cleos.data.AppSettings

/**
 * Tone tags for the voice: [happy], [softly], [laughs], [voice low and slow, half a smile in it].
 * ElevenLabs reads a bracketed tag as how the line is said instead of saying the tag itself.
 *
 * Only that service does. MiniMax, CosyVoice and OpenAI's voices would read "happy" out loud, so
 * the model is told about tags only while ElevenLabs is the engine ([supported]), and whatever
 * looks like a tag is taken out of the words before any engine speaks them.
 *
 * The tags never reach the screen either: they belong to the voice, not to the message, and a
 * bubble reading "[softly] 你回来啦" is noise. [strip] is what gets stored and shown; the voice is
 * handed the line as it was written.
 */
object SpeechTags {
    /** An English bracket, up to a short phrase: [happy], [calm, warm and intimate, speaking quietly but clearly]. */
    private val TAG = Regex("""\[\s*[^\[\]\n]{1,80}\s*]""")

    /**
     * Breeze's audio events, written as Chinese brackets in the text itself (`[叹气]`, `[笑]`).
     * They are not tone directions: the service plays them at that spot. Only these exact words
     * mean anything to Breeze, so a made-up `[摸摸]` stays an action, not a sound.
     */
    private val BREEZE_EVENTS = setOf(
        "笑", "轻笑", "咯咯笑", "哭声", "抽泣", "呜咽", "呻吟", "哀号",
        "叹气", "惊呼", "吸气", "呼气", "喘息", "耳语", "喊叫", "惨叫", "唱歌", "哼歌", "结巴", "停顿",
        "清嗓", "咳嗽", "吸鼻子", "咂嘴", "啧嘴", "打哈欠", "打喷嚏", "打嗝", "打饱嗝", "吞咽", "干呕",
        "闷哼", "冷笑", "哼鼻子",
    )

    /** Whether this voice acts on the brackets the handbook teaches: ElevenLabs' tones, Breeze's events. */
    fun supported(settings: AppSettings): Boolean =
        Speech.service(settings) in setOf(VoiceService.ElevenLabs, VoiceService.Breeze)

    private fun inner(m: MatchResult): String = m.value.trimStart('[').trimEnd(']').trim()

    /** An ElevenLabs tone tag: a bracket with no Chinese in it ([softly], [voice low and slow]). */
    private fun isTag(m: MatchResult): Boolean = inner(m).none { it.code >= 0x2E80 }

    /** A Breeze audio event: a bracket whose word is on Breeze's fixed list ([叹气]). */
    private fun isBreeze(m: MatchResult): Boolean = inner(m) in BREEZE_EVENTS

    /** Either service's marker: what is stripped from the screen is also what reaches the voice. */
    private fun isMarker(m: MatchResult): Boolean = isTag(m) || isBreeze(m)

    /**
     * How many tags [strip] would take out of [text]. Written into the voice's record before the
     * words lose their tags, since the tag count is what tells whether the manual is being used
     * freely or cautiously.
     */
    fun count(text: String): Int =
        if (!text.contains('[')) 0 else TAG.findAll(text).count(::isMarker)

    /**
     * [text] without its markers, for the screen and for any engine that would say them aloud.
     * ElevenLabs' English tone tags and Breeze's event words both come out. Other brackets
     * holding Chinese ([摸摸]) stay: those are the actions people already type, not markers.
     */
    fun strip(text: String): String {
        if (!text.contains('[')) return text
        val out = TAG.replace(text) { m -> if (isMarker(m)) "" else m.value }
        // A marker in the middle of a Chinese line leaves the space that was put after it; Chinese
        // does not put spaces between its words.
        val tight = out.replace(Regex("""(?<=[^\x00-\x7F])\s+(?=[^\x00-\x7F])"""), "")
        return tight.lineSequence()
            .map { it.replace(Regex(" {2,}"), " ").trim() }
            .joinToString("\n")
            .trim()
    }

    /** A line cut to the service's limit can end mid-marker; the half marker goes rather than be said. */
    fun trimOpen(text: String): String {
        val open = text.lastIndexOf('[')
        if (open < 0) return text
        return if (text.indexOf(']', open) < 0) text.substring(0, open).trimEnd() else text
    }
}
