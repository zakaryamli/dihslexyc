package com.brahmadeo.supertonic.tts.ui.reader

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.brahmadeo.supertonic.tts.data.BookmarkEntity
import com.brahmadeo.supertonic.tts.engine.VoiceInfo
import com.brahmadeo.supertonic.tts.playback.PlaybackSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
private fun Sheet(onDismiss: () -> Unit, title: String, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(true), containerColor = RC.Sheet) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
            Text(title, color = RC.TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(16.dp))
            content()
        }
    }
}

@Composable
private fun OptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (selected) RC.Card else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = RC.TextPrimary, fontSize = 17.sp, modifier = Modifier.weight(1f))
        if (selected) Icon(Icons.Rounded.Check, null, tint = RC.Check)
    }
}

@Composable
fun SleepTimerSheet(s: PlaybackSnapshot, onDismiss: () -> Unit) {
    val p = LocalContainer.current.playback
    val remaining = s.sleepEndsAtElapsed?.let { it - SystemClock.elapsedRealtime() }
    Sheet(onDismiss, "Sleep timer") {
        if (remaining != null && remaining > 0) {
            Text("Stops in ${formatClock(remaining)}", color = RC.TextMuted, style = Tnum)
            Spacer(Modifier.height(8.dp))
        } else if (s.sleepAtChunkEnd) {
            Text("Stops at the end of this sentence", color = RC.TextMuted)
            Spacer(Modifier.height(8.dp))
        }
        for (m in listOf(5, 15, 30, 60)) OptionRow("$m minutes", false) { p.setSleepTimer(m); onDismiss() }
        OptionRow("End of current sentence", s.sleepAtChunkEnd) { p.setSleepAtEndOfChunk(); onDismiss() }
        OptionRow("Off", s.sleepEndsAtElapsed == null && !s.sleepAtChunkEnd) { p.cancelSleepTimer(); onDismiss() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpeedSheet(current: Float, onDismiss: () -> Unit) {
    val p = LocalContainer.current.playback
    var speed by remember { mutableFloatStateOf(current) }
    Sheet(onDismiss, "Playback speed") {
        Text(
            "%.2fx".format(speed),
            color = RC.TextPrimary, fontSize = 44.sp, fontWeight = FontWeight.SemiBold, style = Tnum,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
        Text(
            "Applied by the player with pitch preserved — no audio is regenerated.",
            color = RC.TextMuted, fontSize = 13.sp, modifier = Modifier.align(Alignment.CenterHorizontally)
        )
        Slider(
            value = speed,
            onValueChange = { speed = (Math.round(it * 20) / 20f) },
            onValueChangeFinished = { p.setSpeed(speed) },
            valueRange = 0.5f..3f,
            colors = SliderDefaults.colors(thumbColor = RC.White, activeTrackColor = RC.White, inactiveTrackColor = RC.TrackBase)
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (preset in listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)) {
                FilterPill(if (preset % 1f == 0f) "${preset.toInt()}x" else "${preset}x", abs(preset - speed) < 0.01f) {
                    speed = preset
                    p.setSpeed(preset)
                }
            }
        }
    }
}

private fun abs(f: Float) = kotlin.math.abs(f)

@Composable
fun TypographySheet(onDismiss: () -> Unit) {
    val c = LocalContainer.current
    val settings by c.settings.settings.collectAsState()
    Sheet(onDismiss, "Text & display") {
        IntSlider("Font size", settings.fontSizeSp, 18..26, suffix = " sp") { c.settings.setFontSize(it) }
        var spacing by remember { mutableFloatStateOf(settings.lineSpacing) }
        Column(Modifier.padding(vertical = 8.dp)) {
            Row {
                Text("Line spacing", color = RC.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Text("%.2f×".format(spacing), color = RC.TextPrimary, style = Tnum)
            }
            Slider(
                value = spacing,
                onValueChange = { spacing = (it * 20).roundToInt() / 20f },
                onValueChangeFinished = { c.settings.setLineSpacing(spacing) },
                valueRange = 1.3f..2f,
                colors = SliderDefaults.colors(thumbColor = RC.White, activeTrackColor = RC.White, inactiveTrackColor = RC.TrackBase)
            )
        }
        ChoiceRow("Typeface", listOf("Sans" to false, "Serif" to true), settings.serif) { c.settings.setSerif(it) }
        ToggleRow("Pure black background", "Best on OLED screens", settings.pureBlack) { c.settings.setPureBlack(it) }
    }
}

@Composable
fun VoiceQuickSheet(onDismiss: () -> Unit) {
    val c = LocalContainer.current
    val settings by c.settings.settings.collectAsState()
    val metas by c.db.voiceMetaDao().observeAll().collectAsState(initial = emptyList())
    val previewLoading by c.previews.loading.collectAsState()
    val previewPlaying by c.previews.playing.collectAsState()
    val engine = c.engines.getOrDefault(settings.activeEngineId)
    var voices by remember { mutableStateOf<List<VoiceInfo>>(emptyList()) }
    LaunchedEffect(engine.engineId, settings.readingLanguage) { voices = withContext(Dispatchers.IO) { runCatching { engine.refreshVoices() }.getOrDefault(emptyList()) } }
    val active = settings.voiceFor(engine.engineId, settings.fixedLanguage) ?: engine.defaultVoiceId()
    val metaByKey = metas.associateBy { it.voiceKey }
    val sorted = voices.sortedByDescending { metaByKey[key(it)]?.isFavorite == true }

    Sheet(onDismiss, "Voice · ${engine.displayName}") {
        LanguageSwitcher(Modifier.padding(bottom = 12.dp).layout { measurable, constraints ->
            // The sheet pads its content by 24dp; let the chip row run edge to edge.
            val extra = 48.dp.roundToPx()
            val p = measurable.measure(constraints.copy(maxWidth = constraints.maxWidth + extra))
            layout(constraints.maxWidth, p.height) { p.place(-extra / 2, 0) }
        })
        LazyColumn(Modifier.heightIn(max = 460.dp)) {
            items(sorted, key = { it.id }) { v ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .background(if (v.id == active) RC.Card else Color.Transparent)
                        .clickable {
                            c.settings.setVoice(engine.engineId, v.id)
                            c.appScope.launch {
                                val m = metaByKey[key(v)] ?: com.brahmadeo.supertonic.tts.data.VoiceMetaEntity(key(v))
                                c.db.voiceMetaDao().upsert(m.copy(lastUsedAt = System.currentTimeMillis()))
                            }
                            onDismiss()
                        }
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    VoiceAvatar(v.engineId + v.id, 44.dp, selected = v.id == active)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(voiceLabel(v, metaByKey[key(v)], v.id), color = RC.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                        Text(v.description, color = RC.TextMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Box(contentAlignment = Alignment.Center) {
                        if (previewLoading == key(v)) CircularProgressIndicator(Modifier.size(30.dp), color = RC.TextMuted, strokeWidth = 2.dp)
                        IconButton(onClick = { c.previews.toggle(engine.engineId, v.id, settings.fixedLanguage) }) {
                            Icon(if (previewPlaying == key(v) || previewLoading == key(v)) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, "Preview", tint = RC.TextPrimary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun BookmarksSheet(bookmarks: List<BookmarkEntity>, onJump: (Int) -> Unit, onDismiss: () -> Unit) {
    val c = LocalContainer.current
    Sheet(onDismiss, "Bookmarks") {
        if (bookmarks.isEmpty()) {
            Text("Tap the ribbon in the player to bookmark the current sentence.", color = RC.TextMuted)
        }
        LazyColumn(Modifier.heightIn(max = 460.dp)) {
            items(bookmarks, key = { it.id }) { b ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { onJump(b.chunkIndex); onDismiss() }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Sentence ${b.chunkIndex + 1}", color = RC.TextMuted, fontSize = 13.sp, style = Tnum)
                        Text(b.label, color = RC.TextPrimary, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { c.appScope.launch { c.documents.bookmarks.delete(b.id) } }) {
                        Icon(Icons.Rounded.Delete, "Remove bookmark", tint = RC.TextMuted)
                    }
                }
            }
        }
    }
}

@Composable
fun JumpDialog(s: PlaybackSnapshot, onDismiss: () -> Unit) {
    val p = LocalContainer.current.playback
    var target by remember { mutableFloatStateOf(s.chunkIndex.toFloat()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = RC.Card,
        title = { Text("Jump to sentence", color = RC.TextPrimary) },
        text = {
            Column {
                Text(
                    "${target.roundToInt() + 1} of ${s.totalChunks}  ·  ${(target / (s.totalChunks - 1).coerceAtLeast(1) * 100).roundToInt()}%",
                    color = RC.TextPrimary, style = Tnum
                )
                Slider(
                    value = target,
                    onValueChange = { target = it },
                    valueRange = 0f..(s.totalChunks - 1).coerceAtLeast(1).toFloat(),
                    colors = SliderDefaults.colors(thumbColor = RC.White, activeTrackColor = RC.White, inactiveTrackColor = RC.TrackBase)
                )
            }
        },
        confirmButton = { TextButton(onClick = { p.seekToChunk(target.roundToInt()); onDismiss() }) { Text("Jump", color = RC.TextPrimary) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = RC.TextPrimary) } }
    )
}
