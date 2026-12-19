package com.cleo.cleos.data.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/** Explicitly selected private copies. No URI, location metadata or background permission. */
@Serializable
@Entity(tableName = "world_album_photos", indices = [Index("companionId"), Index("albumId"), Index(value = ["file"], unique = true)], foreignKeys = [
    ForeignKey(entity = CompanionEntity::class, parentColumns = ["id"], childColumns = ["companionId"], onDelete = ForeignKey.CASCADE),
])
data class WorldAlbumPhotoEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val companionId: Long,
    val file: String, val width: Int, val height: Int, val sha256: String, val caption: String = "", val createdAt: Long,
    @ColumnInfo(defaultValue = "0") val fromGallery: Boolean = false,
    /** Which shelf of this TA's album it sits on; 0 is the default shelf every older photo is on. */
    @ColumnInfo(defaultValue = "0") val albumId: Long = 0)

/**
 * One shelf of a TA's 共享相册, named by the person. Album 0 is not a row here: it is the
 * default shelf that holds photos from before shelves existed, and anything put in straight
 * from the album page without picking a shelf.
 */
@Serializable
@Entity(tableName = "world_album_albums", indices = [Index("companionId")], foreignKeys = [
    ForeignKey(entity = CompanionEntity::class, parentColumns = ["id"], childColumns = ["companionId"], onDelete = ForeignKey.CASCADE),
])
data class WorldAlbumEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val companionId: Long,
    val name: String, val createdAt: Long)

@Serializable
@Entity(tableName = "world_album_looks", indices = [Index("companionId"), Index("photoId"), Index(value = ["runId"], unique = true)], foreignKeys = [
    ForeignKey(entity = CompanionEntity::class, parentColumns = ["id"], childColumns = ["companionId"], onDelete = ForeignKey.CASCADE),
    ForeignKey(entity = WorldAlbumPhotoEntity::class, parentColumns = ["id"], childColumns = ["photoId"], onDelete = ForeignKey.CASCADE),
])
data class WorldAlbumLookEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val companionId: Long, val photoId: Long,
    val photoSha256: String, val runId: String, val content: String, val question: String, val createdAt: Long)

/** Device-local opt-in, bound to the exact role/model/key revision. Never exported. */
@Entity(tableName = "world_album_schedules", foreignKeys = [
    ForeignKey(entity = CompanionEntity::class, parentColumns = ["id"], childColumns = ["companionId"], onDelete = ForeignKey.CASCADE),
])
data class WorldAlbumScheduleEntity(@PrimaryKey val companionId: Long, val companionCreatedAt: Long,
    val revision: String, val contextHash: String, val nextAt: Long)

@Dao
interface WorldAlbumDao {
    @Query("SELECT * FROM world_album_schedules WHERE companionId = :ta") fun observeSchedule(ta: Long): Flow<WorldAlbumScheduleEntity?>
    @Query("SELECT * FROM world_album_schedules WHERE companionId = :ta") suspend fun schedule(ta: Long): WorldAlbumScheduleEntity?
    @Query("SELECT * FROM world_album_schedules") suspend fun schedules(): List<WorldAlbumScheduleEntity>
    @Upsert suspend fun put(schedule: WorldAlbumScheduleEntity)
    @Query("DELETE FROM world_album_schedules WHERE companionId = :ta") suspend fun deleteSchedule(ta: Long)
    @Query("DELETE FROM world_album_schedules") suspend fun clearSchedules()
    @Query("SELECT * FROM world_album_photos WHERE companionId = :ta AND albumId = :album ORDER BY createdAt DESC, id DESC") fun observePhotos(ta: Long, album: Long): Flow<List<WorldAlbumPhotoEntity>>
    @Query("SELECT * FROM world_album_photos WHERE companionId = :ta ORDER BY createdAt DESC, id DESC") fun observePhotos(ta: Long): Flow<List<WorldAlbumPhotoEntity>>
    @Query("SELECT * FROM world_album_photos WHERE companionId = :ta ORDER BY createdAt DESC, id DESC") suspend fun photos(ta: Long): List<WorldAlbumPhotoEntity>
    @Query("SELECT * FROM world_album_photos WHERE companionId = :ta AND albumId = :album ORDER BY createdAt DESC, id DESC") suspend fun photos(ta: Long, album: Long): List<WorldAlbumPhotoEntity>
    @Query("SELECT * FROM world_album_photos") suspend fun allPhotos(): List<WorldAlbumPhotoEntity>
    @Query("SELECT * FROM world_album_photos WHERE id = :id") suspend fun photo(id: Long): WorldAlbumPhotoEntity?
    @Insert suspend fun add(photo: WorldAlbumPhotoEntity): Long
    @Update suspend fun update(photo: WorldAlbumPhotoEntity)
    @Query("DELETE FROM world_album_photos WHERE id = :id AND companionId = :ta") suspend fun deletePhoto(id: Long, ta: Long)
    @Insert suspend fun restorePhotos(items: List<WorldAlbumPhotoEntity>)
    @Query("DELETE FROM world_album_photos") suspend fun clearPhotos()

    // Shelves: the named albums inside one TA's 共享相册.
    @Query("SELECT * FROM world_album_albums WHERE companionId = :ta ORDER BY createdAt ASC, id ASC") fun observeAlbums(ta: Long): Flow<List<WorldAlbumEntity>>
    @Query("SELECT * FROM world_album_albums WHERE companionId = :ta ORDER BY createdAt ASC, id ASC") suspend fun albums(ta: Long): List<WorldAlbumEntity>
    @Query("SELECT * FROM world_album_albums WHERE id = :id") suspend fun album(id: Long): WorldAlbumEntity?
    @Query("SELECT * FROM world_album_albums") suspend fun allAlbums(): List<WorldAlbumEntity>
    @Insert suspend fun addAlbum(album: WorldAlbumEntity): Long
    @Query("UPDATE world_album_albums SET name = :name WHERE id = :id AND companionId = :ta") suspend fun renameAlbum(id: Long, ta: Long, name: String)
    @Query("DELETE FROM world_album_albums WHERE id = :id AND companionId = :ta") suspend fun deleteAlbum(id: Long, ta: Long)
    @Query("UPDATE world_album_photos SET albumId = :to WHERE companionId = :ta AND albumId = :from") suspend fun movePhotos(ta: Long, from: Long, to: Long)
    @Insert suspend fun restoreAlbums(items: List<WorldAlbumEntity>)
    @Query("DELETE FROM world_album_albums") suspend fun clearAlbums()
    @Query("SELECT * FROM world_album_looks WHERE companionId = :ta ORDER BY createdAt DESC, id DESC") fun observeLooks(ta: Long): Flow<List<WorldAlbumLookEntity>>
    @Query("SELECT * FROM world_album_looks") suspend fun allLooks(): List<WorldAlbumLookEntity>
    @Query("SELECT * FROM world_album_looks WHERE companionId = :ta ORDER BY createdAt DESC, id DESC") suspend fun looks(ta: Long): List<WorldAlbumLookEntity>
    @Query("SELECT * FROM world_album_looks WHERE id = :id") suspend fun look(id: Long): WorldAlbumLookEntity?
    @Insert suspend fun add(look: WorldAlbumLookEntity): Long
    @Query("DELETE FROM world_album_looks WHERE id = :id AND companionId = :ta") suspend fun deleteLook(id: Long, ta: Long)
    @Insert suspend fun restoreLooks(items: List<WorldAlbumLookEntity>)
    @Query("DELETE FROM world_album_looks") suspend fun clearLooks()
}
