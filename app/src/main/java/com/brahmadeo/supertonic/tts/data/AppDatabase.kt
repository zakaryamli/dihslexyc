package com.brahmadeo.supertonic.tts.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface DocumentDao {
    @Query("SELECT * FROM documents WHERE isImporting = 0 ORDER BY COALESCE(lastPlayedAt, createdAt) DESC")
    fun observeLibrary(): Flow<List<DocumentEntity>>

    @Query(
        "SELECT * FROM documents WHERE isImporting = 0 AND isCompleted = 0 AND lastPlayedAt IS NOT NULL " +
            "ORDER BY lastPlayedAt DESC LIMIT 1"
    )
    fun observeContinueListening(): Flow<DocumentEntity?>

    @Query("SELECT * FROM documents WHERE id = :id")
    suspend fun get(id: Long): DocumentEntity?

    @Query("SELECT * FROM documents WHERE id = :id")
    fun observe(id: Long): Flow<DocumentEntity?>

    @Insert
    suspend fun insert(doc: DocumentEntity): Long

    @androidx.room.Update
    suspend fun update(doc: DocumentEntity)

    @Query(
        "UPDATE documents SET lastChunkIndex = :chunk, lastPositionInChunkMs = :pos, progressMs = :progress, " +
            "lastPlayedAt = :playedAt, isCompleted = :completed WHERE id = :id"
    )
    suspend fun updateProgress(id: Long, chunk: Int, pos: Long, progress: Long, playedAt: Long, completed: Boolean)

    @Query("UPDATE documents SET lastVoiceId = :voiceId, lastEngineId = :engineId WHERE id = :id")
    suspend fun updateVoice(id: Long, engineId: String, voiceId: String?)

    @Query("UPDATE documents SET playbackSpeed = :speed WHERE id = :id")
    suspend fun updateSpeed(id: Long, speed: Float)

    @Query("UPDATE documents SET totalEstimatedDurationMs = :total WHERE id = :id")
    suspend fun updateTotalDuration(id: Long, total: Long)

    @Query("UPDATE documents SET title = :title WHERE id = :id")
    suspend fun rename(id: Long, title: String)

    @Query(
        "UPDATE documents SET lastChunkIndex = 0, lastPositionInChunkMs = 0, progressMs = 0, " +
            "isCompleted = 0 WHERE id = :id"
    )
    suspend fun resetProgress(id: Long)

    @Query(
        "UPDATE documents SET totalChunks = :chunks, totalCharacters = :chars, totalEstimatedDurationMs = :duration, " +
            "pageCount = :pages, language = :language, isImporting = 0 WHERE id = :id"
    )
    suspend fun finishImport(id: Long, chunks: Int, chars: Long, duration: Long, pages: Int, language: String?)

    @Query("SELECT id FROM documents WHERE isImporting = 1")
    suspend fun staleImports(): List<Long>

    @Query("SELECT id FROM documents")
    suspend fun allIds(): List<Long>

    @Query("DELETE FROM documents WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface ChunkDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(chunks: List<DocumentChunkEntity>)

    @Query(
        "SELECT chunkIndex, displayText, paragraphBreakAfter FROM document_chunks " +
            "WHERE documentId = :docId AND chunkIndex >= :from AND chunkIndex < :to ORDER BY chunkIndex"
    )
    suspend fun textRange(docId: Long, from: Int, to: Int): List<ChunkText>

    @Query(
        "SELECT chunkIndex, ttsText, COALESCE(actualDurationMs, estimatedDurationMs) AS duration FROM document_chunks " +
            "WHERE documentId = :docId AND chunkIndex >= :from AND chunkIndex < :to ORDER BY chunkIndex"
    )
    suspend fun playRange(docId: Long, from: Int, to: Int): List<ChunkPlayInfo>

    @Query("SELECT * FROM document_chunks WHERE documentId = :docId AND chunkIndex = :index")
    suspend fun get(docId: Long, index: Int): DocumentChunkEntity?

    @Query(
        "SELECT chunkIndex, estimatedDurationMs, actualDurationMs FROM document_chunks " +
            "WHERE documentId = :docId ORDER BY chunkIndex"
    )
    suspend fun durations(docId: Long): List<ChunkDuration>

    @Query("UPDATE document_chunks SET actualDurationMs = :ms WHERE documentId = :docId AND chunkIndex = :index")
    suspend fun setActualDuration(docId: Long, index: Int, ms: Long)

    @Query("UPDATE document_chunks SET actualDurationMs = NULL WHERE documentId = :docId")
    suspend fun clearActualDurations(docId: Long)

    @Query("UPDATE document_chunks SET actualDurationMs = NULL")
    suspend fun clearAllActualDurations()

    @Query("DELETE FROM document_chunks WHERE documentId = :docId")
    suspend fun deleteForDocument(docId: Long)

    @Query("SELECT COUNT(*) FROM document_chunks WHERE documentId = :docId")
    suspend fun count(docId: Long): Int
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks WHERE documentId = :docId ORDER BY chunkIndex")
    fun observe(docId: Long): Flow<List<BookmarkEntity>>

    @Insert
    suspend fun insert(bookmark: BookmarkEntity): Long

    @Query("DELETE FROM bookmarks WHERE documentId = :docId AND chunkIndex = :chunk")
    suspend fun deleteAt(docId: Long, chunk: Int)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM bookmarks WHERE documentId = :docId")
    suspend fun deleteForDocument(docId: Long)
}

@Dao
interface VoiceMetaDao {
    @Query("SELECT * FROM voices_meta")
    fun observeAll(): Flow<List<VoiceMetaEntity>>

    @Query("SELECT * FROM voices_meta WHERE voiceKey = :key")
    suspend fun get(key: String): VoiceMetaEntity?

    @Upsert
    suspend fun upsert(meta: VoiceMetaEntity)
}

@Dao
interface StatsDao {
    @Query("SELECT * FROM monthly_stats WHERE yearMonth = :yearMonth")
    fun observe(yearMonth: String): Flow<MonthlyStatsEntity?>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfMissing(row: MonthlyStatsEntity)

    @Query(
        "UPDATE monthly_stats SET listenedSeconds = listenedSeconds + :seconds, updatedAt = :now " +
            "WHERE yearMonth = :yearMonth"
    )
    suspend fun add(yearMonth: String, seconds: Long, now: Long)

    @Query("UPDATE monthly_stats SET listenedSeconds = 0, updatedAt = :now WHERE yearMonth = :yearMonth")
    suspend fun reset(yearMonth: String, now: Long)

    @Query("UPDATE monthly_stats SET goalSeconds = :goal WHERE yearMonth = :yearMonth")
    suspend fun setGoal(yearMonth: String, goal: Long)

    @Transaction
    suspend fun addSeconds(yearMonth: String, seconds: Long, goalSeconds: Long) {
        insertIfMissing(MonthlyStatsEntity(yearMonth, 0, goalSeconds))
        add(yearMonth, seconds, System.currentTimeMillis())
    }
}

@Database(
    entities = [
        DocumentEntity::class,
        DocumentChunkEntity::class,
        BookmarkEntity::class,
        VoiceMetaEntity::class,
        MonthlyStatsEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun documentDao(): DocumentDao
    abstract fun chunkDao(): ChunkDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun voiceMetaDao(): VoiceMetaDao
    abstract fun statsDao(): StatsDao
}
