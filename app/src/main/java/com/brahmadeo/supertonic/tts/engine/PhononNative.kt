package com.brahmadeo.supertonic.tts.engine

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure

/**
 * Binding to libptts_ffi.so, the C interface of the Phonon runtime (github.com/gradium-ai/xn-ptts,
 * MIT OR Apache-2.0), called through JNA. Adapted from that project's android/PhononTTS.kt.
 *
 * Every call blocks; make them off the main thread and from one thread at a time.
 */
internal class PhononHandle private constructor(private var handle: Pointer?) : AutoCloseable {

    private var onAudio: (FloatArray) -> Boolean = { true }
    private var thrown: Throwable? = null

    // A field, so the callback outlives every native call it is handed to.
    private val onFrame = Lib.FrameFn { pcm, n, _ ->
        try {
            onAudio(pcm.getFloatArray(0, n.toInt()))
        } catch (t: Throwable) {
            thrown = t
            false
        }
    }

    val voices: List<String> get() = names(lib().ptts_voices(open()))
    val languages: List<String> get() = names(lib().ptts_languages(open()))

    fun setVoice(name: String) = check(lib().ptts_set_voice(open(), name))
    fun addVoice(name: String, path: String) = check(lib().ptts_add_voice(open(), name, path))
    fun setLanguage(lang: String) = check(lib().ptts_set_language(open(), lang))
    fun setTemperature(t: Float) = check(lib().ptts_set_temperature(open(), t))
    fun setSeed(seed: Long) = lib().ptts_set_seed(open(), seed)

    /** Speaks [text]; [onAudio] gets 24 kHz mono floats as they are made. Return false to stop. */
    fun speak(text: String, onAudio: (FloatArray) -> Boolean): Result {
        this.onAudio = onAudio
        thrown = null
        val out = Result()
        val ok = lib().ptts_speak(open(), text, onFrame, null, out)
        thrown?.let { thrown = null; throw it }
        check(ok)
        return out
    }

    override fun close() {
        handle?.let { lib().ptts_free(it) }
        handle = null
    }

    private fun open() = handle ?: throw IllegalStateException("Phonon model is closed")

    private fun check(ok: Byte) {
        if (ok.toInt() == 0) throw IllegalStateException(lib().ptts_last_error(handle) ?: "Phonon call failed")
    }

    private fun names(block: Pointer): List<String> {
        val names = mutableListOf<String>()
        var offset = 0L
        while (true) {
            val name = block.getString(offset, "UTF-8")
            if (name.isEmpty()) return names
            names += name
            offset += name.toByteArray(Charsets.UTF_8).size + 1
        }
    }

    /** `PttsResult`; `size_t` is 64-bit on arm64. */
    @Structure.FieldOrder("frames", "samples", "ttfaMs", "totalMs")
    class Result : Structure() {
        @JvmField var frames: Int = 0
        @JvmField var samples: Long = 0
        @JvmField var ttfaMs: Double = 0.0
        @JvmField var totalMs: Double = 0.0
    }

    /** ptts.h. A C `bool` return is one byte, which JNA's Boolean (four) would misread. */
    @Suppress("FunctionName")
    private interface Lib : Library {
        fun ptts_new(dir: String, unit: Int, lang: String): Pointer?
        fun ptts_speak(h: Pointer, text: String, cb: FrameFn, user: Pointer?, out: Result): Byte
        fun ptts_voices(h: Pointer): Pointer
        fun ptts_set_voice(h: Pointer, name: String): Byte
        fun ptts_add_voice(h: Pointer, name: String, path: String): Byte
        fun ptts_set_language(h: Pointer, lang: String): Byte
        fun ptts_languages(h: Pointer): Pointer
        fun ptts_set_temperature(h: Pointer, temperature: Float): Byte
        fun ptts_set_seed(h: Pointer, seed: Long)
        fun ptts_last_error(h: Pointer?): String?
        fun ptts_free(h: Pointer)

        fun interface FrameFn : Callback {
            fun invoke(pcm: Pointer, n: Long, user: Pointer?): Boolean
        }
    }

    companion object {
        const val SAMPLE_RATE = 24_000

        @Volatile private var loaded: Lib? = null
        @Volatile private var loadError: String? = null

        private fun lib(): Lib = loaded ?: throw IllegalStateException(loadError ?: "Phonon runtime not loaded")

        /** True when libptts_ffi.so is in the APK and loads on this device. */
        @Synchronized
        fun runtimeAvailable(): Boolean {
            if (loaded != null) return true
            if (loadError != null) return false
            return try {
                loaded = Native.load("ptts_ffi", Lib::class.java)
                true
            } catch (t: Throwable) {
                loadError = "The Phonon runtime (libptts_ffi.so) is not part of this build."
                false
            }
        }

        fun runtimeError(): String? = loadError

        /**
         * Loads a checkpoint folder. [threads] only takes effect before the first model is opened in
         * the process (the runtime's thread pool is created once).
         */
        @Synchronized
        fun open(dir: String, lang: String, threads: Int): PhononHandle {
            if (!runtimeAvailable()) throw IllegalStateException(loadError)
            runCatching { android.system.Os.setenv("RAYON_NUM_THREADS", threads.coerceIn(1, 6).toString(), false) }
            val h = lib().ptts_new(dir, 0, lang)
                ?: throw IllegalStateException(lib().ptts_last_error(null) ?: "Could not load the Phonon model")
            return PhononHandle(h)
        }
    }
}
