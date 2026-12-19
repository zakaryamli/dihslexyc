@file:OptIn(UnstableApi::class)

package com.brahmadeo.supertonic.tts.playback

import android.content.ComponentCallbacks2
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.brahmadeo.supertonic.tts.data.DocumentEntity
import com.brahmadeo.supertonic.tts.data.DocumentRepository
import com.brahmadeo.supertonic.tts.data.SettingsRepository
import com.brahmadeo.supertonic.tts.data.SourceType
import com.brahmadeo.supertonic.tts.engine.TtsEngineRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/** Spec state machine exposed to the UI. */
sealed interface PlayerUiState {
    data object Idle : PlayerUiState
    data class Buffering(val documentId: Long, val chunkIndex: Int) : PlayerUiState
    data class Playing(
        val documentId: Long,
        val chunkIndex: Int,
        val positionInChunkMs: Long,
        val durationMs: Long,
        val bufferedAheadRange: IntRange
    ) : PlayerUiState
    data class Paused(val documentId: Long, val chunkIndex: Int, val positionInChunkMs: Long) : PlayerUiState
    data class Error(val chunkIndex: Int, val reason: String, val recoverable: Boolean) : PlayerUiState
    data class Completed(val documentId: Long) : PlayerUiState
}

enum class PlayStatus { IDLE, BUFFERING, PLAYING, PAUSED, ERROR, COMPLETED }

/** Everything the player screens render, refreshed ~10×/s while audio is moving. */
data class PlaybackSnapshot(
    val status: PlayStatus = PlayStatus.IDLE,
    val documentId: Long = -1,
    val title: String = "",
    val subtitle: String = "",
    val cover: String? = null,
    val sourceType: SourceType = SourceType.PASTE,
    val sourceUrl: String? = null,
    val totalChunks: Int = 0,
    val chunkIndex: Int = 0,
    val positionInChunkMs: Long = 0,
    val chunkDurationMs: Long = 0,
    val elapsedMs: Long = 0,
    val totalMs: Long = 0,
    val hasEstimates: Boolean = true,
    val bufferedUntilChunk: Int = 0,
    val bufferedUntilMs: Long = 0,
    val speed: Float = 1f,
    val failedChunks: Set<Int> = emptySet(),
    val synthesizingChunk: Int? = null,
    /** Chunk the player is waiting on while [status] is BUFFERING. */
    val bufferingChunk: Int? = null,
    val errorMessage: String? = null,
    val errorRecoverable: Boolean = true,
    val sleepEndsAtElapsed: Long? = null,
    val sleepAtChunkEnd: Boolean = false,
    val engineId: String = "",
    val voiceId: String = ""
) {
    val hasDocument get() = documentId >= 0
    val isPlayingOrBuffering get() = status == PlayStatus.PLAYING || status == PlayStatus.BUFFERING
}

/**
 * Consumer side of the pipeline: owns the ExoPlayer and its playlist window.
 *
 * The playlist holds a sliding window of chunk WAV URIs (2 behind, ~30 ahead). Items whose audio
 * is not synthesized yet are still in the playlist; [WaitingFileDataSource] makes ExoPlayer
 * buffer on them until the file exists. Speed is applied with [PlaybackParameters] (Sonic
 * time-stretch, pitch preserved) so it never triggers re-synthesis.
 */
@OptIn(FlowPreview::class)
class PlaybackEngine(
    private val context: Context,
    private val repo: DocumentRepository,
    private val coordinator: SynthesisCoordinator,
    private val cache: AudioCache,
    private val settings: SettingsRepository,
    private val registry: TtsEngineRegistry,
    private val listening: ListeningTracker,
    private val scope: CoroutineScope // main-thread scope
) {
    private val _state = MutableStateFlow(PlaybackSnapshot())
    val state: StateFlow<PlaybackSnapshot> = _state

    val uiState: StateFlow<PlayerUiState> = _state.map { s ->
        when (s.status) {
            PlayStatus.IDLE -> PlayerUiState.Idle
            PlayStatus.BUFFERING -> PlayerUiState.Buffering(s.documentId, s.bufferingChunk ?: s.chunkIndex)
            PlayStatus.PLAYING -> PlayerUiState.Playing(
                s.documentId, s.chunkIndex, s.positionInChunkMs, s.chunkDurationMs,
                s.chunkIndex until s.bufferedUntilChunk.coerceAtLeast(s.chunkIndex)
            )
            PlayStatus.PAUSED -> PlayerUiState.Paused(s.documentId, s.chunkIndex, s.positionInChunkMs)
            PlayStatus.ERROR -> PlayerUiState.Error(s.chunkIndex, s.errorMessage ?: "Error", s.errorRecoverable)
            PlayStatus.COMPLETED -> PlayerUiState.Completed(s.documentId)
        }
    }.stateIn(scope, SharingStarted.Eagerly, PlayerUiState.Idle)

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** One-off user-facing notices (toasts/snackbars). */
    val messages: SharedFlow<String> = _messages

    // --- document session state (main thread only) ---
    private var doc: DocumentEntity? = null
    private var session: SynthesisCoordinator.Session? = null
    private var durations = LongArray(0)
    private var actual = BooleanArray(0)
    private var prefix = LongArray(1)
    private var prefixDirty = true
    private var estimatesRemaining = true
    private var windowStart = 0
    private val windowPaths = HashMap<Int, String>()
    private var currentChunk = 0
    private var completed = false
    private var errorMessage: String? = null
    private var errorRecoverable = true
    private val failed = HashSet<Int>()
    private var startToken = 0L
    private var extending = false
    private val playlistEpoch = AtomicLong()

    private var tickerJob: Job? = null
    private var idleUnloadJob: Job? = null
    private var sleepJob: Job? = null
    private var sleepEndsAt: Long? = null
    private var persistTotalJob: Job? = null
    private var lastTick = 0L
    private var lastPersist = 0L

    val player: ExoPlayer by lazy { buildPlayer() }

    /** What the MediaSession (notification, lock screen, Bluetooth) controls. */
    val sessionPlayer: Player by lazy { SessionPlayer(player) }

    private fun buildPlayer(): ExoPlayer {
        val dataSourceFactory = DataSource.Factory {
            WaitingFileDataSource(cache, playlistEpoch, playlistEpoch.get())
        }
        val loadControl = DefaultLoadControl.Builder()
            // Local files: start as soon as anything is decodable, keep up to 30 s queued.
            .setBufferDurationsMs(2_000, 30_000, 100, 100)
            .build()
        return ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setLoadControl(loadControl)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                /* handleAudioFocus = */ true
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
            .also { it.addListener(listener) }
    }

    // ------------------------------------------------------------------ public API

    fun openDocument(documentId: Long, startChunk: Int? = null, autoplay: Boolean = true) {
        scope.launch {
            if (doc?.id == documentId && startChunk == null) {
                if (autoplay) play()
                return@launch
            }
            persistProgress()
            val d = withContext(Dispatchers.IO) { repo.documents.get(documentId) } ?: return@launch
            val rows = withContext(Dispatchers.IO) { repo.chunks.durations(documentId) }
            if (rows.isEmpty()) {
                _messages.tryEmit("This item has no readable text.")
                return@launch
            }
            val n = rows.size
            durations = LongArray(n) { rows[it].actualDurationMs ?: rows[it].estimatedDurationMs }
            actual = BooleanArray(n) { rows[it].actualDurationMs != null }
            prefixDirty = true
            withContext(Dispatchers.IO) { cache.clearFailedMarkers(documentId) }
            failed.clear()
            completed = false
            errorMessage = null
            doc = d
            val config = coordinator.currentConfig(d.language)
            session = SynthesisCoordinator.Session(documentId, config, n)
            val start = when {
                startChunk != null -> startChunk.coerceIn(0, n - 1)
                d.isCompleted -> 0
                else -> d.lastChunkIndex.coerceIn(0, n - 1)
            }
            val offset = if (startChunk == null && !d.isCompleted) d.lastPositionInChunkMs else 0L
            val speed = if (d.lastPlayedAt == null) settings.current.defaultSpeed else d.playbackSpeed
            player.playbackParameters = PlaybackParameters(speed.coerceIn(0.5f, 3f))
            withContext(Dispatchers.IO) {
                repo.documents.updateProgress(d.id, start, offset, d.progressMs, System.currentTimeMillis(), false)
                repo.documents.updateVoice(d.id, config.engineId, config.voiceId)
            }
            startAt(start, offset, autoplay)
        }
    }

    fun play() {
        val d = doc
        if (d == null) {
            // Media button / notification "play" after process restart: resume the last item.
            scope.launch {
                val last = withContext(Dispatchers.IO) { repo.documents.observeContinueListening().first() }
                if (last != null) openDocument(last.id)
            }
            return
        }
        cancelIdleUnload()
        when {
            completed -> {
                completed = false
                startAt(0, 0, true)
            }
            errorMessage != null || player.playerError != null || player.playbackState == Player.STATE_IDLE -> {
                errorMessage = null
                startAt(currentChunk, positionInChunk(), true)
            }
            player.playbackState == Player.STATE_ENDED -> startAt(currentChunk, 0, true)
            else -> player.play()
        }
        publish()
    }

    fun pause() {
        if (doc == null) return
        player.pause()
        listening.flush()
        persistProgress()
        scheduleIdleUnload()
        publish()
    }

    fun togglePlayPause() {
        val s = _state.value
        if (s.status == PlayStatus.PLAYING || (s.status == PlayStatus.BUFFERING && player.playWhenReady)) pause() else play()
    }

    fun stop() {
        persistProgress()
        listening.flush()
        startToken++
        playlistEpoch.incrementAndGet()
        player.stop()
        player.clearMediaItems()
        coordinator.stop()
        cancelSleepTimer()
        doc = null
        session = null
        windowPaths.clear()
        coordinator.protectedPaths.clear()
        tickerJob?.cancel()
        _state.value = PlaybackSnapshot()
        scheduleIdleUnload()
    }

    /** Jump to the start (or [offsetMs]) of chunk [index]. */
    fun seekToChunk(index: Int, offsetMs: Long = 0) {
        val n = durations.size
        if (doc == null || n == 0) return
        val target = index.coerceIn(0, n - 1)
        val keepPlaying = player.playWhenReady || completed
        completed = false
        errorMessage = null
        if (target in windowStart until windowStart + player.mediaItemCount && player.playerError == null &&
            player.playbackState != Player.STATE_IDLE
        ) {
            player.seekTo(target - windowStart, offsetMs)
            if (keepPlaying) player.play()
            onChunkChanged(target)
        } else {
            startAt(target, offsetMs, keepPlaying)
        }
    }

    /** Seek to an absolute position in the whole document. */
    fun seekToGlobal(ms: Long) {
        val n = durations.size
        if (n == 0) return
        ensurePrefix()
        val clamped = ms.coerceIn(0, prefix[n] - 1)
        var lo = 0
        var hi = n - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (prefix[mid] <= clamped) lo = mid else hi = mid - 1
        }
        seekToChunk(lo, (clamped - prefix[lo]).coerceAtLeast(0))
    }

    /** Chunk containing absolute position [ms] (used by the scrubber preview). */
    fun chunkAtGlobal(ms: Long): Int {
        val n = durations.size
        if (n == 0) return 0
        ensurePrefix()
        var lo = 0
        var hi = n - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (prefix[mid] <= ms) lo = mid else hi = mid - 1
        }
        return lo
    }

    fun rewind(ms: Long = 15_000) = seekToGlobal((elapsed() - ms).coerceAtLeast(0))

    fun forward(ms: Long = 30_000) {
        ensurePrefix()
        val target = elapsed() + ms
        if (target >= prefix[durations.size]) nextChunk() else seekToGlobal(target)
    }

    fun previousChunk() {
        if (positionInChunk() > 2_500) seekToChunk(currentChunk) else seekToChunk(currentChunk - 1)
    }

    fun nextChunk() {
        if (currentChunk < durations.size - 1) seekToChunk(currentChunk + 1)
    }

    fun setSpeed(speed: Float) {
        val s = (Math.round(speed * 100) / 100f).coerceIn(0.5f, 3f)
        player.playbackParameters = PlaybackParameters(s) // pitch-preserving time-stretch
        settings.setDefaultSpeed(s)
        doc?.let { d ->
            doc = d.copy(playbackSpeed = s)
            scope.launch(Dispatchers.IO) { repo.documents.updateSpeed(d.id, s) }
        }
        publish()
    }

    fun setSleepTimer(minutes: Int) {
        cancelSleepTimer()
        val end = SystemClock.elapsedRealtime() + minutes * 60_000L
        sleepEndsAt = end
        sleepJob = scope.launch {
            while (isActive && SystemClock.elapsedRealtime() < end) {
                delay(1_000)
                publish()
            }
            sleepEndsAt = null
            pause()
            _messages.tryEmit("Sleep timer ended")
        }
        publish()
    }

    fun setSleepAtEndOfChunk() {
        cancelSleepTimer()
        player.pauseAtEndOfMediaItems = true
        publish()
    }

    fun cancelSleepTimer() {
        sleepJob?.cancel()
        sleepJob = null
        sleepEndsAt = null
        player.pauseAtEndOfMediaItems = false
        publish()
    }

    /** Clears a failed chunk and plays it again. */
    fun retryChunk(index: Int) {
        val s = session ?: return
        val path = windowPaths[index]
        scope.launch {
            if (path != null) coordinator.retry(File(path))
            else withContext(Dispatchers.IO) { cache.clearFailedMarkers(s.documentId) }
            failed.remove(index)
            startAt(index, 0, true)
        }
    }

    fun retryAllFailed() {
        val first = failed.minOrNull() ?: return
        scope.launch {
            withContext(Dispatchers.IO) { doc?.let { cache.clearFailedMarkers(it.id) } }
            failed.clear()
            startAt(first, 0, true)
        }
    }

    fun onDocumentDeleted(id: Long) {
        if (doc?.id == id) stop()
    }

    fun onDocumentsCleared() = stop()

    fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND && !player.isPlaying &&
            !(player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
        ) {
            unloadModels()
        }
    }

    fun currentDocumentId(): Long? = doc?.id

    // ------------------------------------------------------------------ internals

    private fun startAt(chunk: Int, offsetMs: Long, playWhenReady: Boolean) {
        val d = doc ?: return
        val s = session ?: return
        val n = durations.size
        if (n == 0) return
        val target = chunk.coerceIn(0, n - 1)
        val token = ++startToken
        cancelIdleUnload()
        scope.launch {
            val from = (target - BEHIND).coerceAtLeast(0)
            val to = (target + AHEAD + 1).coerceAtMost(n)
            playlistEpoch.incrementAndGet()
            val paths = HashMap<Int, String>()
            val items = buildItems(d, s, from, to, paths)
            if (token != startToken || items.isEmpty()) return@launch
            windowStart = from
            windowPaths.clear()
            windowPaths.putAll(paths)
            currentChunk = target
            completed = false
            player.setMediaItems(items, target - from, offsetMs.coerceAtLeast(0))
            player.prepare()
            player.playWhenReady = playWhenReady
            coordinator.focus(s, target)
            updateProtectedPaths()
            ensureTicker()
            publish()
        }
    }

    private suspend fun buildItems(
        d: DocumentEntity,
        s: SynthesisCoordinator.Session,
        from: Int,
        to: Int,
        paths: MutableMap<Int, String>
    ): List<MediaItem> {
        val infos = withContext(Dispatchers.IO) { repo.chunks.playRange(d.id, from, to) }
        val artwork = d.coverSeedOrFaviconPath?.takeIf { it.startsWith("/") && File(it).exists() }
            ?.let { Uri.fromFile(File(it)) }
        return infos.map { info ->
            val file = cache.fileFor(d.id, info.chunkIndex, info.ttsText, s.config)
            paths[info.chunkIndex] = file.absolutePath
            val meta = MediaMetadata.Builder()
                .setTitle(d.title)
                .setArtist(d.authorOrDomain ?: sourceLabel(d))
                .setAlbumTitle(d.title)
                .apply { if (artwork != null) setArtworkUri(artwork) }
                .build()
            MediaItem.Builder()
                .setMediaId("${d.id}:${info.chunkIndex}")
                .setUri(Uri.fromFile(file))
                .setMediaMetadata(meta)
                .build()
        }
    }

    private fun sourceLabel(d: DocumentEntity) = when (d.sourceType) {
        SourceType.WEB -> "Web"
        SourceType.PDF -> "PDF"
        SourceType.PASTE -> "Pasted text"
    }

    private fun onChunkChanged(index: Int) {
        if (index == currentChunk && _state.value.chunkIndex == index) {
            publish()
            return
        }
        currentChunk = index
        session?.let { coordinator.focus(it, index) }
        updateProtectedPaths()
        persistProgress()
        maybeExtendWindow()
        trimBehind()
        publish()
    }

    private fun maybeExtendWindow() {
        val d = doc ?: return
        val s = session ?: return
        val windowEnd = windowStart + player.mediaItemCount
        if (extending || windowEnd >= durations.size || windowEnd - currentChunk > EXTEND_THRESHOLD) return
        extending = true
        val token = startToken
        scope.launch {
            try {
                val paths = HashMap<Int, String>()
                val items = buildItems(d, s, windowEnd, (windowEnd + EXTEND_BY).coerceAtMost(durations.size), paths)
                if (token == startToken && windowStart + player.mediaItemCount == windowEnd) {
                    windowPaths.putAll(paths)
                    player.addMediaItems(items)
                    if (player.playbackState == Player.STATE_ENDED) {
                        player.seekTo(windowEnd - windowStart, 0)
                        player.play()
                    }
                }
            } finally {
                extending = false
            }
        }
    }

    private fun trimBehind() {
        val removable = currentChunk - windowStart - BEHIND
        if (removable >= TRIM_BATCH) {
            player.removeMediaItems(0, removable)
            for (i in windowStart until windowStart + removable) windowPaths.remove(i)
            windowStart += removable
        }
    }

    private fun updateProtectedPaths() {
        val k = settings.current.lookaheadChunks
        val keep = windowPaths.filterKeys { it in (currentChunk - 2)..(currentChunk + k) }.values
        coordinator.protectedPaths.clear()
        coordinator.protectedPaths.addAll(keep)
    }

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val idx = mediaItem?.mediaId?.substringAfter(':')?.toIntOrNull() ?: return
            onChunkChanged(idx)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                val windowEnd = windowStart + player.mediaItemCount
                if (windowEnd >= durations.size && doc != null) {
                    completed = true
                    persistProgress()
                    listening.flush()
                    scheduleIdleUnload()
                } else {
                    maybeExtendWindow()
                }
            }
            ensureTicker()
            publish()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            lastTick = SystemClock.elapsedRealtime()
            if (!isPlaying) listening.flush()
            ensureTicker()
            publish()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                // "Sleep at end of chunk" fired.
                player.pauseAtEndOfMediaItems = false
                persistProgress()
                scheduleIdleUnload()
            }
            ensureTicker()
            publish()
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e(TAG, "Player error on chunk $currentChunk", error)
            errorMessage = "Playback failed (${error.errorCodeName}). Tap play to retry."
            errorRecoverable = true
            publish()
        }
    }

    init {
        scope.launch {
            coordinator.events.collect { onCoordinatorEvent(it) }
        }
        scope.launch {
            coordinator.work.collect { w ->
                if (w.documentId == doc?.id) publish()
            }
        }
        // Voice / engine / quality changes: re-synthesize from the current sentence.
        scope.launch {
            settings.settings
                .map { s ->
                    val engine = s.activeEngineId
                    listOf(engine, s.voiceFor(engine, s.fixedLanguage), s.optionsFor(engine).toString(), s.lookaheadChunks, s.readingLanguage)
                }
                .distinctUntilChanged()
                .drop(1)
                .debounce(350)
                .collect { applyConfigChange() }
        }
    }

    private fun onCoordinatorEvent(e: SynthesisCoordinator.Event) {
        val d = doc ?: return
        when (e) {
            is SynthesisCoordinator.Event.ChunkReady -> if (e.documentId == d.id && e.index < durations.size) {
                if (durations[e.index] != e.durationMs || !actual[e.index]) {
                    durations[e.index] = e.durationMs
                    actual[e.index] = true
                    prefixDirty = true
                    schedulePersistTotal()
                }
                publish()
            }
            is SynthesisCoordinator.Event.ChunkFailed -> if (e.documentId == d.id) {
                failed += e.index
                _messages.tryEmit("Couldn't generate sentence ${e.index + 1}, skipping it.")
                publish()
            }
            is SynthesisCoordinator.Event.EngineUnavailable -> {
                errorMessage = e.message
                errorRecoverable = false
                player.pause()
                player.stop() // cancels the waiting loader
                publish()
            }
        }
    }

    private fun applyConfigChange() {
        val d = doc ?: return
        val old = session ?: return
        val config = coordinator.currentConfig(d.language)
        if (config == old.config) {
            coordinator.focus(old, currentChunk) // lookahead change only
            return
        }
        session = old.copy(config = config)
        failed.clear()
        errorMessage = null
        scope.launch(Dispatchers.IO) { repo.documents.updateVoice(d.id, config.engineId, config.voiceId) }
        // Different audio: restart the current sentence with the new voice/settings.
        startAt(currentChunk, 0, player.playWhenReady)
    }

    private fun ensurePrefix() {
        if (!prefixDirty && prefix.size == durations.size + 1) return
        val p = LongArray(durations.size + 1)
        for (i in durations.indices) p[i + 1] = p[i] + durations[i]
        prefix = p
        prefixDirty = false
        estimatesRemaining = (currentChunk until durations.size).any { !actual[it] }
    }

    private fun positionInChunk(): Long = if (player.mediaItemCount == 0) 0 else player.currentPosition.coerceAtLeast(0)

    private fun elapsed(): Long {
        if (durations.isEmpty()) return 0
        ensurePrefix()
        val idx = currentChunk.coerceIn(0, durations.size - 1)
        return prefix[idx] + positionInChunk().coerceAtMost(durations[idx])
    }

    private fun computeStatus(): PlayStatus = when {
        doc == null -> PlayStatus.IDLE
        errorMessage != null -> PlayStatus.ERROR
        completed -> PlayStatus.COMPLETED
        player.isPlaying -> PlayStatus.PLAYING
        player.playWhenReady && player.playbackState == Player.STATE_BUFFERING -> PlayStatus.BUFFERING
        player.playWhenReady && player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0 -> PlayStatus.BUFFERING
        else -> PlayStatus.PAUSED
    }

    private fun publish() {
        val d = doc
        if (d == null) {
            if (_state.value.hasDocument) _state.value = PlaybackSnapshot()
            return
        }
        // The real duration of the playing item replaces the estimate as soon as ExoPlayer knows it.
        val idx = currentChunk.coerceIn(0, (durations.size - 1).coerceAtLeast(0))
        val playerDuration = player.duration
        if (playerDuration != C.TIME_UNSET && playerDuration > 0 && player.mediaItemCount > 0 &&
            durations.isNotEmpty() && (durations[idx] != playerDuration || !actual[idx])
        ) {
            durations[idx] = playerDuration
            actual[idx] = true
            prefixDirty = true
        }
        ensurePrefix()
        val n = durations.size
        // Contiguous run of synthesized chunks from the current one.
        var buffered = idx
        val scanEnd = (idx + settings.current.lookaheadChunks + 8).coerceAtMost(n)
        while (buffered < scanEnd) {
            val path = windowPaths[buffered] ?: break
            if (!File(path).exists() && buffered !in failed) break
            buffered++
        }
        val work = coordinator.work.value
        val config = session?.config
        val status = computeStatus()
        // While stalled at the end of chunk i, ExoPlayer still reports i: the wait is for i+1.
        val stalledOnNext = status == PlayStatus.BUFFERING && playerDuration != C.TIME_UNSET &&
            player.currentPosition >= playerDuration - 150 && idx + 1 < n
        _state.value = PlaybackSnapshot(
            status = status,
            bufferingChunk = if (status == PlayStatus.BUFFERING) (if (stalledOnNext) idx + 1 else idx) else null,
            documentId = d.id,
            title = d.title,
            subtitle = d.authorOrDomain ?: sourceLabel(d),
            cover = d.coverSeedOrFaviconPath,
            sourceType = d.sourceType,
            sourceUrl = d.sourceUrlOrPath,
            totalChunks = n,
            chunkIndex = idx,
            positionInChunkMs = positionInChunk(),
            chunkDurationMs = if (n > 0) durations[idx] else 0,
            elapsedMs = elapsed(),
            totalMs = prefix[n],
            hasEstimates = estimatesRemaining,
            bufferedUntilChunk = buffered,
            bufferedUntilMs = prefix[buffered.coerceAtMost(n)],
            speed = player.playbackParameters.speed,
            failedChunks = failed.toSet(),
            synthesizingChunk = work.synthesizingIndex.takeIf { work.documentId == d.id },
            errorMessage = errorMessage,
            errorRecoverable = errorRecoverable,
            sleepEndsAtElapsed = sleepEndsAt,
            sleepAtChunkEnd = player.pauseAtEndOfMediaItems,
            engineId = config?.engineId.orEmpty(),
            voiceId = config?.voiceId.orEmpty()
        )
    }

    /** 10 Hz refresh while audio is moving: drives word highlight, scrubber and monthly minutes. */
    private fun ensureTicker() {
        val active = doc != null && (player.isPlaying || player.playWhenReady)
        if (!active) {
            tickerJob?.cancel()
            tickerJob = null
            return
        }
        if (tickerJob?.isActive == true) return
        lastTick = SystemClock.elapsedRealtime()
        tickerJob = scope.launch {
            while (isActive) {
                val now = SystemClock.elapsedRealtime()
                if (player.isPlaying) listening.addPlayed(now - lastTick)
                lastTick = now
                if (now - lastPersist > 5_000) {
                    lastPersist = now
                    persistProgress()
                }
                publish()
                delay(100)
            }
        }
    }

    private fun persistProgress() {
        val d = doc ?: return
        if (durations.isEmpty()) return
        val chunk = currentChunk
        val pos = positionInChunk()
        val progress = if (completed) prefix.last() else elapsed()
        val done = completed
        scope.launch(Dispatchers.IO) {
            repo.documents.updateProgress(d.id, chunk, pos, progress, System.currentTimeMillis(), done)
        }
    }

    private fun schedulePersistTotal() {
        val d = doc ?: return
        persistTotalJob?.cancel()
        persistTotalJob = scope.launch {
            delay(3_000)
            ensurePrefix()
            val total = prefix.last()
            withContext(Dispatchers.IO) { repo.documents.updateTotalDuration(d.id, total) }
        }
    }

    private fun scheduleIdleUnload() {
        idleUnloadJob?.cancel()
        val minutes = settings.current.idleUnloadMinutes
        if (minutes <= 0) return
        idleUnloadJob = scope.launch {
            delay(minutes * 60_000L)
            if (!player.isPlaying && !(player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)) {
                unloadModels()
            }
        }
    }

    private fun cancelIdleUnload() {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
    }

    private fun unloadModels() {
        scope.launch(Dispatchers.IO) {
            registry.all().forEach { runCatching { it.unloadModel() } }
            Log.i(TAG, "TTS models unloaded (idle)")
        }
    }

    /** Media buttons, notification and Bluetooth map onto chunk-aware actions. */
    private inner class SessionPlayer(p: Player) : ForwardingPlayer(p) {
        override fun play() = this@PlaybackEngine.play()
        override fun pause() = this@PlaybackEngine.pause()
        override fun seekToNext() = nextChunk()
        override fun seekToNextMediaItem() = nextChunk()
        override fun seekToPrevious() = previousChunk()
        override fun seekToPreviousMediaItem() = previousChunk()
        override fun seekBack() = rewind()
        override fun seekForward() = forward()
        override fun stop() = this@PlaybackEngine.pause()

        override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon()
            .addAll(
                Player.COMMAND_PLAY_PAUSE,
                Player.COMMAND_SEEK_TO_NEXT,
                Player.COMMAND_SEEK_TO_PREVIOUS,
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                Player.COMMAND_SEEK_BACK,
                Player.COMMAND_SEEK_FORWARD
            ).build()

        override fun isCommandAvailable(command: Int) = availableCommands.contains(command)
        override fun getSeekBackIncrement() = 15_000L
        override fun getSeekForwardIncrement() = 30_000L
    }

    companion object {
        private const val TAG = "PlaybackEngine"
        private const val BEHIND = 2
        private const val AHEAD = 30
        private const val EXTEND_THRESHOLD = 12
        private const val EXTEND_BY = 20
        private const val TRIM_BATCH = 4
    }
}
