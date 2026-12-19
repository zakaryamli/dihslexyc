package com.brahmadeo.supertonic.tts.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class SourceType { WEB, PDF, PASTE }

@Entity(
    tableName = "documents",
    indices = [Index("lastPlayedAt"), Index("createdAt")]
)
data class DocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val authorOrDomain: String?,
    val sourceType: SourceType,
    val sourceUrlOrPath: String?,
    /** Absolute path of a saved favicon PNG, or a seed string for the generated monogram cover. */
    val coverSeedOrFaviconPath: String?,
    val pageCount: Int = 0,
    val language: String? = null,
    val totalChunks: Int = 0,
    val totalCharacters: Long = 0,
    val totalEstimatedDurationMs: Long = 0,
    val lastChunkIndex: Int = 0,
    val lastPositionInChunkMs: Long = 0,
    /** Elapsed time from the start of the document at the last save (drives % and "mins left"). */
    val progressMs: Long = 0,
    val lastVoiceId: String? = null,
    val lastEngineId: String? = null,
    val playbackSpeed: Float = 1f,
    val createdAt: Long = System.currentTimeMillis(),
    val lastPlayedAt: Long? = null,
    val isCompleted: Boolean = false,
    /** True while a PDF/web import is still writing chunks; hidden from the library. */
    val isImporting: Boolean = false
) {
    val progressFraction: Float
        get() = if (totalEstimatedDurationMs <= 0) 0f
        else (progressMs.toFloat() / totalEstimatedDurationMs).coerceIn(0f, 1f)
    val remainingMs: Long get() = (totalEstimatedDurationMs - progressMs).coerceAtLeast(0)
    val isFinished: Boolean get() = isCompleted || progressFraction >= 0.98f
}

@Entity(
    tableName = "document_chunks",
    foreignKeys = [ForeignKey(
        entity = DocumentEntity::class,
        parentColumns = ["id"],
        childColumns = ["documentId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index(value = ["documentId", "chunkIndex"], unique = true)]
)
data class DocumentChunkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val documentId: Long,
    val chunkIndex: Int,
    val displayText: String,
    val ttsText: String,
    val paragraphBreakAfter: Boolean,
    val estimatedDurationMs: Long,
    val actualDurationMs: Long? = null
)

@Entity(
    tableName = "bookmarks",
    foreignKeys = [ForeignKey(
        entity = DocumentEntity::class,
        parentColumns = ["id"],
        childColumns = ["documentId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index("documentId")]
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val documentId: Long,
    val chunkIndex: Int,
    val label: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "voices_meta")
data class VoiceMetaEntity(
    @PrimaryKey val voiceKey: String, // "engineId:voiceId"
    val customAlias: String? = null,
    val isFavorite: Boolean = false,
    val lastUsedAt: Long? = null
)

@Entity(tableName = "monthly_stats")
data class MonthlyStatsEntity(
    @PrimaryKey val yearMonth: String, // e.g. "2026-12"
    val listenedSeconds: Long = 0,
    val goalSeconds: Long = 0,
    val updatedAt: Long = System.currentTimeMillis()
)

/** Lightweight projections so large documents never load every chunk's text. */
data class ChunkText(
    val chunkIndex: Int,
    val displayText: String,
    val paragraphBreakAfter: Boolean
)

data class ChunkPlayInfo(
    val chunkIndex: Int,
    val ttsText: String,
    @ColumnInfo(name = "duration") val durationMs: Long
)

data class ChunkDuration(
    val chunkIndex: Int,
    val estimatedDurationMs: Long,
    val actualDurationMs: Long?
)
