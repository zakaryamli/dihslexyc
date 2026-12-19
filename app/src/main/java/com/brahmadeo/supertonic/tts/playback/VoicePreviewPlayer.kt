package com.brahmadeo.supertonic.tts.playback

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Log
import com.brahmadeo.supertonic.tts.engine.TtsEngineRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Plays short voice samples, synthesized on the shared worker and cached on disk. */
class VoicePreviewPlayer(
    private val registry: TtsEngineRegistry,
    private val coordinator: SynthesisCoordinator,
    private val playback: PlaybackEngine,
    private val scope: CoroutineScope
) {
    /** "engineId:voiceId" of the sample being generated or played. */
    private val _loading = MutableStateFlow<String?>(null)
    val loading: StateFlow<String?> = _loading
    private val _playing = MutableStateFlow<String?>(null)
    val playing: StateFlow<String?> = _playing
    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val errors: SharedFlow<String> = _errors

    private var job: Job? = null
    private var mediaPlayer: MediaPlayer? = null

    fun toggle(engineId: String, voiceId: String, language: String? = null) {
        val key = "$engineId:$voiceId"
        if (_playing.value == key || _loading.value == key) {
            stop()
            return
        }
        play(engineId, voiceId, sampleFor(language), language, key)
    }

    fun playText(engineId: String, voiceId: String, text: String, language: String?) =
        play(engineId, voiceId, text, language, "$engineId:$voiceId:text")

    private fun play(engineId: String, voiceId: String, text: String, language: String?, key: String) {
        stop()
        val engine = registry[engineId] ?: return
        playback.pause()
        _loading.value = key
        job = scope.launch {
            try {
                val file = coordinator.synthesizePreview(engine, voiceId, text, language)
                _loading.value = null
                mediaPlayer = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    setDataSource(file.absolutePath)
                    setOnCompletionListener { stop() }
                    prepare()
                    start()
                }
                _playing.value = key
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("VoicePreview", "Preview failed", e)
                _loading.value = null
                _errors.tryEmit(e.message ?: "Preview failed")
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        mediaPlayer?.runCatching { stop(); release() }
        mediaPlayer = null
        _loading.value = null
        _playing.value = null
    }

    private fun sampleFor(language: String?): String = when (language?.take(2)) {
        "fr" -> "Bonjour ! Voici un aperçu de ma voix pour la lecture."
        "es" -> "¡Hola! Así suena mi voz cuando leo para ti."
        "pt" -> "Olá! É assim que a minha voz soa quando leio para você."
        "de" -> "Hallo! So klingt meine Stimme, wenn ich dir vorlese."
        "it" -> "Ciao! Ecco come suona la mia voce quando leggo per te."
        "ko" -> "안녕하세요! 제가 읽어 드릴 때의 목소리입니다."
        "ja" -> "こんにちは。これが私の読み上げの声です。"
        "ar" -> "مرحباً! هكذا يبدو صوتي عندما أقرأ لك المقالات والكتب."
        else -> "Hi there! This is how I sound when I read your articles and books aloud."
    }
}
