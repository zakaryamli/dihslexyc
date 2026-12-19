package com.brahmadeo.supertonic.tts.ui.reader

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.brahmadeo.supertonic.tts.data.VoiceMetaEntity
import com.brahmadeo.supertonic.tts.engine.PhononEngine
import com.brahmadeo.supertonic.tts.engine.SupertonicEngine
import com.brahmadeo.supertonic.tts.engine.TtsEngine
import com.brahmadeo.supertonic.tts.engine.VoiceInfo
import com.brahmadeo.supertonic.tts.engine.resolveOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class VoiceFilter(val label: String) { ALL("All"), RECENTS("Recents"), FAVORITES("Favorites") }

@Composable
fun VoicesScreen() {
    val c = LocalContainer.current
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val settings by c.settings.settings.collectAsState()
    val metas by c.db.voiceMetaDao().observeAll().collectAsState(initial = emptyList())
    val readyModels by c.modelDownloads.ready.collectAsState()
    val previewLoading by c.previews.loading.collectAsState()
    val previewPlaying by c.previews.playing.collectAsState()
    val engine = c.engines.getOrDefault(settings.activeEngineId)

    var filter by remember { mutableStateOf(VoiceFilter.ALL) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    var showEngines by remember { mutableStateOf(false) }
    var aliasFor by remember { mutableStateOf<VoiceInfo?>(null) }
    var voicesVersion by remember { mutableIntStateOf(0) }
    var voices by remember { mutableStateOf<List<VoiceInfo>>(emptyList()) }

    LaunchedEffect(engine.engineId, voicesVersion, settings.optionsFor(engine.engineId), settings.readingLanguage) {
        voices = withContext(Dispatchers.IO) { runCatching { engine.refreshVoices() }.getOrDefault(emptyList()) }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) c.appScope.launch {
            try {
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "Voice.json"
                val info = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)!!.use { engine.importCustomVoice(name, it) }
                }
                voicesVersion++
                snackbar.showSnackbar("Imported voice ${info.displayName}")
            } catch (e: Exception) {
                snackbar.showSnackbar(e.message ?: "Import failed")
            }
        }
    }

    val metaByKey = metas.associateBy { it.voiceKey }
    val activeVoice = settings.voiceFor(engine.engineId, settings.fixedLanguage) ?: engine.defaultVoiceId()
    val language = settings.fixedLanguage ?: settings.optionsFor(engine.engineId)["lang"]?.takeIf { it != "auto" }
    val shown = voices
        .filter { v ->
            val meta = metaByKey[key(v)]
            when (filter) {
                VoiceFilter.ALL -> true
                VoiceFilter.RECENTS -> meta?.lastUsedAt != null
                VoiceFilter.FAVORITES -> meta?.isFavorite == true
            }
        }
        .filter { v ->
            query.isBlank() || v.displayName.contains(query, true) || v.description.contains(query, true) ||
                metaByKey[key(v)]?.customAlias?.contains(query, true) == true
        }
        .let { list -> if (filter == VoiceFilter.RECENTS) list.sortedByDescending { metaByKey[key(it)]?.lastUsedAt ?: 0 } else list }

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            if (searching) {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        query, { query = it },
                        placeholder = { Text("Search voices", color = RC.TextMuted) },
                        singleLine = true,
                        shape = RoundedCornerShape(999.dp),
                        colors = fieldColors(),
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { searching = false; query = "" }) { Icon(Icons.Rounded.Close, "Close search", tint = RC.TextPrimary) }
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 20.dp, top = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                    ScreenTitle("Voices", Modifier.weight(1f))
                    CircleIconButton(Icons.Rounded.Search, "Search voices", size = 60.dp) { searching = true }
                    Spacer(Modifier.width(12.dp))
                    CircleIconButton(Icons.Rounded.Tune, "Engine and audio settings", size = 60.dp) { showSettings = true }
                }
            }
        }
        item {
            LanguageSwitcher(Modifier.padding(top = 20.dp))
        }
        item {
            EngineCard(engine, onSwitch = { showEngines = true }, Modifier.padding(horizontal = 20.dp, vertical = 20.dp))
        }
        if (engine.engineId == PhononEngine.ID) {
            item { PhononSetupCard(settings.fixedLanguage?.takeIf { c.phonon.supports(it) } ?: "en", Modifier.padding(horizontal = 20.dp).padding(bottom = 16.dp)) }
            if (settings.fixedLanguage != null && !c.phonon.supports(settings.fixedLanguage)) item {
                Text("Phonon reads English, French and Arabic. Switch engine to read ${readingLanguageLabel(settings.readingLanguage)}.",
                    color = RC.Warning, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            }
        } else if (engine.engineId == SupertonicEngine.ID && readyModels.isEmpty()) {
            item { ModelSetupCard(c.modelDownloads, Modifier.padding(horizontal = 20.dp).padding(bottom = 16.dp)) }
        } else if (!engine.isAvailable) {
            item {
                Text(engine.unavailableReason() ?: "This engine is not available.", color = RC.Warning,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            }
        }
        item {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(VoiceFilter.entries) { f ->
                    FilterPill(
                        f.label, filter == f,
                        icon = when (f) {
                            VoiceFilter.ALL -> Icons.Rounded.Explore
                            VoiceFilter.RECENTS -> Icons.Rounded.History
                            VoiceFilter.FAVORITES -> Icons.Rounded.Favorite
                        }
                    ) { filter = f }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        if (shown.isEmpty()) {
            item {
                Text(
                    when (filter) {
                        VoiceFilter.FAVORITES -> "Tap the heart on a voice to keep it here."
                        VoiceFilter.RECENTS -> "Voices you pick will show up here."
                        else -> if (voices.isEmpty()) "No voices available for this engine yet." else "No voices match."
                    },
                    color = RC.TextMuted, modifier = Modifier.padding(24.dp)
                )
            }
        }
        items(shown, key = { it.engineId + it.id }) { voice ->
            val meta = metaByKey[key(voice)]
            VoiceRow(
                voice = voice,
                meta = meta,
                active = voice.id == activeVoice,
                previewState = when (key(voice)) {
                    previewLoading -> 1
                    previewPlaying -> 2
                    else -> 0
                },
                onSelect = {
                    c.settings.setVoice(engine.engineId, voice.id)
                    c.appScope.launch {
                        c.db.voiceMetaDao().upsert((meta ?: VoiceMetaEntity(key(voice))).copy(lastUsedAt = System.currentTimeMillis()))
                    }
                },
                onPreview = { c.previews.toggle(engine.engineId, voice.id, language) },
                onFavorite = {
                    c.appScope.launch {
                        c.db.voiceMetaDao().upsert((meta ?: VoiceMetaEntity(key(voice))).copy(isFavorite = !(meta?.isFavorite ?: false)))
                    }
                },
                onLongPress = { aliasFor = voice }
            )
        }
        if (engine.supportsCustomVoiceImport) {
            item {
                Row(
                    Modifier.fillMaxWidth().clickable { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(64.dp).clip(CircleShape).background(RC.Card), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.FileUpload, null, tint = RC.TextPrimary)
                    }
                    Spacer(Modifier.width(18.dp))
                    Column {
                        Text("Import voice style", color = RC.TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                        Text("Add a Supertonic voice-style .json file", color = RC.TextMuted, fontSize = 15.sp)
                    }
                }
            }
        }
    }

    if (showSettings) EngineSettingsSheet(onDismiss = { showSettings = false })
    if (showEngines) EngineSwitchSheet(onDismiss = { showEngines = false })

    aliasFor?.let { voice ->
        val meta = metaByKey[key(voice)]
        var alias by remember(voice.id) { mutableStateOf(meta?.customAlias ?: "") }
        AlertDialog(
            onDismissRequest = { aliasFor = null },
            containerColor = RC.Card,
            title = { Text("Voice name", color = RC.TextPrimary) },
            text = {
                OutlinedTextField(alias, { alias = it }, singleLine = true, placeholder = { Text(voice.displayName) }, colors = fieldColors())
            },
            confirmButton = {
                TextButton(onClick = {
                    c.appScope.launch {
                        c.db.voiceMetaDao().upsert((meta ?: VoiceMetaEntity(key(voice))).copy(customAlias = alias.trim().ifBlank { null }))
                    }
                    aliasFor = null
                }) { Text("Save", color = RC.TextPrimary) }
            },
            dismissButton = {
                Row {
                    if (voice.isCustom) TextButton(onClick = {
                        engine.deleteCustomVoice(voice.id)
                        voicesVersion++
                        aliasFor = null
                    }) { Text("Delete voice", color = RC.Danger) }
                    TextButton(onClick = { aliasFor = null }) { Text("Cancel", color = RC.TextPrimary) }
                }
            }
        )
    }
}

fun key(v: VoiceInfo) = "${v.engineId}:${v.id}"

/** Display name honoring the user's alias. */
fun voiceLabel(v: VoiceInfo?, meta: VoiceMetaEntity?, fallback: String): String =
    meta?.customAlias ?: v?.displayName ?: fallback

@Composable
private fun EngineCard(engine: TtsEngine, onSwitch: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(RC.Card).clickable(onClick = onSwitch).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(RC.CardHigh), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Memory, null, tint = RC.TextPrimary)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("${engine.displayName} · ${engine.subtitle}", color = RC.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Active text-to-speech engine", color = RC.TextMuted, fontSize = 13.sp)
        }
        Text("Switch", color = RC.TextPrimary, fontWeight = FontWeight.Medium,
            modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(RC.CardHigh).padding(horizontal = 14.dp, vertical = 8.dp))
    }
}

@Composable
private fun VoiceRow(
    voice: VoiceInfo,
    meta: VoiceMetaEntity?,
    active: Boolean,
    previewState: Int,
    onSelect: () -> Unit,
    onPreview: () -> Unit,
    onFavorite: () -> Unit,
    onLongPress: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = onSelect, onLongClick = onLongPress).padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box {
            VoiceAvatar(voice.engineId + voice.id, 84.dp, selected = active)
            if (active) Box(
                Modifier.align(Alignment.BottomEnd).size(26.dp).clip(CircleShape).background(RC.White),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Rounded.Check, "Selected", tint = RC.Background, modifier = Modifier.size(18.dp)) }
        }
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(1f)) {
            Text(voiceLabel(voice, meta, voice.id), color = RC.TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(voice.description, color = RC.TextMuted, fontSize = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            if (previewState == 1) CircularProgressIndicator(Modifier.size(36.dp), color = RC.TextMuted, strokeWidth = 2.dp)
            IconButton(onClick = onPreview) {
                Icon(if (previewState == 0) Icons.Rounded.PlayArrow else Icons.Rounded.Stop, "Preview voice", tint = RC.TextPrimary)
            }
        }
        IconButton(onClick = onFavorite) {
            Icon(
                if (meta?.isFavorite == true) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                "Favorite",
                tint = RC.TextPrimary,
                modifier = Modifier.size(30.dp)
            )
        }
    }
}

@Composable
fun EngineSwitchSheet(onDismiss: () -> Unit) {
    val c = LocalContainer.current
    val settings by c.settings.settings.collectAsState()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(true), containerColor = RC.Sheet) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
            Text("Text-to-speech engine", color = RC.TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            for (e in c.engines.all()) {
                val selected = e.engineId == settings.activeEngineId
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(if (selected) RC.Card else RC.Sheet)
                        .clickable { c.settings.setActiveEngine(e.engineId); onDismiss() }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected, null, colors = RadioButtonDefaults.colors(selectedColor = RC.White, unselectedColor = RC.TextMuted))
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(e.displayName, color = RC.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                        Text(e.subtitle, color = RC.TextMuted, fontSize = 14.sp)
                        e.unavailableReason()?.let { Text(it, color = RC.Warning, fontSize = 13.sp) }
                    }
                }
            }
        }
    }
}

/** Resolved option value for the active engine (with declared defaults). */
@Composable
fun activeEngineOptions(): Map<String, String> {
    val c = LocalContainer.current
    val settings by c.settings.settings.collectAsState()
    val engine = c.engines.getOrDefault(settings.activeEngineId)
    return engine.resolveOptions(settings.optionsFor(engine.engineId))
}
