package com.brahmadeo.supertonic.tts.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** A Phonon checkpoint on the Hugging Face Hub. */
data class PhononModel(
    val id: String,          // "40m-ar"
    val repo: String,        // "gradium/phonon-40m-ar"
    val language: String,    // the language it speaks
    val label: String,
    val sizeMb: Int,
    val gated: Boolean,
    val license: String
)

/**
 * How to reach gated files: a Read token, or the session of the in-app Hugging Face sign-in
 * (its cookie). Either is sent to huggingface.co only, never to the CDN it redirects to.
 */
data class HfAuth(val token: String? = null, val cookie: String? = null) {
    val present get() = !token.isNullOrBlank() || !cookie.isNullOrBlank()
}

data class PhononVoice(val id: String, val name: String, val language: String, val gender: String, val description: String, val file: String)

/**
 * Downloads and keeps Phonon checkpoints under filesDir/phonon/models/<id>/ and catalog voices under
 * filesDir/phonon/voices/. Network is used only when the user taps Download or picks a voice.
 */
class PhononModelStore(private val context: Context) {

    companion object {
        val MODELS = listOf(
            PhononModel("31m-en", "gradium/phonon-31m-en", "en", "Phonon 31M · English", 65, gated = false, license = "Apache 2.0"),
            PhononModel("40m-en", "gradium/phonon-40m-en", "en", "Phonon 40M · English", 75, gated = true, license = "CC BY-NC 4.0"),
            PhononModel("40m-fr", "gradium/phonon-40m-fr", "fr", "Phonon 40M · Français", 75, gated = true, license = "CC BY-NC 4.0"),
            PhononModel("40m-ar", "gradium/phonon-40m-ar", "ar", "Phonon 40M · العربية", 75, gated = true, license = "CC BY-NC 4.0")
        )
        val LANGUAGES = MODELS.map { it.language }.distinct()
        private val FILES = listOf("config.json", "tokenizer.json", "default-voice.safetensors", "model.q8.gguf")
        private const val VOICE_REPO = "gradium/phonon-voices"
        private const val BUFFER = 64 * 1024

        fun model(id: String?) = MODELS.firstOrNull { it.id == id }
        fun downloadKey(id: String) = "phonon:$id"
    }

    private val root = File(context.filesDir, "phonon")
    private val modelsDir = File(root, "models")
    private val voicesDir = File(root, "voices")

    private val _installed = MutableStateFlow(scanInstalled())
    val installed: StateFlow<Set<String>> = _installed

    val voices: List<PhononVoice> by lazy { loadVoiceCatalog() }

    fun dir(id: String) = File(modelsDir, id)
    fun isInstalled(id: String) = File(dir(id), ".ready").exists()
    fun refresh() { _installed.value = scanInstalled() }
    private fun scanInstalled() = MODELS.map { it.id }.filter(::isInstalled).toSet()

    fun delete(id: String) {
        dir(id).deleteRecursively()
        refresh()
    }

    fun voiceFile(v: PhononVoice) = File(voicesDir, v.file.substringAfterLast('/'))

    /** Downloads one checkpoint, resuming partial files. [token] is required for gated models. */
    suspend fun download(id: String, auth: HfAuth, onProgress: (String, Float, Long, Long) -> Unit) = withContext(Dispatchers.IO) {
        val model = model(id) ?: throw IllegalArgumentException("Unknown Phonon model $id")
        if (model.gated && !auth.present) {
            throw UserActionNeeded("${model.label} needs its Hugging Face terms accepted first. Tap “Get access to 40M models”.")
        }
        val target = dir(id).apply { mkdirs() }
        File(target, ".ready").delete()
        val sizes = FILES.map { name -> probe(model, name, auth) }
        val total = sizes.sum()
        var doneBefore = 0L
        for ((i, name) in FILES.withIndex()) {
            val out = File(target, name)
            if (out.exists() && out.length() == sizes[i]) { doneBefore += sizes[i]; continue }
            fetch(url(model.repo, name), out, auth, model) { written ->
                val done = doneBefore + written
                onProgress("${model.label} · $name", if (total > 0) done.toFloat() / total else 0f, done, total)
            }
            doneBefore += sizes[i]
        }
        File(target, ".ready").writeText(model.repo)
        refresh()
    }

    /** Downloads a catalog voice (public, ~250 KB) unless already on disk. */
    suspend fun ensureVoice(v: PhononVoice): File = withContext(Dispatchers.IO) {
        val out = voiceFile(v)
        if (out.exists() && out.length() > 0) return@withContext out
        voicesDir.mkdirs()
        fetch(url(VOICE_REPO, v.file), out, HfAuth(), null) {}
        out
    }

    /** True when [auth] can read the gated files of [model] (its terms were accepted). */
    suspend fun hasAccess(model: PhononModel, auth: HfAuth): Boolean = withContext(Dispatchers.IO) {
        if (!model.gated) return@withContext true
        if (!auth.present) return@withContext false
        runCatching { probe(model, "config.json", auth); true }.getOrDefault(false)
    }

    private fun url(repo: String, path: String) =
        "https://huggingface.co/$repo/resolve/main/" + path.split('/').joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    /**
     * Opens [url], following redirects by hand so credentials go to huggingface.co only: the CDN
     * it redirects to gets a signed URL and nothing else.
     */
    private fun connect(url: String, auth: HfAuth, range: String?): HttpURLConnection {
        var current = URL(url)
        repeat(6) {
            val conn = (current.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 30_000
                if (current.host == "huggingface.co") {
                    when {
                        !auth.token.isNullOrBlank() -> setRequestProperty("Authorization", "Bearer ${auth.token.trim()}")
                        !auth.cookie.isNullOrBlank() -> setRequestProperty("Cookie", auth.cookie)
                    }
                }
                if (range != null) setRequestProperty("Range", range)
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location == null) throw java.io.IOException("Redirect without a location")
                current = URL(current, location)
                return@repeat
            }
            return conn
        }
        throw java.io.IOException("Too many redirects")
    }

    private fun httpError(code: Int, model: PhononModel?): Exception = when (code) {
        401, 403 -> UserActionNeeded(
            "No access to ${model?.label ?: "this file"} yet. Tap “Get access to 40M models”, sign in and accept its terms, then download again."
        )
        404 -> Exception("File not found on Hugging Face (HTTP 404)")
        else -> Exception("HTTP $code from Hugging Face")
    }

    private fun probe(model: PhononModel, name: String, auth: HfAuth): Long {
        val conn = connect(url(model.repo, name), auth, "bytes=0-0")
        try {
            val code = conn.responseCode
            if (code != 200 && code != 206) throw httpError(code, model)
            conn.getHeaderField("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull()?.let { return it }
            return conn.contentLengthLong.coerceAtLeast(0)
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun fetch(url: String, out: File, auth: HfAuth, model: PhononModel?, onWritten: (Long) -> Unit) {
        val part = File(out.parentFile, out.name + ".part")
        var attempt = 0
        while (true) {
            try {
                val offset = if (part.exists()) part.length() else 0L
                val conn = connect(url, auth, if (offset > 0) "bytes=$offset-" else null)
                try {
                    val code = conn.responseCode
                    if (code == 416) { part.delete(); throw Exception("Range not satisfiable") }
                    if (code != 200 && code != 206) throw httpError(code, model)
                    val append = code == 206
                    var written = if (append) offset else 0L
                    conn.inputStream.use { input ->
                        FileOutputStream(part, append).use { output ->
                            val buf = ByteArray(BUFFER)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                output.write(buf, 0, n)
                                written += n
                                onWritten(written)
                            }
                        }
                    }
                } finally {
                    conn.disconnect()
                }
                if (out.exists()) out.delete()
                if (!part.renameTo(out)) throw java.io.IOException("Could not save ${out.name}")
                return
            } catch (e: UserActionNeeded) {
                throw e
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (++attempt >= 4) throw e
                kotlinx.coroutines.delay(1500L * attempt)
            }
        }
    }

    private fun loadVoiceCatalog(): List<PhononVoice> = runCatching {
        val arr = JSONArray(context.assets.open("phonon/voices.json").bufferedReader().use { it.readText() })
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            PhononVoice(o.getString("id"), o.getString("name"), o.getString("language"), o.optString("gender"), o.optString("description"), o.getString("file"))
        }
    }.getOrDefault(emptyList())
}
