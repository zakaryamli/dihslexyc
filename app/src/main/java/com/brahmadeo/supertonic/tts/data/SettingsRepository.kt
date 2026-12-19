package com.brahmadeo.supertonic.tts.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.brahmadeo.supertonic.tts.engine.SupertonicEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

private val Context.dataStore by preferencesDataStore(name = "reader_settings")

enum class SkipMode { SECONDS, CHUNKS }
enum class LibrarySort { RECENT, ADDED, TITLE, DURATION }

data class AppSettings(
    val activeEngineId: String = SupertonicEngine.ID,
    val voiceByEngine: Map<String, String> = emptyMap(),
    val engineOptions: Map<String, Map<String, String>> = emptyMap(),
    val lookaheadChunks: Int = 4,
    val cacheLimitMb: Int = 100,
    val idleUnloadMinutes: Int = 5,
    val monthlyGoalMinutes: Int = 600,
    val pureBlack: Boolean = false,
    val fontSizeSp: Int = 22,
    val lineSpacing: Float = 1.55f,
    val serif: Boolean = false,
    val skipMode: SkipMode = SkipMode.SECONDS,
    val defaultSpeed: Float = 1f,
    val showStatsAsClock: Boolean = true,
    val librarySort: LibrarySort = LibrarySort.RECENT,
    val blockImages: Boolean = false,
    val blockAds: Boolean = true,
    /** "auto" follows each document's detected language; otherwise every document is read in this one. */
    val readingLanguage: String = "auto",
    /** Engine last used for each reading language, so switching language also switches engine. */
    val engineByLanguage: Map<String, String> = emptyMap(),
    val hfToken: String = ""
) {
    fun voiceFor(engineId: String): String? = voiceByEngine[engineId]

    /** Voice for [engineId] in [lang]: the one picked for that language, else the engine-wide one. */
    fun voiceFor(engineId: String, lang: String?): String? =
        lang?.let { voiceByEngine["$engineId@$it"] } ?: voiceByEngine[engineId]

    val fixedLanguage: String? get() = readingLanguage.takeIf { it != "auto" }
    fun optionsFor(engineId: String): Map<String, String> = engineOptions[engineId].orEmpty()
}

class SettingsRepository(private val context: Context, scope: CoroutineScope) {

    private object K {
        val engine = stringPreferencesKey("active_engine")
        val lookahead = intPreferencesKey("lookahead")
        val cacheMb = intPreferencesKey("cache_mb")
        val idleUnload = intPreferencesKey("idle_unload_min")
        val goal = intPreferencesKey("monthly_goal_min")
        val pureBlack = booleanPreferencesKey("pure_black")
        val fontSize = intPreferencesKey("font_size")
        val lineSpacing = floatPreferencesKey("line_spacing")
        val serif = booleanPreferencesKey("serif")
        val skipMode = stringPreferencesKey("skip_mode")
        val speed = floatPreferencesKey("default_speed")
        val statsClock = booleanPreferencesKey("stats_clock")
        val sort = stringPreferencesKey("library_sort")
        val blockImages = booleanPreferencesKey("block_images")
        val blockAds = booleanPreferencesKey("block_ads")
        val readingLanguage = stringPreferencesKey("reading_language")
        val hfToken = stringPreferencesKey("hf_token")
        const val LANG_ENGINE_PREFIX = "langengine."
        const val VOICE_PREFIX = "voice."
        const val ENGINE_OPT_PREFIX = "engopt."
    }

    private fun parse(p: Preferences): AppSettings {
        val voices = HashMap<String, String>()
        val options = HashMap<String, HashMap<String, String>>()
        val langEngines = HashMap<String, String>()
        for ((key, value) in p.asMap()) {
            val name = key.name
            when {
                name.startsWith(K.LANG_ENGINE_PREFIX) -> langEngines[name.removePrefix(K.LANG_ENGINE_PREFIX)] = value.toString()
                name.startsWith(K.VOICE_PREFIX) -> voices[name.removePrefix(K.VOICE_PREFIX)] = value.toString()
                name.startsWith(K.ENGINE_OPT_PREFIX) -> {
                    val rest = name.removePrefix(K.ENGINE_OPT_PREFIX)
                    val engine = rest.substringBefore('.')
                    val opt = rest.substringAfter('.')
                    options.getOrPut(engine) { HashMap() }[opt] = value.toString()
                }
            }
        }
        val d = AppSettings()
        return AppSettings(
            activeEngineId = p[K.engine] ?: d.activeEngineId,
            voiceByEngine = voices,
            engineOptions = options,
            lookaheadChunks = (p[K.lookahead] ?: d.lookaheadChunks).coerceIn(2, 8),
            cacheLimitMb = (p[K.cacheMb] ?: d.cacheLimitMb).coerceIn(50, 500),
            idleUnloadMinutes = p[K.idleUnload] ?: d.idleUnloadMinutes,
            monthlyGoalMinutes = p[K.goal] ?: d.monthlyGoalMinutes,
            pureBlack = p[K.pureBlack] ?: d.pureBlack,
            fontSizeSp = (p[K.fontSize] ?: d.fontSizeSp).coerceIn(16, 30),
            lineSpacing = p[K.lineSpacing] ?: d.lineSpacing,
            serif = p[K.serif] ?: d.serif,
            skipMode = p[K.skipMode]?.let { runCatching { SkipMode.valueOf(it) }.getOrNull() } ?: d.skipMode,
            defaultSpeed = p[K.speed] ?: d.defaultSpeed,
            showStatsAsClock = p[K.statsClock] ?: d.showStatsAsClock,
            librarySort = p[K.sort]?.let { runCatching { LibrarySort.valueOf(it) }.getOrNull() } ?: d.librarySort,
            blockImages = p[K.blockImages] ?: d.blockImages,
            blockAds = p[K.blockAds] ?: d.blockAds,
            readingLanguage = p[K.readingLanguage] ?: d.readingLanguage,
            engineByLanguage = langEngines,
            hfToken = p[K.hfToken] ?: d.hfToken
        )
    }

    /** Small file; read once synchronously so engines and the player start with real values. */
    val settings: StateFlow<AppSettings> = context.dataStore.data
        .map(::parse)
        .stateIn(scope, SharingStarted.Eagerly, runBlocking { parse(context.dataStore.data.first()) })

    val current: AppSettings get() = settings.value

    private val writeScope = scope

    private fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        writeScope.launch { context.dataStore.edit { block(it) } }
    }

    /** Also remembers the engine for the current reading language. */
    fun setActiveEngine(id: String) = edit {
        it[K.engine] = id
        val lang = it[K.readingLanguage]
        if (lang != null && lang != "auto") it[stringPreferencesKey(K.LANG_ENGINE_PREFIX + lang)] = id
    }

    /** Switches the reading language and, in the same step, the engine to use for it. */
    fun setReadingLanguage(lang: String, engineId: String?) = edit {
        it[K.readingLanguage] = lang
        if (engineId != null) {
            it[K.engine] = engineId
            if (lang != "auto") it[stringPreferencesKey(K.LANG_ENGINE_PREFIX + lang)] = engineId
        }
    }

    /** Stores the voice engine-wide and, when a reading language is fixed, for that language too. */
    fun setVoice(engineId: String, voiceId: String) = edit {
        it[stringPreferencesKey(K.VOICE_PREFIX + engineId)] = voiceId
        val lang = it[K.readingLanguage]
        if (lang != null && lang != "auto") it[stringPreferencesKey(K.VOICE_PREFIX + "$engineId@$lang")] = voiceId
    }

    fun setHfToken(token: String) = edit { it[K.hfToken] = token.trim() }
    fun setEngineOption(engineId: String, key: String, value: String) =
        edit { it[stringPreferencesKey("${K.ENGINE_OPT_PREFIX}$engineId.$key")] = value }
    fun setLookahead(v: Int) = edit { it[K.lookahead] = v.coerceIn(2, 8) }
    fun setCacheLimitMb(v: Int) = edit { it[K.cacheMb] = v.coerceIn(50, 500) }
    fun setIdleUnloadMinutes(v: Int) = edit { it[K.idleUnload] = v }
    fun setMonthlyGoalMinutes(v: Int) = edit { it[K.goal] = v.coerceAtLeast(10) }
    fun setPureBlack(v: Boolean) = edit { it[K.pureBlack] = v }
    fun setFontSize(v: Int) = edit { it[K.fontSize] = v.coerceIn(16, 30) }
    fun setLineSpacing(v: Float) = edit { it[K.lineSpacing] = v }
    fun setSerif(v: Boolean) = edit { it[K.serif] = v }
    fun setSkipMode(v: SkipMode) = edit { it[K.skipMode] = v.name }
    fun setDefaultSpeed(v: Float) = edit { it[K.speed] = v }
    fun setShowStatsAsClock(v: Boolean) = edit { it[K.statsClock] = v }
    fun setLibrarySort(v: LibrarySort) = edit { it[K.sort] = v.name }
    fun setBlockImages(v: Boolean) = edit { it[K.blockImages] = v }
    fun setBlockAds(v: Boolean) = edit { it[K.blockAds] = v }
}
