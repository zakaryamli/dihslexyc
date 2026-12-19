package com.brahmadeo.supertonic.tts.ui.reader

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.brahmadeo.supertonic.tts.engine.PhononEngine
import com.brahmadeo.supertonic.tts.engine.PhononHandle
import com.brahmadeo.supertonic.tts.engine.PhononModel
import com.brahmadeo.supertonic.tts.engine.PhononModelStore
import com.brahmadeo.supertonic.tts.engine.SupertonicEngine
import kotlinx.coroutines.launch

/** Languages shown as one-tap chips; the rest are under "More". */
private val QUICK_LANGUAGES = listOf("en" to "English", "fr" to "Français", "ar" to "العربية")

/**
 * One tap reads everything in a language, with the engine last used for it (Phonon for Arabic and
 * French when their models are installed). Replaces the unreliable auto-detection.
 */
@Composable
fun LanguageSwitcher(modifier: Modifier = Modifier) {
    val c = LocalContainer.current
    val settings by c.settings.settings.collectAsState()
    c.phononModels.installed.collectAsState().value // re-evaluate engine hints after downloads
    var showMore by remember { mutableStateOf(false) }
    val current = settings.readingLanguage
    val extra = current.takeIf { it != "auto" && QUICK_LANGUAGES.none { q -> q.first == it } }
    val chips = buildList {
        add("auto" to "Auto")
        addAll(QUICK_LANGUAGES)
        if (extra != null) add(extra to SupertonicEngine.languageName(extra))
    }

    Column(modifier) {
        Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Translate, null, tint = RC.TextMuted)
            Spacer(Modifier.width(8.dp))
            Text("Reading language", color = RC.TextMuted, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.height(10.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(chips, key = { it.first }) { (code, label) ->
                val selected = code == current
                val engineName = if (code == "auto") "Detect per document"
                else c.engines[c.preferredEngineFor(code)]?.displayName ?: ""
                LanguageChip(label, engineName, selected) { c.switchReadingLanguage(code) }
            }
            item { LanguageChip("More", "All languages", false) { showMore = true } }
        }
    }

    if (showMore) {
        AlertDialog(
            onDismissRequest = { showMore = false },
            containerColor = RC.Card,
            title = { Text("Reading language", color = RC.TextPrimary) },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(SupertonicEngine.LANGUAGES) { (code, name) ->
                        Text(
                            name + if (code == current) "  ✓" else "",
                            color = RC.TextPrimary, fontSize = 17.sp,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .clickable { c.switchReadingLanguage(code); showMore = false }
                                .padding(vertical = 12.dp, horizontal = 8.dp)
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showMore = false }) { Text("Close", color = RC.TextPrimary) } }
        )
    }
}

@Composable
private fun LanguageChip(label: String, sub: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(18.dp))
            .background(if (selected) RC.White else RC.Card)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp)
    ) {
        Text(label, color = if (selected) RC.Background else RC.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(sub, color = if (selected) RC.Background.copy(alpha = 0.7f) else RC.TextMuted, fontSize = 12.sp, maxLines = 1)
    }
}

/** Shown in Voices when Phonon is active but the model for the reading language isn't installed yet. */
@Composable
fun PhononSetupCard(lang: String, modifier: Modifier = Modifier) {
    val c = LocalContainer.current
    val installed by c.phononModels.installed.collectAsState()
    val state by c.modelDownloads.state.collectAsState()
    val settings by c.settings.settings.collectAsState()
    val model = c.phonon.modelFor(lang) ?: return
    if (model.id in installed) return
    val key = PhononModelStore.downloadKey(model.id)
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(RC.Card).padding(18.dp)) {
        Text("Download ${model.label}", color = RC.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Text("${model.sizeMb} MB · ${model.license} · runs offline afterwards", color = RC.TextMuted, fontSize = 14.sp)
        if (!PhononHandle.runtimeAvailable()) {
            Spacer(Modifier.height(8.dp))
            Text(PhononHandle.runtimeError() ?: "Phonon runtime missing.", color = RC.Warning, fontSize = 14.sp)
        }
        if (model.gated) {
            Spacer(Modifier.height(6.dp))
            Text("Gradium asks you to accept its terms on Hugging Face once. The app walks you through it.",
                color = RC.TextMuted, fontSize = 14.sp)
        }
        Spacer(Modifier.height(12.dp))
        val actions = LocalActions.current
        if (model.gated && !(state.version == key && state.running) && actions != null) {
            PrimaryButton("Get access & download", icon = Icons.Rounded.Download) { actions.openHfAccess() }
            if (state.version == key && state.error != null) {
                Spacer(Modifier.height(8.dp))
                Text(state.error!!, color = RC.Warning, fontSize = 14.sp)
            }
        } else {
            DownloadControls(model, state.version == key, state.running, state.progress, state.error.takeIf { state.version == key })
        }
    }
}

@Composable
private fun DownloadControls(model: PhononModel, mine: Boolean, running: Boolean, progress: Float, error: String?) {
    val c = LocalContainer.current
    if (mine && running) {
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = RC.White, trackColor = RC.TrackBase, drawStopIndicator = {})
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${(progress * 100).toInt()}%", color = RC.TextMuted, style = Tnum, modifier = Modifier.weight(1f))
            TextButton(onClick = c.modelDownloads::cancel) { Text("Cancel", color = RC.TextPrimary) }
        }
    } else {
        if (error != null) {
            Text(error, color = RC.Warning, fontSize = 14.sp)
            Spacer(Modifier.height(8.dp))
        }
        PrimaryButton(if (error != null) "Retry download" else "Download", enabled = !running, icon = Icons.Rounded.Download) {
            c.downloadPhonon(model.id)
        }
    }
}

/** Settings section: Hugging Face token plus the four Phonon checkpoints. */
@Composable
fun PhononModelsSection(onLeave: () -> Unit = {}) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val settings by c.settings.settings.collectAsState()
    val installed by c.phononModels.installed.collectAsState()
    val state by c.modelDownloads.state.collectAsState()
    var token by remember { mutableStateOf(settings.hfToken) }
    var showToken by remember { mutableStateOf(settings.hfToken.isNotBlank()) }
    val actions = LocalActions.current

    fun open(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    fun getAccess() { onLeave(); actions?.openHfAccess() }

    if (!PhononHandle.runtimeAvailable()) {
        Text(PhononHandle.runtimeError() ?: "Phonon runtime missing.", color = RC.Warning, fontSize = 14.sp, modifier = Modifier.padding(vertical = 6.dp))
    }
    Text(
        "The 40M models (Arabic, French, English) are gated by Gradium on Hugging Face: sign in once and accept their terms (CC BY-NC 4.0, non-commercial use).",
        color = RC.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp)
    )
    PrimaryButton("Get access to 40M models", icon = Icons.Rounded.Download, modifier = Modifier.fillMaxWidth()) { getAccess() }
    TextButton(onClick = { showToken = !showToken }, contentPadding = PaddingValues(0.dp)) {
        Text(if (showToken) "Hide token option" else "Use a Hugging Face token instead", color = RC.TextMuted, fontSize = 13.sp)
    }
    if (showToken) {
        OutlinedTextField(
            token,
            { token = it; c.settings.setHfToken(it) },
            label = { Text("Hugging Face token") },
            placeholder = { Text("hf_…") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            colors = fieldColors(),
            modifier = Modifier.fillMaxWidth()
        )
        TextButton(onClick = { open("https://huggingface.co/settings/tokens") }, contentPadding = PaddingValues(0.dp)) {
            Text("Create a token on huggingface.co", color = RC.TextPrimary, fontSize = 14.sp)
        }
    }
    for (m in PhononModelStore.MODELS) {
        val key = PhononModelStore.downloadKey(m.id)
        val mine = state.version == key
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m.label, color = RC.TextPrimary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val status = when {
                    mine && state.running -> "Downloading… ${(state.progress * 100).toInt()}%"
                    m.id in installed -> "Downloaded"
                    mine && state.error != null -> state.error!!
                    else -> "${m.sizeMb} MB · ${m.license}" + if (m.gated) " · gated" else ""
                }
                Text(status, color = if (m.id in installed) RC.Check else if (mine && state.error != null) RC.Warning else RC.TextMuted, fontSize = 13.sp)
                if (m.gated && m.id !in installed) {
                    Text("Accept terms", color = RC.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable { getAccess() }.padding(vertical = 4.dp))
                }
            }
            when {
                mine && state.running -> TextButton(onClick = c.modelDownloads::cancel) { Text("Cancel", color = RC.TextPrimary) }
                m.id in installed -> TextButton(onClick = {
                    c.playback.stop()
                    c.appScope.launch {
                        c.phonon.unloadModel()
                        c.phononModels.delete(m.id)
                    }
                }) { Text("Delete", color = RC.Danger) }
                else -> TextButton(enabled = !state.running, onClick = { c.downloadPhonon(m.id) }) {
                    Text("Download", color = if (state.running) RC.TextMuted else RC.TextPrimary)
                }
            }
        }
    }
}

/** Engine name helper for the player chip. */
fun readingLanguageLabel(code: String): String = when (code) {
    "auto" -> "Auto"
    else -> QUICK_LANGUAGES.firstOrNull { it.first == code }?.second ?: PhononEngine.langName(code)
}
