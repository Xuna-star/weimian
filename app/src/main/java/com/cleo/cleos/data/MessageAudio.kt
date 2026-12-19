package com.cleo.cleos.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A voice message's recording: a WAV file kept with the pictures in ImageStore's folder, so
 * it goes into backups the same way, and its length.
 */
@Serializable
data class MessageAudio(
    val file: String,
    val ms: Long,
    /**
     * Tone tags the line had before they were stripped, for the voice the model wrote. Null on
     * recordings made before this was counted, and on every recording a person made: a missing
     * count is not a count of zero, and averages must skip it rather than read it as none.
     */
    val tags: Int? = null,
)

object MessageAudios {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(audio: MessageAudio): String = json.encodeToString(audio)

    fun decode(raw: String?): MessageAudio? =
        if (raw.isNullOrBlank()) null else runCatching { json.decodeFromString<MessageAudio>(raw) }.getOrNull()
}
