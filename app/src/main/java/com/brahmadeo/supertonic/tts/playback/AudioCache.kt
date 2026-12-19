package com.brahmadeo.supertonic.tts.playback

import android.content.Context
import com.brahmadeo.supertonic.tts.engine.Wav
import java.io.File
import java.security.MessageDigest

/**
 * Disk cache of synthesized chunks (`cacheDir/tts_chunks`). Nothing PCM-sized is kept on the heap;
 * the player streams these files.
 *
 * File name: `d<docId>_c<chunkIndex>_<sha256(doc|chunk|engine|voice|lang|steps|signature|textHash)>.wav`.
 * The prefix lets a document's audio be deleted without a lookup table; the hash guarantees that
 * changing voice, engine, language, steps or any audio-affecting setting never serves stale audio,
 * while playback speed stays free (it is applied by the player).
 */
class AudioCache(context: Context) {
    val dir = File(context.cacheDir, "tts_chunks").apply { mkdirs() }
    private val silence = File(dir, "_silence.wav")

    data class Config(
        val engineId: String,
        val voiceId: String,
        val language: String?,
        val steps: Int,
        val signature: String
    )

    fun fileFor(docId: Long, chunkIndex: Int, ttsText: String, config: Config): File {
        val raw = "$docId|$chunkIndex|${config.engineId}|${config.voiceId}|${config.language}|" +
            "${config.steps}|${config.signature}|${sha256(ttsText)}"
        return File(dir, "d${docId}_c${chunkIndex}_${sha256(raw).take(24)}.wav")
    }

    fun failedMarker(file: File) = File(file.path + FAILED_SUFFIX)
    fun partFile(file: File) = File(file.path + ".part")

    fun silenceFile(): File {
        if (!silence.exists()) Wav.writeSilence(silence, 400)
        return silence
    }

    fun sizeBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L

    /** Evicts least-recently-used chunks beyond [maxBytes], never touching [protectedPaths]. */
    @Synchronized
    fun enforceLimit(maxBytes: Long, protectedPaths: Set<String>) {
        val files = dir.listFiles { f -> f.name.endsWith(".wav") && f != silence } ?: return
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= maxBytes) break
            if (f.absolutePath in protectedPaths) continue
            val len = f.length()
            if (f.delete()) total -= len
        }
    }

    fun deleteForDocument(docId: Long) {
        val prefix = "d${docId}_"
        dir.listFiles { f -> f.name.startsWith(prefix) }?.forEach { it.delete() }
    }

    fun clearFailedMarkers(docId: Long) {
        val prefix = "d${docId}_"
        dir.listFiles { f -> f.name.startsWith(prefix) && f.name.endsWith(FAILED_SUFFIX) }?.forEach { it.delete() }
    }

    fun clearAll() {
        dir.listFiles()?.forEach { if (it != silence) it.delete() }
    }

    companion object {
        const val FAILED_SUFFIX = ".failed"

        fun sha256(s: String): String {
            val bytes = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
