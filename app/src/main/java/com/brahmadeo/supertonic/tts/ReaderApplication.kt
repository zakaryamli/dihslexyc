package com.brahmadeo.supertonic.tts

import android.app.Application
import androidx.room.Room
import com.brahmadeo.supertonic.tts.data.AppDatabase
import com.brahmadeo.supertonic.tts.data.DocumentRepository
import com.brahmadeo.supertonic.tts.data.SettingsRepository
import com.brahmadeo.supertonic.tts.engine.HttpTtsEngine
import com.brahmadeo.supertonic.tts.engine.ModelDownloadManager
import com.brahmadeo.supertonic.tts.engine.SupertonicEngine
import com.brahmadeo.supertonic.tts.engine.SystemTtsEngine
import com.brahmadeo.supertonic.tts.engine.TtsEngineRegistry
import com.brahmadeo.supertonic.tts.engine.PhononEngine
import com.brahmadeo.supertonic.tts.engine.PhononHandle
import com.brahmadeo.supertonic.tts.engine.PhononModelStore
import com.brahmadeo.supertonic.tts.engine.HfAuth
import com.brahmadeo.supertonic.tts.importer.PdfImporter
import com.brahmadeo.supertonic.tts.playback.AudioCache
import com.brahmadeo.supertonic.tts.playback.ListeningTracker
import com.brahmadeo.supertonic.tts.playback.PlaybackEngine
import com.brahmadeo.supertonic.tts.playback.SynthesisCoordinator
import com.brahmadeo.supertonic.tts.playback.VoicePreviewPlayer
import com.brahmadeo.supertonic.tts.utils.LexiconManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Manual dependency graph (one instance per process). */
class AppContainer(app: Application) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val db: AppDatabase = Room.databaseBuilder(app, AppDatabase::class.java, "reader.db")
        .fallbackToDestructiveMigration(true)
        .build()

    val settings = SettingsRepository(app, appScope)
    val audioCache = AudioCache(app)

    val phononModels = PhononModelStore(app)
    val phonon = PhononEngine(phononModels) { settings.current.optionsFor(PhononEngine.ID) }

    /** Register additional engines here; nothing else needs to change. */
    val engines = TtsEngineRegistry(
        listOf(
            SupertonicEngine(app) { settings.current.optionsFor(SupertonicEngine.ID) },
            phonon,
            SystemTtsEngine(app) { settings.current.optionsFor(SystemTtsEngine.ID) },
            HttpTtsEngine { settings.current.optionsFor(HttpTtsEngine.ID) }
        )
    )

    val documents = DocumentRepository(app, db, audioCache)
    val modelDownloads = ModelDownloadManager(app, appScope)
    val listening = ListeningTracker(db.statsDao(), settings, appScope)
    val coordinator = SynthesisCoordinator(engines, settings, db.chunkDao(), audioCache, appScope)
    val playback = PlaybackEngine(app, documents, coordinator, audioCache, settings, engines, listening, appScope)
    val previews = VoicePreviewPlayer(engines, coordinator, playback, appScope)
    val pdfImporter = PdfImporter(app, documents, appScope)

    init {
        // Phonon lists the voices of the language being read.
        appScope.launch { settings.settings.collect { phonon.setVoiceLanguage(it.fixedLanguage) } }
    }

    /** Downloads a Phonon checkpoint under the foreground download service. */
    fun downloadPhonon(id: String) {
        val auth = hfAuth()
        modelDownloads.run(PhononModelStore.downloadKey(id), onFinished = { phononModels.refresh() }) { progress ->
            phononModels.download(id, auth, progress)
        }
    }

    /** Downloads several Phonon checkpoints one after another. */
    fun downloadPhononAll(ids: List<String>) {
        val id = ids.firstOrNull() ?: return
        val auth = hfAuth()
        modelDownloads.run(PhononModelStore.downloadKey(id), onFinished = {
            phononModels.refresh()
            if (phononModels.isInstalled(id)) appScope.launch { downloadPhononAll(ids.drop(1)) }
        }) { progress -> phononModels.download(id, auth, progress) }
    }

    /** A pasted token if any, else the session from the in-app Hugging Face sign-in. Main thread. */
    fun hfAuth(): HfAuth = HfAuth(
        token = settings.current.hfToken.ifBlank { null },
        cookie = runCatching { android.webkit.CookieManager.getInstance().getCookie("https://huggingface.co") }.getOrNull()
    )

    /**
     * Engine to read [lang] with: the one last used for it, else Phonon when its model for that
     * language is installed, else Supertonic.
     */
    fun preferredEngineFor(lang: String): String {
        settings.current.engineByLanguage[lang]?.takeIf { engines[it] != null }?.let { return it }
        if (lang == "auto") return settings.current.activeEngineId
        val model = if (phonon.supports(lang)) phonon.modelFor(lang) else null
        return if (model != null && phononModels.isInstalled(model.id) && PhononHandle.runtimeAvailable()) PhononEngine.ID else SupertonicEngine.ID
    }

    /** The quick switch: read everything in [lang] from now on, with the right engine for it. */
    fun switchReadingLanguage(lang: String) = settings.setReadingLanguage(lang, preferredEngineFor(lang))
}

class ReaderApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        LexiconManager.load(this)
        container.appScope.launch { container.documents.cleanupStaleImports() }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::container.isInitialized) container.playback.onTrimMemory(level)
    }
}
