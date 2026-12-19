package com.brahmadeo.supertonic.tts.engine

import android.content.Context
import com.brahmadeo.supertonic.tts.utils.AssetManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Supertonic model files are not bundled in the APK. They are fetched from Hugging Face only when
 * the user taps "Download" — the app makes no network calls at launch.
 */
class ModelDownloadManager(private val context: Context, private val scope: CoroutineScope) {

    data class State(
        val version: String? = null,
        val running: Boolean = false,
        val progress: Float = 0f,
        val status: String = "",
        val downloadedBytes: Long = 0,
        val totalBytes: Long = 0,
        val error: String? = null
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val _ready = MutableStateFlow(readyVersions())
    val ready: StateFlow<Set<String>> = _ready
    private var job: Job? = null

    private fun readyVersions() = SupertonicEngine.VERSIONS.filter { AssetManager.isVersionReady(context, it) }.toSet()

    fun refresh() { _ready.value = readyVersions() }

    /** Model that fits the device language best (v1 English, v2 for 5 languages, v3 for the rest). */
    fun recommendedVersion(language: String? = null): String {
        val lang = (language ?: Locale.getDefault().language).lowercase(Locale.ROOT)
        return if (lang in SupertonicEngine.LANGUAGE_CODES) AssetManager.getModelVersionForLanguage(lang) else "v1"
    }

    fun describe(version: String) = when (version) {
        "v1" -> "Supertonic 1 · English"
        "v2" -> "Supertonic 2 · English, Korean, Spanish, Portuguese, French"
        else -> "Supertonic 3 · 31 languages"
    }

    fun download(version: String) = run(version) { onProgress ->
        when (version) {
            "v1" -> AssetManager.downloadV1(context, onProgress)
            "v2" -> AssetManager.downloadV2(context, onProgress)
            else -> AssetManager.downloadV3(context, onProgress)
        }
    }

    /**
     * Runs one download at a time under the foreground service, so it survives the screen turning
     * off. [key] identifies it in [state] (a Supertonic version such as "v3", or "phonon:40m-ar").
     */
    fun run(key: String, onFinished: () -> Unit = {}, block: suspend (onProgress: (String, Float, Long, Long) -> Unit) -> Unit) {
        if (_state.value.running) return
        _state.value = State(version = key, running = true, status = "Starting…")
        // Foreground service keeps network access when the screen turns off or the user leaves the app.
        runCatching { ModelDownloadService.start(context) }
        job = scope.launch {
            try {
                block { status, p, done, total -> _state.value = State(key, true, p, status, done, total) }
                _state.value = State(version = key, running = false, progress = 1f, status = "Ready")
            } catch (e: CancellationException) {
                _state.value = State()
                throw e
            } catch (e: Exception) {
                _state.value = State(version = key, running = false, error = friendlyError(e))
            } finally {
                refresh()
                onFinished()
            }
        }
    }

    private fun friendlyError(e: Exception): String {
        val root = generateSequence(e as Throwable) { it.cause }.last()
        if (e is UserActionNeeded) return e.message ?: "Action needed"
        return when (root) {
            is java.net.UnknownHostException, is java.net.ConnectException ->
                "No internet connection. Check Wi-Fi or mobile data (and that data isn't restricted for this app), then tap Retry."
            is java.net.SocketTimeoutException -> "The connection timed out. Tap Retry — finished files are kept."
            else -> (e.message ?: "Download failed") + ". Tap Retry — finished files are kept."
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        _state.value = State()
    }

    fun delete(version: String) {
        AssetManager.deleteVersion(context, version)
        refresh()
    }
}

/** A download failure only the user can fix (token, accepting a license); shown as is. */
class UserActionNeeded(message: String) : Exception(message)
