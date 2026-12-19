package com.cleo.cleos.ui.records

/** Page title handshake from the dream scene: opening/reading carry the chosen record index. */
internal data class DreamTitle(val phase: String, val index: Int = 0)

internal fun parseDreamTitle(title: String?): DreamTitle? {
    val raw = title?.trim().orEmpty()
    return when {
        raw == "loading" || raw == "ready" || raw == "closing" || raw == "failed" -> DreamTitle(raw)
        raw.startsWith("opening:") || raw.startsWith("reading:") -> {
            val index = raw.substringAfter(':').toIntOrNull()?.takeIf { it in 0..11 } ?: return null
            DreamTitle(raw.substringBefore(':'), index)
        }
        else -> null
    }
}
