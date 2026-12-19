package com.brahmadeo.supertonic.tts.engine

import android.content.Context
import android.util.Log
import com.brahmadeo.supertonic.tts.R
import com.brahmadeo.supertonic.tts.SupertonicTTS
import com.brahmadeo.supertonic.tts.utils.AssetManager
import com.brahmadeo.supertonic.tts.utils.LanguageDetector
import com.brahmadeo.supertonic.tts.utils.LexiconManager
import com.brahmadeo.supertonic.tts.utils.TextNormalizer
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale

/**
 * Adapter around the existing Rust/ONNX Supertonic runtime ([SupertonicTTS] JNI bridge).
 *
 * Model layout (downloaded by [AssetManager]): `filesDir/<v1|v2|v3>/onnx` plus
 * `voice_styles/{M1..M5,F1..F5}.json`. v1 = English only, v2 = en/ko/es/pt/fr, v3 = 31 languages.
 * Output is 44.1 kHz 16-bit mono PCM which is written to disk as WAV.
 */
class SupertonicEngine(
    private val context: Context,
    private val rawOptions: () -> Map<String, String>
) : TtsEngine {

    override val engineId = ID
    override val displayName = "Supertonic"
    override val subtitle = "On-Device ONNX"
    override val supportsCustomVoiceImport = true

    private val normalizer = TextNormalizer()
    private val customDir = File(context.filesDir, "custom_voices")
    private val libPath get() = context.applicationInfo.nativeLibraryDir + "/libonnxruntime.so"
    @Volatile private var loadedThreads = -1

    override val isAvailable: Boolean
        get() = VERSIONS.any { AssetManager.isVersionReady(context, it) }

    override fun unavailableReason(): String? =
        if (isAvailable) null else "Download a Supertonic voice model to start listening."

    fun isVersionReady(version: String) = AssetManager.isVersionReady(context, version)

    /** Model that best serves [lang] among the downloaded ones, or null. */
    fun resolveVersion(lang: String): String? {
        val preferred = AssetManager.getModelVersionForLanguage(lang)
        val candidates = buildList {
            add(preferred)
            add("v3")
            if (lang in V2_LANGS) add("v2")
            if (lang == "en") add("v1")
        }.distinct()
        return candidates.firstOrNull { isVersionReady(it) }
    }

    override fun resolveLanguage(options: Map<String, String>, documentLanguage: String?): String {
        val setting = options["lang"] ?: "auto"
        if (setting != "auto") return setting
        return documentLanguage?.takeIf { it in LANGUAGE_CODES } ?: "en"
    }

    override suspend fun loadModel() {
        val lang = resolveLanguage(resolveOptions(rawOptions()), null)
        val version = resolveVersion(lang) ?: return
        ensureInitialized(version, threads(resolveOptions(rawOptions())))
    }

    override suspend fun unloadModel() {
        synchronized(SupertonicTTS) {
            SupertonicTTS.release()
            loadedThreads = -1
        }
    }

    private fun threads(options: Map<String, String>) = options["threads"]?.toIntOrNull()?.coerceIn(1, 4) ?: 2

    private fun ensureInitialized(version: String, threads: Int) {
        synchronized(SupertonicTTS) {
            val modelPath = File(context.filesDir, "$version/onnx").absolutePath
            if (loadedThreads != -1 && loadedThreads != threads && SupertonicTTS.isInitialized(modelPath)) {
                SupertonicTTS.release()
            }
            if (!SupertonicTTS.initialize(modelPath, libPath, threads, 1)) {
                throw IOException("Supertonic engine failed to initialize ($version)")
            }
            loadedThreads = threads
        }
    }

    override fun listVoices(): List<VoiceInfo> {
        val presets = PRESETS.map { (id, res) ->
            val label = context.getString(res)
            val name = label.substringBefore(" - ").trim()
            val traits = label.substringAfter(" - ", "").trim()
            VoiceInfo(
                id = id,
                engineId = engineId,
                displayName = name,
                description = listOf(id, traits).filter { it.isNotBlank() }.joinToString(" · "),
                supportedLangs = LANGUAGE_CODES
            )
        }
        val custom = customDir.listFiles { f -> f.extension.equals("json", true) }
            ?.sortedBy { it.name.lowercase() }
            ?.map {
                VoiceInfo(
                    id = CUSTOM_PREFIX + it.nameWithoutExtension,
                    engineId = engineId,
                    displayName = it.nameWithoutExtension,
                    description = "Custom voice style",
                    supportedLangs = LANGUAGE_CODES,
                    isCustom = true
                )
            }.orEmpty()
        return presets + custom
    }

    override fun defaultVoiceId() = "F3"

    override fun extraCacheSignature() = "lex=" + LexiconManager.signature()

    override fun getConfigurableSettings(): List<EngineSettingSpec> = listOf(
        EngineSettingSpec(
            key = "lang", label = "Language", type = SettingType.SELECT,
            options = listOf(SettingOption("auto", "Auto-detect per document")) +
                LANGUAGES.map { SettingOption(it.first, it.second) },
            defaultValue = "auto",
            description = "Auto picks the language detected when the text was imported."
        ),
        EngineSettingSpec(
            key = "steps", label = "Quality", type = SettingType.SELECT,
            options = listOf(
                SettingOption("5", "Fast (5)"),
                SettingOption("8", "Balanced (8)"),
                SettingOption("12", "Quality (12)")
            ),
            defaultValue = "5",
            description = "More inference steps sound cleaner but take longer to generate."
        ),
        EngineSettingSpec(
            key = "threads", label = "CPU threads", type = SettingType.INT_RANGE,
            min = 1, max = 4, defaultValue = "2", affectsAudio = false,
            description = "Threads used by ONNX Runtime for one sentence."
        ),
        EngineSettingSpec(
            key = "sibilance", label = "Sibilance reduction", type = SettingType.SELECT,
            options = listOf(
                SettingOption("0", "Off"),
                SettingOption("1", "De-esser"),
                SettingOption("2", "High-shelf"),
                SettingOption("3", "Low-pass")
            ),
            defaultValue = "1"
        ),
        EngineSettingSpec(
            key = "advanced_norm", label = "Advanced text normalization", type = SettingType.BOOL,
            defaultValue = "false",
            description = "Expands extra abbreviations and symbols before speaking."
        )
    )

    override suspend fun synthesizeToFile(request: SynthRequest): SynthResult {
        val options = resolveOptions(rawOptions() + request.options)
        val lang = request.language?.takeIf { it != "na" && it != "auto" && it in LANGUAGE_CODES } ?: "en"
        val version = resolveVersion(lang)
            ?: throw EngineNotReadyException("The Supertonic model for ${languageName(lang)} is not downloaded.")
        val stylePath = stylePathFor(request.voiceId, version)
            ?: throw IOException("Voice style ${request.voiceId} not found")
        val steps = request.qualitySteps.takeIf { it > 0 } ?: options["steps"]?.toIntOrNull() ?: 5
        val sibilance = options["sibilance"]?.toIntOrNull() ?: 1
        val advanced = options["advanced_norm"] == "true"

        val spoken = normalizer.normalize(request.text, lang, advanced).trim()
        if (spoken.none { it.isLetterOrDigit() }) {
            Wav.writeSilence(request.outputFile, 250)
            return SynthResult(request.outputFile, 44100, 250)
        }
        // Small neural TTS models clip the final syllable without terminal punctuation.
        val input = if (lang == "ko" || spoken.last() in ".!?。！？…") spoken else "$spoken ."

        // One critical section: the system-wide TTS service shares this native engine and may
        // switch models between calls.
        val (pcm, sampleRate) = synchronized(SupertonicTTS) {
            ensureInitialized(version, threads(options))
            SupertonicTTS.setCancelled(false)
            val data = SupertonicTTS.generateAudio(input, lang, stylePath, 1.0f, 0f, steps, GAIN, null, sibilance)
            data to SupertonicTTS.getAudioSampleRate()
        }
        if (pcm == null || pcm.isEmpty()) throw IOException("Supertonic returned no audio")
        Wav.writePcm16(request.outputFile, pcm, sampleRate)
        val durationMs = (pcm.size / 2).toLong() * 1000L / sampleRate
        return SynthResult(request.outputFile, sampleRate, durationMs)
    }

    private fun stylePathFor(voiceId: String, version: String): String? {
        val file = if (voiceId.startsWith(CUSTOM_PREFIX)) {
            File(customDir, File(voiceId.removePrefix(CUSTOM_PREFIX)).name + ".json")
        } else {
            File(context.filesDir, "$version/voice_styles/${File(voiceId).name}.json")
        }
        return file.takeIf { it.exists() }?.absolutePath
            ?: File(context.filesDir, "$version/voice_styles/F3.json").takeIf { it.exists() }?.absolutePath
    }

    override suspend fun importCustomVoice(name: String, input: InputStream): VoiceInfo {
        val stem = name.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifBlank { "Voice" }
        val bytes = input.readBytes()
        val text = String(bytes)
        // Supertonic style files are JSON objects holding style tensors.
        if (!text.trimStart().startsWith("{") || !text.contains("style", ignoreCase = true)) {
            throw IOException("This file does not look like a Supertonic voice style JSON")
        }
        customDir.mkdirs()
        var target = File(customDir, "$stem.json")
        var n = 2
        while (target.exists()) target = File(customDir, "$stem $n.json").also { n++ }
        target.writeBytes(bytes)
        Log.i(TAG, "Imported custom voice ${target.name}")
        return listVoices().first { it.id == CUSTOM_PREFIX + target.nameWithoutExtension }
    }

    override fun deleteCustomVoice(voiceId: String) {
        if (!voiceId.startsWith(CUSTOM_PREFIX)) return
        File(customDir, File(voiceId.removePrefix(CUSTOM_PREFIX)).name + ".json").delete()
    }

    companion object {
        const val ID = "supertonic"
        private const val TAG = "SupertonicEngine"
        private const val CUSTOM_PREFIX = "custom:"
        private const val GAIN = 2.5f
        val VERSIONS = listOf("v1", "v2", "v3")
        private val V2_LANGS = setOf("en", "ko", "es", "pt", "fr")

        private val PRESETS = listOf(
            "M1" to R.string.voice_m1, "M2" to R.string.voice_m2, "M3" to R.string.voice_m3,
            "M4" to R.string.voice_m4, "M5" to R.string.voice_m5,
            "F1" to R.string.voice_f1, "F2" to R.string.voice_f2, "F3" to R.string.voice_f3,
            "F4" to R.string.voice_f4, "F5" to R.string.voice_f5
        )

        val LANGUAGES = listOf(
            "en" to "English", "fr" to "French", "pt" to "Portuguese", "es" to "Spanish",
            "ko" to "Korean", "ja" to "Japanese", "ar" to "Arabic", "bg" to "Bulgarian",
            "cs" to "Czech", "da" to "Danish", "de" to "German", "el" to "Greek",
            "et" to "Estonian", "fi" to "Finnish", "hi" to "Hindi", "hr" to "Croatian",
            "hu" to "Hungarian", "id" to "Indonesian", "it" to "Italian", "lt" to "Lithuanian",
            "lv" to "Latvian", "nl" to "Dutch", "pl" to "Polish", "ro" to "Romanian",
            "ru" to "Russian", "sk" to "Slovak", "sl" to "Slovenian", "sv" to "Swedish",
            "tr" to "Turkish", "uk" to "Ukrainian", "vi" to "Vietnamese"
        )
        val LANGUAGE_CODES = LANGUAGES.map { it.first }

        fun languageName(code: String) = LANGUAGES.firstOrNull { it.first == code }?.second ?: code

        /**
         * Cheap language guess for a document sample: script detection first, then the existing
         * Latin-script heuristics, falling back to the device language.
         */
        fun detectLanguage(sample: String): String {
            val device = Locale.getDefault().language.lowercase(Locale.ROOT)
            val hint = if (device in LANGUAGE_CODES) device else "en"
            val text = sample.take(4000)
            fun count(r: Regex) = r.findAll(text).count()
            val letters = text.count { it.isLetter() }.coerceAtLeast(1)
            fun share(r: Regex) = count(r).toFloat() / letters
            return when {
                share(Regex("[\\u3040-\\u30FF]")) > 0.05f -> "ja"
                share(Regex("[\\uAC00-\\uD7A3]")) > 0.2f -> "ko"
                share(Regex("[\\u0600-\\u06FF]")) > 0.3f -> "ar"
                share(Regex("[\\u0900-\\u097F]")) > 0.3f -> "hi"
                share(Regex("[\\u0370-\\u03FF]")) > 0.3f -> "el"
                share(Regex("[\\u0400-\\u04FF]")) > 0.3f -> when {
                    Regex("[іїєґ]", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "uk"
                    hint in setOf("bg", "ru", "uk") -> hint
                    else -> "ru"
                }
                else -> LanguageDetector.detect(text, hint)
            }
        }
    }
}
