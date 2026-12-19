package com.cleo.cleos.ai

import java.time.Instant
import java.time.ZoneId

/**
 * One picture in the 共享相册: its number (the album's own id), the file it is kept as, the
 * caption the person wrote, and when it went in.
 */
data class AlbumPhoto(val id: Long, val file: String, val caption: String, val at: Long,
    /** The named shelf it is on, when it has one; empty for the default shelf. */
    val shelf: String = "")

/**
 * The 共享相册 as the chat's tools reach it. The photos themselves stay in the phone's own
 * store; [add] copies one there, and the pictures the model is shown are the ones it asked
 * for, sent as data with that request only.
 */
interface AlbumSource {
    /** This TA's album, newest first. */
    suspend fun photos(companionId: Long): List<AlbumPhoto>

    /** Puts a copy of [file] (an ImageStore name) into the album, with [caption]. */
    suspend fun add(companionId: Long, file: String, caption: String)
}

/** What the album tools say, kept out of the tools so the words can be read and tested alone. */
object AlbumTalk {
    /** The most photos one listing tells about: an album fuller than this is walked in parts. */
    const val LIST_MAX = 40

    /** The most pictures one look carries: a request with more says less about each. */
    const val LOOK_MAX = 3

    const val CAPTION_MAX = 200

    fun caption(raw: String?): String = raw.orEmpty().trim().take(CAPTION_MAX)

    /** The listing: one numbered line each, newest first, no picture. */
    fun listing(photos: List<AlbumPhoto>, zone: ZoneId, today: Long = System.currentTimeMillis()): String {
        if (photos.isEmpty()) return "共享相册里还没有照片。"
        val head = "共享相册里现在有 ${photos.size} 张照片，按放进来的时间从新到旧："
        val shown = photos.take(LIST_MAX)
        val lines = shown.map { photo ->
            val day = day(photo.at, zone, today)
            val words = photo.caption.ifBlank { "没有写说明" }
            "· ${photo.id}｜${if (photo.shelf.isBlank()) "" else "〔${photo.shelf}〕"}$words｜$day"
        }
        val tail = if (photos.size > shown.size) "\n（只列了最近 ${shown.size} 张。）" else ""
        return head + "\n" + lines.joinToString("\n") + tail +
            "\n这是清单，不是画面：想知道照片里是什么，用 see_album_photo 带上编号。"
    }

    /** The photos among [ids], in the order asked, each once; unknown numbers are left out. */
    fun chosen(photos: List<AlbumPhoto>, ids: List<Long>): List<AlbumPhoto> {
        val byId = photos.associateBy { it.id }
        return ids.distinct().take(LOOK_MAX).mapNotNull { byId[it] }
    }

    /** What a look found, in words: the captions it was shown. */
    fun looked(photos: List<AlbumPhoto>, zone: ZoneId, today: Long = System.currentTimeMillis()): String =
        "已经把 ${photos.size} 张照片放进这次请求的画面里：" +
            photos.joinToString("；") { "${it.id}（${it.caption.ifBlank { "没有写说明" }}，${day(it.at, zone, today)}）" } +
            "。这些就是相册里的样子，按看到的说，不要补上没看到的东西。"

    /** The numbers that were asked for but are not in this album. */
    fun missing(photos: List<AlbumPhoto>, ids: List<Long>): List<Long> {
        val known = photos.map { it.id }.toSet()
        return ids.distinct().filter { it !in known }
    }

    /** A day for a person to read: 今天, 昨天, or the date. */
    private fun day(at: Long, zone: ZoneId, today: Long): String {
        val there = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        val now = Instant.ofEpochMilli(today).atZone(zone).toLocalDate()
        return when (there) {
            now -> "今天"
            now.minusDays(1) -> "昨天"
            else -> "${there.monthValue}月${there.dayOfMonth}日"
        }
    }
}
