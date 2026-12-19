package com.cleo.cleos.data

import android.content.Context
import com.cleo.cleos.data.db.AppDatabase
import com.cleo.cleos.data.db.CallRecordingEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The sound of calls, kept on the phone: one WAV per call, and a row saying whose it is. The
 * directory is in the app's own files, so a recording outlives the conversation it came from
 * (like a favorite) and never depends on a URI the system may take back.
 */
class CallRecordings(context: Context, private val db: AppDatabase) {
    val dir: File = File(context.filesDir, "calls").apply { mkdirs() }

    fun file(name: String): File = File(dir, name)

    fun observe(): Flow<List<CallRecordingEntity>> = db.callRecordings().observeAll()

    /** One recording, for the page that reads it; null once it is gone. */
    fun observeOne(id: Long): Flow<CallRecordingEntity?> = db.callRecordings().observe(id)

    suspend fun save(
        companionId: Long,
        conversationId: Long,
        callId: Long,
        name: String,
        startedAt: Long,
        durationMs: Long,
        file: String,
    ) = withContext(Dispatchers.IO) {
        db.callRecordings().insert(
            CallRecordingEntity(
                companionId = companionId,
                conversationId = conversationId,
                callId = callId,
                name = name,
                startedAt = startedAt,
                durationMs = durationMs,
                file = file,
            ),
        )
    }

    /** Out of the list at once; the file stays a week so undo still has something to play. */
    suspend fun remove(id: Long) = withContext(Dispatchers.IO) {
        db.callRecordings().setRemoved(id, System.currentTimeMillis())
    }

    suspend fun restore(id: Long) = withContext(Dispatchers.IO) {
        db.callRecordings().setRemoved(id, null)
    }

    /** Forgets what was taken out long ago, file and row together. */
    suspend fun purge() = withContext(Dispatchers.IO) {
        for (entry in db.callRecordings().removedBefore(System.currentTimeMillis() - KEEP_REMOVED_MS)) {
            file(entry.file).delete()
            db.callRecordings().delete(entry.id)
        }
    }

    /** A TA is gone: their recordings go with them. */
    suspend fun deleteFor(companionId: Long) = withContext(Dispatchers.IO) {
        for (entry in db.callRecordings().forCompanion(companionId)) file(entry.file).delete()
        db.callRecordings().deleteFor(companionId)
    }

    companion object {
        /** Long enough that an undo after going back to the list still finds the sound. */
        const val KEEP_REMOVED_MS = 7L * 24 * 60 * 60 * 1000
    }
}
