package com.brahmadeo.supertonic.tts.playback

import android.util.Log
import com.brahmadeo.supertonic.tts.data.ChunkDao
import com.brahmadeo.supertonic.tts.data.SettingsRepository
import com.brahmadeo.supertonic.tts.engine.EngineNotReadyException
import com.brahmadeo.supertonic.tts.engine.SynthRequest
import com.brahmadeo.supertonic.tts.engine.TtsEngine
import com.brahmadeo.supertonic.tts.engine.TtsEngineRegistry
import com.brahmadeo.supertonic.tts.engine.audioSignature
import com.brahmadeo.supertonic.tts.engine.resolveOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Producer side of the streaming pipeline.
 *
 * - Exactly one inference runs at a time, on a dedicated low-priority thread, so the UI keeps its
 *   frame rate and two ONNX sessions never compete for RAM.
 * - [focus] rebuilds the priority queue `[i, i+1 … i+lookahead]` and bumps [generationEpoch];
 *   queued work for the old position is dropped instantly.
 * - A native call already running when the focus moves is allowed to finish. Its file is kept:
 *   the cache key already encodes voice/engine/settings, so it is never served for a different
 *   configuration, and jumping back to it is instant.
 * - Failures are retried once with sanitized text; a second failure writes a `.failed` marker,
 *   which the player turns into a short silence so long-form listening never freezes.
 */
class SynthesisCoordinator(
    private val registry: TtsEngineRegistry,
    private val settings: SettingsRepository,
    private val chunkDao: ChunkDao,
    private val cache: AudioCache,
    scope: CoroutineScope
) {
    data class Session(
        val documentId: Long,
        val config: AudioCache.Config,
        val totalChunks: Int
    )

    sealed interface Event {
        data class ChunkReady(val documentId: Long, val index: Int, val durationMs: Long) : Event
        data class ChunkFailed(val documentId: Long, val index: Int, val message: String) : Event
        data class EngineUnavailable(val message: String) : Event
    }

    data class WorkState(val documentId: Long = -1, val synthesizingIndex: Int? = null)

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 64)
    val events: SharedFlow<Event> = _events
    private val _work = MutableStateFlow(WorkState())
    val work: StateFlow<WorkState> = _work

    val generationEpoch = AtomicLong()
    /** Paths the LRU eviction must keep (current-2 … current+lookahead), set by the player. */
    val protectedPaths: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val lock = Any()
    private var session: Session? = null
    private val queue = ArrayDeque<Int>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "tts-synth").apply {
            priority = Thread.NORM_PRIORITY - 1
            isDaemon = true
        }
    }.asCoroutineDispatcher()

    init {
        scope.launch(worker) { workerLoop() }
    }

    /** The audio configuration that applies right now for a document in [documentLanguage]. */
    fun currentConfig(documentLanguage: String?): AudioCache.Config {
        val s = settings.current
        val engine = registry.getOrDefault(s.activeEngineId)
        val options = engine.resolveOptions(s.optionsFor(engine.engineId))
        val voice = s.voiceFor(engine.engineId, s.fixedLanguage) ?: engine.defaultVoiceId() ?: ""
        return AudioCache.Config(
            engineId = engine.engineId,
            voiceId = voice,
            // A fixed reading language (the quick switch in Voices) overrides auto-detection.
            language = s.fixedLanguage ?: engine.resolveLanguage(options, documentLanguage),
            steps = options["steps"]?.toIntOrNull() ?: 0,
            signature = engine.audioSignature(options)
        )
    }

    fun focus(newSession: Session, index: Int) {
        val lookahead = settings.current.lookaheadChunks
        generationEpoch.incrementAndGet()
        synchronized(lock) {
            session = newSession
            queue.clear()
            val end = minOf(newSession.totalChunks, index + 1 + lookahead)
            for (i in index.coerceAtLeast(0) until end) queue.addLast(i)
        }
        wake.trySend(Unit)
    }

    fun stop() {
        generationEpoch.incrementAndGet()
        synchronized(lock) {
            session = null
            queue.clear()
        }
    }

    private suspend fun workerLoop() {
        while (true) {
            val task = synchronized(lock) {
                val s = session
                val idx = queue.removeFirstOrNull()
                if (s == null || idx == null) null else s to idx
            }
            if (task == null) {
                wake.receive()
                continue
            }
            try {
                synthesizeChunk(task.first, task.second)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "Worker error on chunk ${task.second}", t)
            }
        }
    }

    private suspend fun synthesizeChunk(s: Session, index: Int) {
        val chunk = chunkDao.get(s.documentId, index) ?: return
        val file = cache.fileFor(s.documentId, index, chunk.ttsText, s.config)
        if (file.exists() || cache.failedMarker(file).exists()) return
        val engine = registry[s.config.engineId] ?: return
        val options = engine.resolveOptions(settings.current.optionsFor(engine.engineId))

        _work.value = WorkState(s.documentId, index)
        try {
            var lastError: Throwable? = null
            for (attempt in 0..1) {
                val text = if (attempt == 0) chunk.ttsText else sanitize(chunk.ttsText)
                val part = cache.partFile(file)
                try {
                    val result = engine.synthesizeToFile(
                        SynthRequest(text, s.config.voiceId, s.config.language, s.config.steps, part, options)
                    )
                    if (!part.renameTo(file)) {
                        part.copyTo(file, overwrite = true)
                        part.delete()
                    }
                    chunkDao.setActualDuration(s.documentId, index, result.durationMs)
                    _events.tryEmit(Event.ChunkReady(s.documentId, index, result.durationMs))
                    cache.enforceLimit(settings.current.cacheLimitMb * 1024L * 1024L, protectedPaths)
                    return
                } catch (e: CancellationException) {
                    part.delete()
                    throw e
                } catch (e: EngineNotReadyException) {
                    part.delete()
                    stop()
                    _events.tryEmit(Event.EngineUnavailable(e.message ?: "Engine not ready"))
                    return
                } catch (e: Throwable) {
                    part.delete()
                    lastError = e
                    Log.w(TAG, "Synthesis failed for chunk $index (attempt ${attempt + 1})", e)
                }
            }
            runCatching { cache.failedMarker(file).createNewFile() }
            _events.tryEmit(Event.ChunkFailed(s.documentId, index, lastError?.message ?: "Synthesis failed"))
        } finally {
            _work.value = WorkState(s.documentId, null)
        }
    }

    /** Synthesizes a short sample on the same single worker, so it never overlaps chunk inference. */
    suspend fun synthesizePreview(engine: TtsEngine, voiceId: String, text: String, language: String?): File =
        withContext(worker) {
            val options = engine.resolveOptions(settings.current.optionsFor(engine.engineId))
            val lang = settings.current.fixedLanguage ?: engine.resolveLanguage(options, language)
            val key = AudioCache.sha256("${engine.engineId}|$voiceId|$lang|${engine.audioSignature(options)}|${options["steps"]}|$text")
            val dir = File(cache.dir.parentFile, "voice_previews").apply { mkdirs() }
            val out = File(dir, key.take(24) + ".wav")
            if (out.exists()) return@withContext out
            val part = File(out.path + ".part")
            try {
                engine.synthesizeToFile(SynthRequest(text, voiceId, lang, 0, part, options))
                if (!part.renameTo(out)) { part.copyTo(out, true); part.delete() }
            } finally {
                part.delete()
            }
            out
        }

    fun retry(file: File) {
        cache.failedMarker(file).delete()
    }

    private fun sanitize(text: String) = text
        .replace(Regex("[^\\p{L}\\p{N}\\s.,!?'’\\-]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .ifEmpty { "." }

    companion object { private const val TAG = "SynthesisCoordinator" }
}
