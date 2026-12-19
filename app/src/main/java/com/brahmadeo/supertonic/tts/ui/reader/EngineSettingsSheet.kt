package com.brahmadeo.supertonic.tts.ui.reader

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.brahmadeo.supertonic.tts.LexiconActivity
import com.brahmadeo.supertonic.tts.data.SkipMode
import com.brahmadeo.supertonic.tts.engine.EngineSettingSpec
import com.brahmadeo.supertonic.tts.engine.SettingType
import com.brahmadeo.supertonic.tts.engine.PhononEngine
import com.brahmadeo.supertonic.tts.engine.SupertonicEngine
import com.brahmadeo.supertonic.tts.engine.resolveOptions
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun EngineSettingsSheet(onDismiss: () -> Unit, quick: Boolean = false) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val settings by c.settings.settings.collectAsState()
    val engine = c.engines.getOrDefault(settings.activeEngineId)
    val options = engine.resolveOptions(settings.optionsFor(engine.engineId))
    var showEngines by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(true), containerColor = RC.Sheet) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 36.dp)) {
            Text(if (quick) "Audio settings" else "Engine & audio", color = RC.TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(16.dp))

            NavRow("Engine", "${engine.displayName} · ${engine.subtitle}") { showEngines = true }

            SettingsHeader("${engine.displayName} settings")
            for (spec in engine.getConfigurableSettings()) {
                if (quick && spec.key !in setOf("steps", "lang")) continue
                SettingControl(spec, options[spec.key] ?: spec.defaultValue) { value ->
                    c.settings.setEngineOption(engine.engineId, spec.key, value)
                }
            }

            SettingsHeader("Playback & buffering")
            IntSlider(
                "Lookahead", settings.lookaheadChunks, 2..8,
                "Sentences generated ahead of the one playing. Higher = fewer stalls, more work up front."
            ) { c.settings.setLookahead(it) }
            ChoiceRow(
                "Skip buttons", listOf("Seconds (−15 / +30)" to SkipMode.SECONDS, "Sentences (◀ / ▶)" to SkipMode.CHUNKS),
                settings.skipMode
            ) { c.settings.setSkipMode(it) }

            if (!quick) {
                IntSlider("Audio cache limit", settings.cacheLimitMb, 50..500, "Older generated audio is evicted past this size.", step = 50, suffix = " MB") {
                    c.settings.setCacheLimitMb(it)
                }
                ChoiceRow(
                    "Unload model when idle",
                    listOf("Never" to 0, "1 min" to 1, "5 min" to 5, "15 min" to 15, "30 min" to 30),
                    settings.idleUnloadMinutes
                ) { c.settings.setIdleUnloadMinutes(it) }

                if (engine.engineId == PhononEngine.ID) {
                    SettingsHeader("Phonon models")
                    PhononModelsSection(onLeave = onDismiss)
                }
                if (engine.engineId == SupertonicEngine.ID) {
                    SettingsHeader("Supertonic models")
                    ModelFilesSection()
                    NavRow("Pronunciation dictionary", "Fix how words are spoken") {
                        context.startActivity(Intent(context, LexiconActivity::class.java))
                    }
                }

                SettingsHeader("Device")
                ToggleRow("Pure black background", "Turns off OLED pixels behind the UI", settings.pureBlack) { c.settings.setPureBlack(it) }
                NavRow("Battery optimization", "Exempt the app so generation keeps running with the screen off") {
                    runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                }
            }
        }
    }
    if (showEngines) EngineSwitchSheet(onDismiss = { showEngines = false })
}

@Composable
private fun ModelFilesSection() {
    val c = LocalContainer.current
    val ready by c.modelDownloads.ready.collectAsState()
    val state by c.modelDownloads.state.collectAsState()
    for (version in SupertonicEngine.VERSIONS) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(c.modelDownloads.describe(version), color = RC.TextPrimary, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val status = when {
                    state.running && state.version == version -> "Downloading… ${(state.progress * 100).toInt()}%"
                    version in ready -> "Downloaded"
                    state.error != null && state.version == version -> "Failed: ${state.error}"
                    else -> "Not downloaded"
                }
                Text(status, color = if (version in ready) RC.Check else RC.TextMuted, fontSize = 13.sp)
            }
            when {
                state.running && state.version == version -> TextButton(onClick = c.modelDownloads::cancel) { Text("Cancel", color = RC.TextPrimary) }
                version in ready -> TextButton(onClick = {
                    c.playback.stop()
                    c.appScope.launch { c.engines[SupertonicEngine.ID]?.unloadModel() }
                    c.modelDownloads.delete(version)
                }) { Text("Delete", color = RC.Danger) }
                else -> TextButton(enabled = !state.running, onClick = { c.modelDownloads.download(version) }) {
                    Text("Download", color = if (state.running) RC.TextMuted else RC.TextPrimary)
                }
            }
        }
    }
}

@Composable
fun SettingsHeader(text: String) {
    Spacer(Modifier.height(20.dp))
    Text(text.uppercase(), color = RC.TextMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
    Spacer(Modifier.height(8.dp))
    HorizontalDivider(color = RC.CardHigh)
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun SettingControl(spec: EngineSettingSpec, value: String, onChange: (String) -> Unit) {
    when (spec.type) {
        SettingType.SELECT -> if (spec.options.size > 5) {
            DropdownRow(spec.label, spec.options.map { it.label to it.value }, value, spec.description, onChange)
        } else {
            ChoiceRow(spec.label, spec.options.map { it.label to it.value }, value, spec.description, onChange)
        }
        SettingType.INT_RANGE -> IntSlider(spec.label, value.toIntOrNull() ?: spec.min, spec.min..spec.max, spec.description) {
            onChange(it.toString())
        }
        SettingType.BOOL -> ToggleRow(spec.label, spec.description, value == "true") { onChange(it.toString()) }
        SettingType.TEXT -> {
            var text by remember(spec.key) { mutableStateOf(value) }
            Column(Modifier.padding(vertical = 8.dp)) {
                OutlinedTextField(
                    text,
                    { text = it; onChange(it) },
                    label = { Text(spec.label) },
                    singleLine = true,
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                if (spec.description.isNotBlank()) Text(spec.description, color = RC.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChoiceRow(label: String, choices: List<Pair<String, T>>, selected: T, description: String = "", onSelect: (T) -> Unit) {
    Column(Modifier.padding(vertical = 8.dp)) {
        Text(label, color = RC.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        if (description.isNotBlank()) Text(description, color = RC.TextMuted, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((text, v) in choices) {
                val on = v == selected
                Box(
                    Modifier.clip(RoundedCornerShape(999.dp)).background(if (on) RC.White else RC.Card)
                        .clickable { onSelect(v) }.padding(horizontal = 14.dp, vertical = 9.dp)
                ) { Text(text, color = if (on) RC.Background else RC.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
            }
        }
    }
}

@Composable
private fun DropdownRow(label: String, choices: List<Pair<String, String>>, selected: String, description: String, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.padding(vertical = 8.dp)) {
        Text(label, color = RC.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        if (description.isNotBlank()) Text(description, color = RC.TextMuted, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        Box {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(RC.Card).clickable { open = true }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(choices.firstOrNull { it.second == selected }?.first ?: selected, color = RC.TextPrimary, modifier = Modifier.weight(1f))
                Icon(Icons.Rounded.ArrowDropDown, null, tint = RC.TextMuted)
            }
            DropdownMenu(open, { open = false }, containerColor = RC.CardHigh, modifier = Modifier.height(360.dp)) {
                for ((text, v) in choices) DropdownMenuItem(text = { Text(text) }, onClick = { onSelect(v); open = false })
            }
        }
    }
}

@Composable
fun IntSlider(label: String, value: Int, range: IntRange, description: String = "", step: Int = 1, suffix: String = "", onChange: (Int) -> Unit) {
    var local by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Column(Modifier.padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = RC.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text("${local.roundToInt()}$suffix", color = RC.TextPrimary, style = Tnum)
        }
        if (description.isNotBlank()) Text(description, color = RC.TextMuted, fontSize = 13.sp)
        Slider(
            value = local,
            onValueChange = { local = (Math.round(it / step) * step).toFloat() },
            onValueChangeFinished = { onChange(local.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = ((range.last - range.first) / step - 1).coerceAtLeast(0),
            colors = SliderDefaults.colors(thumbColor = RC.White, activeTrackColor = RC.White, inactiveTrackColor = RC.TrackBase,
                activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent)
        )
    }
}

@Composable
fun ToggleRow(label: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = RC.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            if (description.isNotBlank()) Text(description, color = RC.TextMuted, fontSize = 13.sp)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked, onChange, colors = SwitchDefaults.colors(checkedThumbColor = RC.Background, checkedTrackColor = RC.White))
    }
}

@Composable
fun NavRow(label: String, value: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = RC.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(value, color = RC.TextMuted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = RC.TextMuted)
    }
}
