package com.brahmadeo.supertonic.tts.engine

import java.io.File
import java.io.InputStream

/**
 * Pluggable text-to-speech contract. The synthesis coordinator, the player and every screen
 * depend only on this interface (through [TtsEngineRegistry]), so adding an engine means adding
 * one adapter class and registering it in the AppContainer.
 */
data class VoiceInfo(
    val id: String,              // e.g. "M1", "F3", or "custom:<stem>"
    val engineId: String,        // e.g. "supertonic"
    val displayName: String,
    val description: String,
    val supportedLangs: List<String>,
    val isCustom: Boolean = false
)

data class WordTimestamp(val wordStartIdx: Int, val wordEndIdx: Int, val startMs: Long, val endMs: Long)

data class SynthRequest(
    val text: String,
    val voiceId: String,
    val language: String?,       // null or "na" for fallback/auto
    val qualitySteps: Int,       // engine-specific (e.g. Supertonic diffusion steps); 0 = engine default
    val outputFile: File,        // engine writes a 16-bit PCM WAV straight to disk
    val options: Map<String, String> = emptyMap()
)

data class SynthResult(
    val file: File,
    val sampleRateHz: Int,
    val durationMs: Long,
    val wordTimestamps: List<WordTimestamp>? = null // null -> proportional estimator is used
)

object SettingType {
    const val INT_RANGE = "int_range"
    const val SELECT = "select"
    const val BOOL = "bool"
    const val TEXT = "text"
}

data class SettingOption(val value: String, val label: String)

data class EngineSettingSpec(
    val key: String,
    val label: String,
    val type: String,            // one of SettingType
    val options: List<SettingOption> = emptyList(),
    val min: Int = 0,
    val max: Int = 100,
    val defaultValue: String = "",
    val description: String = "",
    /** True when a change alters the generated audio (it then becomes part of the cache key). */
    val affectsAudio: Boolean = true
)

/** Thrown when an engine cannot synthesize at all until the user acts (download a model, configure a URL…). */
class EngineNotReadyException(message: String) : Exception(message)

interface TtsEngine {
    val engineId: String
    val displayName: String
    /** Short qualifier shown next to the name, e.g. "On-Device ONNX". */
    val subtitle: String
    val isAvailable: Boolean
    val supportsCustomVoiceImport: Boolean

    suspend fun loadModel()
    suspend fun unloadModel()
    fun listVoices(): List<VoiceInfo>
    fun getConfigurableSettings(): List<EngineSettingSpec>
    suspend fun synthesizeToFile(request: SynthRequest): SynthResult

    /** Voices that need asynchronous discovery (system TTS) override this. */
    suspend fun refreshVoices(): List<VoiceInfo> = listVoices()

    fun defaultVoiceId(): String? = listVoices().firstOrNull()?.id

    /** Human readable reason shown when [isAvailable] is false. */
    fun unavailableReason(): String? = null

    /** Picks the language passed to [SynthRequest.language] for a document. */
    fun resolveLanguage(options: Map<String, String>, documentLanguage: String?): String? = documentLanguage

    suspend fun importCustomVoice(name: String, input: InputStream): VoiceInfo =
        throw UnsupportedOperationException("$displayName does not support custom voices")

    fun deleteCustomVoice(voiceId: String) {}

    /** Extra state that changes the audio but is not a setting (e.g. a pronunciation dictionary). */
    fun extraCacheSignature(): String = ""
}

/** Fills in defaults for every declared setting. */
fun TtsEngine.resolveOptions(raw: Map<String, String>): Map<String, String> {
    val out = LinkedHashMap<String, String>()
    for (spec in getConfigurableSettings()) out[spec.key] = raw[spec.key] ?: spec.defaultValue
    // Keep unknown keys too (engines may store hidden values).
    for ((k, v) in raw) if (k !in out) out[k] = v
    return out
}

/** Settings that change the audio, folded into the chunk cache key. */
fun TtsEngine.audioSignature(options: Map<String, String>): String =
    getConfigurableSettings()
        .filter { it.affectsAudio && it.key != "lang" && it.key != "steps" }
        .joinToString("|") { "${it.key}=${options[it.key] ?: it.defaultValue}" } + "|" + extraCacheSignature()

class TtsEngineRegistry(engines: List<TtsEngine>) {
    private val byId = LinkedHashMap<String, TtsEngine>().apply { engines.forEach { put(it.engineId, it) } }

    fun all(): List<TtsEngine> = byId.values.toList()
    operator fun get(engineId: String): TtsEngine? = byId[engineId]
    fun getOrDefault(engineId: String?): TtsEngine = engineId?.let { byId[it] } ?: byId.values.first()
}
