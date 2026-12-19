package com.brahmadeo.supertonic.tts.engine

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Uses any TTS engine installed on the device (Google, Samsung, eSpeak, RHVoice…) through
 * [TextToSpeech.synthesizeToFile]. Mostly here to prove the engine abstraction; it also gives a
 * zero-download fallback voice.
 */
class SystemTtsEngine(
    private val context: Context,
    private val rawOptions: () -> Map<String, String>
) : TtsEngine {

    override val engineId = ID
    override val displayName = "Android System TTS"
    override val subtitle = "Installed system voices"
    override val supportsCustomVoiceImport = false
    override val isAvailable: Boolean get() = installedEngines().isNotEmpty()

    private var tts: TextToSpeech? = null
    private var ttsEnginePackage: String? = null
    @Volatile private var cachedVoices: List<VoiceInfo> = emptyList()
    private val pending = ConcurrentHashMap<String, (Throwable?) -> Unit>()

    override fun unavailableReason() = if (isAvailable) null else "No text-to-speech engine is installed."

    private fun installedEngines(): List<Pair<String, String>> {
        val pm = context.packageManager
        return pm.queryIntentServices(Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0)
            .map { it.serviceInfo.packageName to it.loadLabel(pm).toString() }
            .filter { it.first != context.packageName } // never loop back into ourselves
            .distinctBy { it.first }
    }

    override fun getConfigurableSettings() = listOf(
        EngineSettingSpec(
            key = "engine", label = "System engine", type = SettingType.SELECT,
            options = listOf(SettingOption("", "Device default")) +
                installedEngines().map { SettingOption(it.first, it.second) },
            defaultValue = ""
        )
    )

    private suspend fun ensureTts(): TextToSpeech {
        val wanted = rawOptions()["engine"].orEmpty().ifBlank { null }
        tts?.let { if (ttsEnginePackage == wanted) return it }
        unloadModel()
        val ready = CompletableDeferred<Int>()
        val created = withContext(Dispatchers.Main) {
            TextToSpeech(context.applicationContext, { status -> ready.complete(status) }, wanted)
        }
        val status = withTimeout(10_000) { ready.await() }
        if (status != TextToSpeech.SUCCESS) {
            created.shutdown()
            throw EngineNotReadyException("The system text-to-speech engine could not start.")
        }
        created.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) {}
            override fun onDone(utteranceId: String) { pending.remove(utteranceId)?.invoke(null) }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String) {
                pending.remove(utteranceId)?.invoke(IOException("System TTS failed"))
            }
            override fun onError(utteranceId: String, errorCode: Int) {
                pending.remove(utteranceId)?.invoke(IOException("System TTS error $errorCode"))
            }
        })
        tts = created
        ttsEnginePackage = wanted
        return created
    }

    override suspend fun loadModel() { ensureTts() }

    override suspend fun unloadModel() {
        tts?.let { t -> withContext(Dispatchers.Main) { t.shutdown() } }
        tts = null
        ttsEnginePackage = null
    }

    override fun listVoices(): List<VoiceInfo> = cachedVoices

    override suspend fun refreshVoices(): List<VoiceInfo> {
        val t = try { ensureTts() } catch (_: Exception) { return emptyList() }
        val voices: Set<Voice> = try { t.voices ?: emptySet() } catch (_: Exception) { emptySet() }
        cachedVoices = voices
            .filter { !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
            .sortedWith(compareBy({ it.locale.displayName }, { it.name }))
            .map {
                VoiceInfo(
                    id = it.name,
                    engineId = engineId,
                    displayName = it.locale.getDisplayName(Locale.getDefault()),
                    description = it.name,
                    supportedLangs = listOf(it.locale.toLanguageTag())
                )
            }
        return cachedVoices
    }

    override fun defaultVoiceId(): String? = null // null = engine default voice

    override suspend fun synthesizeToFile(request: SynthRequest): SynthResult {
        val t = ensureTts()
        if (request.voiceId.isNotBlank()) {
            t.voices?.firstOrNull { it.name == request.voiceId }?.let { t.voice = it }
        }
        t.setSpeechRate(1.0f) // speed is applied by the player, never by re-synthesis
        request.outputFile.parentFile?.mkdirs()
        val id = UUID.randomUUID().toString()
        withTimeout(120_000) {
            suspendCancellableCoroutine { cont ->
                pending[id] = { err -> if (err == null) cont.resume(Unit) else cont.resumeWithException(err) }
                cont.invokeOnCancellation { pending.remove(id) }
                val rc = t.synthesizeToFile(request.text, Bundle(), request.outputFile, id)
                if (rc != TextToSpeech.SUCCESS) pending.remove(id)?.invoke(IOException("synthesizeToFile rejected"))
            }
        }
        val info = Wav.read(request.outputFile)
            ?: throw IOException("System TTS did not produce a WAV file")
        return SynthResult(request.outputFile, info.sampleRate, info.durationMs)
    }

    companion object { const val ID = "android_system" }
}
