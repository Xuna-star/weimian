package com.cleo.cleos.data

import com.cleo.cleos.data.db.*

/** Private album data must never become public topic seeds or public reading notes. */
object WorldAlbumData {
    /** How many photos one shelf holds. A TA may keep several shelves. */
    const val MAX_PHOTOS = 50

    /** How many named shelves one TA may keep, besides the default one. */
    const val MAX_ALBUMS = 20

    /** The default shelf: photos from before shelves existed, and pictures added without one. */
    const val DEFAULT_ALBUM = 0L

    /** A shelf's name, at most 40 characters. */
    const val NAME_MAX = 40

    private val file = Regex("album-[0-9a-f-]{36}\\.(jpg|png)")
    private val hash = Regex("[0-9a-f]{64}")
    fun caption(text: String): Boolean = text.length <= 500 && text.none { it == '\u0000' || it.isISOControl() && it != '\n' && it != '\t' && it != '\r' }

    /** A shelf name worth keeping, trimmed; null when it is empty or too long. */
    fun albumName(text: String): String? {
        val clean = text.trim()
        return clean.takeIf { it.isNotEmpty() && it.length <= NAME_MAX && it.none { c -> c == '\u0000' || c.isISOControl() } }
    }

    fun validate(owners: Set<Long>, photos: List<WorldAlbumPhotoEntity>, looks: List<WorldAlbumLookEntity>,
        notes: List<WorldNoteEntity> = emptyList(), publicLooks: List<WorldPictureLookEntity> = emptyList(),
        albums: List<WorldAlbumEntity> = emptyList()) {
        require(photos.map { it.id }.distinct().size == photos.size && photos.map { it.file }.distinct().size == photos.size) { "相册包含重复照片" }
        require(albums.map { it.id }.distinct().size == albums.size &&
            albums.groupingBy { it.companionId }.eachCount().values.all { it <= MAX_ALBUMS }) { "相册数量过多或重复" }
        albums.forEach { a -> require(a.id > 0 && a.companionId in owners && a.createdAt > 0 && albumName(a.name) == a.name) { "相册名称或归属无效" } }
        val shelves = albums.map { it.companionId to it.id }.toSet()
        // Every photo sits on a shelf that exists (or on the default shelf), and no shelf is fuller.
        require(photos.all { it.albumId == DEFAULT_ALBUM || (it.companionId to it.albumId) in shelves }) { "相册照片指向了不存在的相册" }
        require(photos.groupingBy { it.companionId to it.albumId }.eachCount().values.all { it <= MAX_PHOTOS }) { "相册照片过多" }
        photos.forEach { p -> require(p.id > 0 && p.companionId in owners && file.matches(p.file) && hash.matches(p.sha256) &&
            p.width in 1..960 && p.height in 1..960 && p.createdAt > 0 && caption(p.caption)) { "相册照片归属或内容无效" } }
        val byId = photos.associateBy { it.id }
        val runIds = looks.map { it.runId } + notes.map { it.runId } + publicLooks.map { it.runId }
        require(looks.map { it.id }.distinct().size == looks.size && runIds.distinct().size == runIds.size) { "相册记录包含重复结果" }
        require((looks.map { it.companionId } + notes.map { it.companionId } + publicLooks.map { it.companionId }).groupingBy { it }.eachCount().values.all { it <= WorldReading.MAX_NOTES }) { "世界记录过多" }
        looks.forEach { l -> val p = byId[l.photoId]
            require(l.id > 0 && p != null && l.companionId == p.companionId && l.photoSha256 == p.sha256 &&
                l.runId.isNotBlank() && l.runId.length <= 100 && l.createdAt >= p.createdAt &&
                l.content.length <= 4000 && l.question.length <= 600 && '\u0000' !in l.content && '\u0000' !in l.question) { "相册看图记录无效" }
        }
    }
}
