package com.cleo.cleos.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * One translation of one message's thinking. Kept apart from [MessageTranslationEntity] so a
 * translation of the reply never stands in for a translation of the thought, and so editing the
 * thought only drops this row: [sourceStamp] is a fingerprint of the thought text it was made
 * from, and a row whose stamp no longer matches is treated as absent.
 */
@Entity(tableName = "thought_translations")
data class ThoughtTranslationEntity(
    @PrimaryKey val messageId: Long,
    val language: String,
    val sourceStamp: String,
    val text: String,
    val createdAt: Long,
)

@Dao
interface ThoughtTranslationDao {
    @Query("SELECT * FROM thought_translations WHERE messageId = :id")
    fun observe(id: Long): Flow<ThoughtTranslationEntity?>

    @Query("SELECT * FROM thought_translations WHERE messageId = :id")
    suspend fun get(id: Long): ThoughtTranslationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: ThoughtTranslationEntity)

    @Query("DELETE FROM thought_translations WHERE messageId = :id")
    suspend fun clearFor(id: Long)

    @Query("DELETE FROM thought_translations WHERE messageId NOT IN (SELECT messageId FROM thought_translations ORDER BY createdAt DESC LIMIT 500)")
    suspend fun prune()
}
