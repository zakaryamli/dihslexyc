package com.brahmadeo.supertonic.tts.data

import android.content.Context
import android.graphics.Bitmap
import androidx.room.withTransaction
import com.brahmadeo.supertonic.tts.engine.SupertonicEngine
import com.brahmadeo.supertonic.tts.playback.AudioCache
import com.brahmadeo.supertonic.tts.text.ChunkBuilder
import com.brahmadeo.supertonic.tts.text.ChunkDraft
import com.brahmadeo.supertonic.tts.text.TextChunker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Owns documents, their chunks, bookmarks and covers. Every delete cascades to the chunk rows,
 * bookmarks, cover file and the cached audio on disk.
 */
class DocumentRepository(
    private val context: Context,
    private val db: AppDatabase,
    private val audioCache: AudioCache
) {
    val documents = db.documentDao()
    val chunks = db.chunkDao()
    val bookmarks = db.bookmarkDao()
    private val coversDir = File(context.filesDir, "covers").apply { mkdirs() }

    /** Incrementally writes chunks for one document; used by every importer. */
    inner class ChunkWriter(val documentId: Long) {
        private val buffer = ArrayList<DocumentChunkEntity>(BATCH)
        private var index = 0
        val builder = ChunkBuilder { draft -> add(draft) }
        private val sample = StringBuilder()

        private fun add(d: ChunkDraft) {
            buffer += DocumentChunkEntity(
                documentId = documentId,
                chunkIndex = index++,
                displayText = d.displayText,
                ttsText = d.ttsText,
                paragraphBreakAfter = d.paragraphBreakAfter,
                estimatedDurationMs = d.estimatedDurationMs
            )
            if (sample.length < 4000) sample.append(d.displayText).append(' ')
        }

        val needsFlush get() = buffer.size >= BATCH

        suspend fun flush() {
            if (buffer.isEmpty()) return
            val batch = ArrayList(buffer)
            buffer.clear()
            chunks.insertAll(batch)
        }

        suspend fun addParagraph(p: String) {
            builder.addParagraph(p)
            if (needsFlush) flush()
        }

        /** Returns the number of chunks written. */
        suspend fun finish(pageCount: Int = 0): Int {
            builder.finish()
            flush()
            val language = if (sample.isNotBlank()) SupertonicEngine.detectLanguage(sample.toString()) else null
            documents.finishImport(
                documentId, builder.emittedChunks, builder.emittedChars, builder.emittedDurationMs,
                pageCount, language
            )
            return builder.emittedChunks
        }
    }

    suspend fun beginImport(
        title: String,
        authorOrDomain: String?,
        sourceType: SourceType,
        sourceUrlOrPath: String?,
        coverSeed: String?
    ): ChunkWriter = withContext(Dispatchers.IO) {
        val id = documents.insert(
            DocumentEntity(
                title = title.ifBlank { "Untitled" }.take(300),
                authorOrDomain = authorOrDomain,
                sourceType = sourceType,
                sourceUrlOrPath = sourceUrlOrPath,
                coverSeedOrFaviconPath = coverSeed ?: title,
                isImporting = true
            )
        )
        ChunkWriter(id)
    }

    /** Imports already-extracted paragraphs (web pages, pasted text). Returns the document id. */
    suspend fun importParagraphs(
        title: String,
        authorOrDomain: String?,
        sourceType: SourceType,
        sourceUrl: String?,
        paragraphs: List<String>,
        favicon: Bitmap? = null
    ): Long = withContext(Dispatchers.IO) {
        val writer = beginImport(title, authorOrDomain, sourceType, sourceUrl, authorOrDomain ?: title)
        try {
            paragraphs.forEach { writer.addParagraph(it) }
            val count = writer.finish()
            if (count == 0) {
                deleteDocument(writer.documentId)
                throw IllegalArgumentException("No readable text found")
            }
            favicon?.let { saveCover(writer.documentId, it) }
            writer.documentId
        } catch (e: Throwable) {
            withContext(NonCancellable) { deleteDocument(writer.documentId) }
            throw e
        }
    }

    private suspend fun saveCover(docId: Long, bitmap: Bitmap) {
        val file = File(coversDir, "doc_$docId.png")
        runCatching {
            FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val doc = documents.get(docId) ?: return
            documents.update(doc.copy(coverSeedOrFaviconPath = file.absolutePath))
        }
    }

    suspend fun deleteDocument(id: Long) = withContext(Dispatchers.IO) {
        db.withTransaction {
            bookmarks.deleteForDocument(id)
            chunks.deleteForDocument(id)
            documents.delete(id)
        }
        File(coversDir, "doc_$id.png").delete()
        audioCache.deleteForDocument(id)
    }

    suspend fun deleteAll(alsoClearAudio: Boolean) = withContext(Dispatchers.IO) {
        for (id in documents.allIds()) deleteDocument(id)
        coversDir.listFiles()?.forEach { it.delete() }
        if (alsoClearAudio) audioCache.clearAll()
    }

    suspend fun cleanupStaleImports() = withContext(Dispatchers.IO) {
        documents.staleImports().forEach { deleteDocument(it) }
    }

    suspend fun clearAudioCache() = withContext(Dispatchers.IO) {
        audioCache.clearAll()
        chunks.clearAllActualDurations()
    }

    suspend fun rename(id: Long, title: String) = documents.rename(id, title.trim().ifBlank { "Untitled" })

    suspend fun resetProgress(id: Long) = documents.resetProgress(id)

    suspend fun fullTextLength(id: Long): Long = documents.get(id)?.totalCharacters ?: 0

    /** Joins all chunks back into paragraphs (for editing / export). */
    suspend fun fullText(id: Long): String = withContext(Dispatchers.IO) {
        val doc = documents.get(id) ?: return@withContext ""
        val sb = StringBuilder()
        forEachChunkPage(id, doc.totalChunks) { page ->
            for (c in page) {
                sb.append(c.displayText)
                sb.append(if (c.paragraphBreakAfter) "\n\n" else " ")
            }
        }
        sb.toString().trim()
    }

    suspend fun exportText(id: Long, target: File) = withContext(Dispatchers.IO) {
        val doc = documents.get(id) ?: return@withContext
        target.parentFile?.mkdirs()
        target.bufferedWriter().use { w ->
            w.write(doc.title); w.write("\n\n")
            forEachChunkPage(id, doc.totalChunks) { page ->
                for (c in page) {
                    w.write(c.displayText)
                    w.write(if (c.paragraphBreakAfter) "\n\n" else " ")
                }
            }
        }
    }

    private suspend fun forEachChunkPage(id: Long, total: Int, block: (List<ChunkText>) -> Unit) {
        var from = 0
        while (from < total) {
            block(chunks.textRange(id, from, from + 500))
            from += 500
        }
    }

    /** Replaces a document's text, re-chunks it and drops its cached audio. */
    suspend fun replaceText(id: Long, title: String, text: String) = withContext(Dispatchers.IO) {
        val drafts = TextChunker.chunk(text)
        require(drafts.isNotEmpty()) { "No readable text" }
        val language = SupertonicEngine.detectLanguage(text.take(4000))
        db.withTransaction {
            chunks.deleteForDocument(id)
            bookmarks.deleteForDocument(id)
            chunks.insertAll(drafts.mapIndexed { i, d ->
                DocumentChunkEntity(
                    documentId = id, chunkIndex = i, displayText = d.displayText, ttsText = d.ttsText,
                    paragraphBreakAfter = d.paragraphBreakAfter, estimatedDurationMs = d.estimatedDurationMs
                )
            })
            documents.finishImport(
                id, drafts.size, drafts.sumOf { it.displayText.length.toLong() },
                drafts.sumOf { it.estimatedDurationMs }, documents.get(id)?.pageCount ?: 0, language
            )
            documents.rename(id, title.ifBlank { "Untitled" })
            documents.resetProgress(id)
        }
        audioCache.deleteForDocument(id)
    }

    suspend fun toggleBookmark(docId: Long, chunkIndex: Int, label: String, existing: List<BookmarkEntity>) {
        if (existing.any { it.chunkIndex == chunkIndex }) bookmarks.deleteAt(docId, chunkIndex)
        else bookmarks.insert(BookmarkEntity(documentId = docId, chunkIndex = chunkIndex, label = label.take(140)))
    }

    companion object { private const val BATCH = 200 }
}
