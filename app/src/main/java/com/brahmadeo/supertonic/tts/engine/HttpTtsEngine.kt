package com.brahmadeo.supertonic.tts.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/**
 * Talks to a self-hosted, OpenAI-compatible `/v1/audio/speech` endpoint (Kokoro-FastAPI,
 * openedai-speech, LocalAI…). Disabled until the user enters a base URL; the app never contacts a
 * server on its own.
 */
class HttpTtsEngine(private val rawOptions: () -> Map<String, String>) : TtsEngine {

    override val engineId = ID
    override val displayName = "Local HTTP server"
    override val subtitle = "OpenAI-compatible /v1/audio/speech"
    override val supportsCustomVoiceImport = false

    private fun opt(key: String) = resolveOptions(rawOptions())[key].orEmpty().trim()

    override val isAvailable: Boolean get() = opt("base_url").isNotBlank()

    override fun unavailableReason() =
        if (isAvailable) null else "Set the server URL in engine settings first."

    override fun getConfigurableSettings() = listOf(
        EngineSettingSpec("base_url", "Server URL", SettingType.TEXT, defaultValue = "",
            description = "For example http://192.168.1.20:8880"),
        EngineSettingSpec("api_key", "API key (optional)", SettingType.TEXT, defaultValue = "", affectsAudio = false),
        EngineSettingSpec("model", "Model", SettingType.TEXT, defaultValue = "tts-1"),
        EngineSettingSpec("voices", "Voices (comma separated)", SettingType.TEXT,
            defaultValue = "alloy,echo,fable,onyx,nova,shimmer", affectsAudio = false)
    )

    override suspend fun loadModel() {}
    override suspend fun unloadModel() {}

    override fun listVoices(): List<VoiceInfo> =
        opt("voices").split(',').map { it.trim() }.filter { it.isNotEmpty() }.map {
            VoiceInfo(it, engineId, it, "Server voice", emptyList())
        }

    override suspend fun synthesizeToFile(request: SynthRequest): SynthResult = withContext(Dispatchers.IO) {
        val base = opt("base_url").trimEnd('/')
        if (base.isBlank()) throw EngineNotReadyException("No server URL configured for the HTTP engine.")
        val endpoint = if (base.endsWith("/v1")) "$base/audio/speech" else "$base/v1/audio/speech"
        val conn = (URI(endpoint).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 120_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            opt("api_key").takeIf { it.isNotBlank() }?.let { setRequestProperty("Authorization", "Bearer $it") }
        }
        try {
            val body = JSONObject()
                .put("model", opt("model").ifBlank { "tts-1" })
                .put("input", request.text)
                .put("voice", request.voiceId)
                .put("response_format", "wav")
                .put("speed", 1.0)
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            if (conn.responseCode !in 200..299) {
                throw IOException("Server returned HTTP ${conn.responseCode}")
            }
            request.outputFile.parentFile?.mkdirs()
            conn.inputStream.use { input -> request.outputFile.outputStream().use { input.copyTo(it, 64 * 1024) } }
        } finally {
            conn.disconnect()
        }
        val info = Wav.read(request.outputFile) ?: throw IOException("Server did not return WAV audio")
        SynthResult(request.outputFile, info.sampleRate, info.durationMs)
    }

    companion object { const val ID = "http_openai" }
}
