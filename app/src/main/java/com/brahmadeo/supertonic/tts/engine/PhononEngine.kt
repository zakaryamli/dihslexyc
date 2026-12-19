package com.brahmadeo.supertonic.tts.engine

import android.util.Log
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import java.io.BufferedOutputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * Phonon (Gradium) on the CPU through libptts_ffi. Each language is its own checkpoint, so the
 * engine picks the model from the requested language: Arabic → 40M-ar, French → 40M-fr,
 * English → the English model chosen in settings (31M or 40M). One model is kept in memory.
 */
class PhononEngine(
    private val store: PhononModelStore,
    private val rawOptions: () -> Map<String, String>
) : TtsEngine {

    override val engineId = ID
    override val displayName = "Phonon"
    override val subtitle = "On-Device · Gradium"
    override val supportsCustomVoiceImport = false

    private val lock = Any()
    private var handle: PhononHandle? = null
    private var handleModel: String? = null
    private var handleLang: String? = null
    private var handleVoice: String? = null
    private var handleTemp: Float? = null
    private val addedVoices = HashSet<String>()
    @Volatile private var voiceLanguage: String? = null

    /** Voices listed are those of this language (the reading language), or all when null. */
    fun setVoiceLanguage(lang: String?) { voiceLanguage = lang?.takeIf { it in PhononModelStore.LANGUAGES } }

    override val isAvailable: Boolean
        get() = PhononHandle.runtimeAvailable() && store.installed.value.isNotEmpty()

    override fun unavailableReason(): String? = when {
        !PhononHandle.runtimeAvailable() -> PhononHandle.runtimeError() ?: "The Phonon runtime is missing from this build."
        store.installed.value.isEmpty() -> "Download a Phonon model: Voices › settings › Phonon models."
        else -> null
    }

    fun supports(lang: String?) = lang in PhononModelStore.LANGUAGES

    /** The checkpoint that would speak [lang], installed or not; null if Phonon has none. */
    fun modelFor(lang: String, options: Map<String, String> = resolveOptions(rawOptions())): PhononModel? {
        if (lang == "en") {
            val chosen = options["en_model"] ?: "40m-en"
            val other = if (chosen == "40m-en") "31m-en" else "40m-en"
            val id = if (!store.isInstalled(chosen) && store.isInstalled(other)) other else chosen
            return PhononModelStore.model(id)
        }
        return PhononModelStore.MODELS.firstOrNull { it.language == lang }
    }

    override fun resolveLanguage(options: Map<String, String>, documentLanguage: String?): String =
        documentLanguage?.takeIf { supports(it) } ?: "en"

    override suspend fun loadModel() { /* loaded on first synthesis: the model depends on the language */ }

    override suspend fun unloadModel() {
        synchronized(lock) { closeHandle() }
    }

    private fun closeHandle() {
        runCatching { handle?.close() }
        handle = null
        handleModel = null
        handleLang = null
        handleVoice = null
        handleTemp = null
        addedVoices.clear()
    }

    override fun listVoices(): List<VoiceInfo> {
        val lang = voiceLanguage
        val default = VoiceInfo(
            id = DEFAULT_VOICE, engineId = engineId, displayName = "Default",
            description = "The model's built-in voice", supportedLangs = PhononModelStore.LANGUAGES
        )
        val catalog = store.voices
            .filter { lang == null || it.language == lang }
            .map { v ->
                VoiceInfo(
                    id = v.id, engineId = engineId, displayName = v.name,
                    description = listOf(langName(v.language), v.gender.replaceFirstChar { it.uppercase() }, v.description)
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    supportedLangs = listOf(v.language)
                )
            }
        return listOf(default) + catalog
    }

    override fun defaultVoiceId() = DEFAULT_VOICE

    override fun getConfigurableSettings(): List<EngineSettingSpec> = listOf(
        EngineSettingSpec(
            key = "en_model", label = "English model", type = SettingType.SELECT,
            options = listOf(SettingOption("40m-en", "Phonon 40M"), SettingOption("31m-en", "Phonon 31M (open license)")),
            defaultValue = "40m-en",
            description = "French and Arabic always use their own 40M model."
        ),
        EngineSettingSpec(
            key = "temperature", label = "Delivery", type = SettingType.SELECT,
            options = listOf(SettingOption("0", "Steady"), SettingOption("0.3", "Natural"), SettingOption("0.6", "Expressive")),
            defaultValue = "0.3",
            description = "How much the reading varies from sentence to sentence."
        ),
        EngineSettingSpec(
            key = "threads", label = "CPU threads", type = SettingType.INT_RANGE, min = 1, max = 4, defaultValue = "3",
            description = "Takes effect after the app restarts.", affectsAudio = false
        )
    )

    override suspend fun synthesizeToFile(request: SynthRequest): SynthResult {
        val options = request.options.ifEmpty { resolveOptions(rawOptions()) }
        val lang = request.language?.takeIf { supports(it) }
            ?: throw EngineNotReadyException("Phonon has no ${langName(request.language)} model. Pick English, French or Arabic, or switch engine.")
        val model = modelFor(lang, options)!!
        if (!store.isInstalled(model.id)) {
            throw EngineNotReadyException("Download ${model.label} in Voices › settings › Phonon models.")
        }
        // A catalog voice is fetched once (small, public). Offline, the model's own voice is used.
        val catalogVoice = store.voices.firstOrNull { it.id == request.voiceId && it.language == lang }
        val voicePath = catalogVoice?.let { runCatching { store.ensureVoice(it).absolutePath }.getOrNull() }
        val ctx = currentCoroutineContext()

        synchronized(lock) {
            val threads = options["threads"]?.toIntOrNull() ?: 3
            if (handle == null || handleModel != model.id) {
                closeHandle()
                handle = PhononHandle.open(store.dir(model.id).absolutePath, lang, threads)
                handleModel = model.id
                handleLang = lang
            }
            val h = handle!!
            if (handleLang != lang) { h.setLanguage(lang); handleLang = lang }

            val wanted = if (catalogVoice != null && voicePath != null) catalogVoice.id else DEFAULT_VOICE
            if (wanted != handleVoice) {
                try {
                    if (wanted != DEFAULT_VOICE && wanted !in addedVoices) {
                        h.addVoice(wanted, voicePath!!)
                        addedVoices += wanted
                    }
                    if (wanted in h.voices) h.setVoice(wanted)
                    handleVoice = wanted
                } catch (e: Exception) {
                    Log.w(TAG, "Voice $wanted not usable with ${model.id}: ${e.message}")
                    if (DEFAULT_VOICE in h.voices) h.setVoice(DEFAULT_VOICE)
                    handleVoice = DEFAULT_VOICE
                }
            }
            val temp = options["temperature"]?.toFloatOrNull() ?: 0.3f
            if (temp != handleTemp) { h.setTemperature(temp); handleTemp = temp }

            // Stream 24 kHz floats straight to a 16-bit WAV on disk: no whole-utterance buffer in RAM.
            var samples = 0L
            request.outputFile.parentFile?.mkdirs()
            BufferedOutputStream(FileOutputStream(request.outputFile), 64 * 1024).use { out ->
                out.write(Wav.header(0, PhononHandle.SAMPLE_RATE))
                val bytes = ByteArray(8192)
                h.speak(request.text) { pcm ->
                    var i = 0
                    while (i < pcm.size) {
                        val n = minOf(pcm.size - i, bytes.size / 2)
                        for (k in 0 until n) {
                            val s = (pcm[i + k].coerceIn(-1f, 1f) * 32767f).toInt()
                            bytes[2 * k] = (s and 0xFF).toByte()
                            bytes[2 * k + 1] = ((s shr 8) and 0xFF).toByte()
                        }
                        out.write(bytes, 0, n * 2)
                        i += n
                    }
                    samples += pcm.size
                    ctx.isActive // false stops generation when the chunk is no longer wanted
                }
            }
            RandomAccessFile(request.outputFile, "rw").use { raf ->
                raf.seek(0)
                raf.write(Wav.header((samples * 2).toInt(), PhononHandle.SAMPLE_RATE))
            }
            // Stopped early because the chunk is no longer wanted: never let partial audio be cached.
            if (!ctx.isActive) throw kotlinx.coroutines.CancellationException("Phonon synthesis cancelled")
            if (samples == 0L) throw IllegalStateException("Phonon produced no audio")
            return SynthResult(request.outputFile, PhononHandle.SAMPLE_RATE, samples * 1000 / PhononHandle.SAMPLE_RATE)
        }
    }

    companion object {
        const val ID = "phonon"
        const val DEFAULT_VOICE = "default"
        private const val TAG = "PhononEngine"

        fun langName(code: String?) = when (code) {
            "en" -> "English"
            "fr" -> "Français"
            "ar" -> "العربية"
            null -> "this"
            else -> SupertonicEngine.languageName(code)
        }
    }
}
