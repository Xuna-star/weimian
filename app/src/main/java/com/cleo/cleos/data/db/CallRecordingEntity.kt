package com.cleo.cleos.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * A call's sound, kept so it can be listened to again. Like a favorite, it is a snapshot: the
 * file is ours, the conversation it came from may go.
 */
@Entity(tableName = "call_recordings", indices = [Index("startedAt"), Index("companionId")])
data class CallRecordingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val companionId: Long,
    val conversationId: Long,
    /** The call message this sound belongs to, 0 when it could not be told. */
    val callId: Long,
    val name: String,
    val startedAt: Long,
    val durationMs: Long,
    /** File name inside [com.cleo.cleos.data.CallRecordings.dir]. */
    val file: String,
    /** Taken out of the list; the file goes when the undo window has passed. */
    val removedAt: Long? = null,
)

@Dao
interface CallRecordingDao {
    @Query("SELECT * FROM call_recordings WHERE removedAt IS NULL ORDER BY startedAt DESC, id DESC")
    fun observeAll(): Flow<List<CallRecordingEntity>>

    /** One recording, following it until it is taken out: the page that reads a call. */
    @Query("SELECT * FROM call_recordings WHERE id = :id")
    fun observe(id: Long): Flow<CallRecordingEntity?>

    @Query("SELECT * FROM call_recordings WHERE removedAt IS NULL ORDER BY startedAt DESC, id DESC")
    suspend fun all(): List<CallRecordingEntity>

    @Insert
    suspend fun insert(entry: CallRecordingEntity): Long

    @Query("UPDATE call_recordings SET removedAt = :at WHERE id = :id")
    suspend fun setRemoved(id: Long, at: Long?)

    @Query("SELECT * FROM call_recordings WHERE removedAt < :before")
    suspend fun removedBefore(before: Long): List<CallRecordingEntity>

    @Query("SELECT * FROM call_recordings WHERE companionId = :id")
    suspend fun forCompanion(id: Long): List<CallRecordingEntity>

    @Query("DELETE FROM call_recordings WHERE companionId = :id")
    suspend fun deleteFor(id: Long)

    @Query("DELETE FROM call_recordings WHERE id = :id")
    suspend fun delete(id: Long)
}
