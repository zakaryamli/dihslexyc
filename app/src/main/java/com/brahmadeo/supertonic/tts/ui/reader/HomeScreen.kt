package com.brahmadeo.supertonic.tts.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.brahmadeo.supertonic.tts.data.DocumentEntity
import com.brahmadeo.supertonic.tts.engine.SupertonicEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun HomeScreen(actions: AppActions) {
    val c = LocalContainer.current
    val settings by c.settings.settings.collectAsState()
    val continueDoc by c.documents.documents.observeContinueListening().collectAsState(initial = null)
    val readyModels by c.modelDownloads.ready.collectAsState()
    val needsModel = settings.activeEngineId == SupertonicEngine.ID && readyModels.isEmpty()

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(bottom = 24.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 20.dp, top = 28.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ScreenTitle("Home", Modifier.weight(1f))
            CircleIconButton(Icons.Rounded.Search, "Search library", size = 60.dp) { actions.openLibrarySearch() }
        }

        if (needsModel) {
            ModelSetupCard(c.modelDownloads, Modifier.padding(horizontal = 20.dp, vertical = 20.dp))
        }
        if (settings.activeEngineId == com.brahmadeo.supertonic.tts.engine.PhononEngine.ID) {
            PhononSetupCard(
                settings.fixedLanguage?.takeIf { c.phonon.supports(it) } ?: "en",
                Modifier.padding(horizontal = 20.dp, vertical = 20.dp)
            )
        }

        continueDoc?.let { doc ->
            Spacer(Modifier.height(28.dp))
            SectionTitle("Continue listening", Modifier.padding(horizontal = 24.dp), muted = true)
            Spacer(Modifier.height(16.dp))
            ContinueCard(doc) {
                c.playback.openDocument(doc.id)
                actions.openPlayer()
            }
        }

        Spacer(Modifier.height(36.dp))
        SectionTitle("Bring your own", Modifier.padding(horizontal = 24.dp))
        Spacer(Modifier.height(16.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { ActionPill("Open webpage", Icons.Rounded.Language) { actions.openWeb() } }
            item { ActionPill("Upload PDF", Icons.Rounded.PictureAsPdf) { actions.pickPdf() } }
            item { ActionPill("Paste text", Icons.Rounded.ContentPaste) { actions.openPaste() } }
        }

        Spacer(Modifier.height(48.dp))
        MonthlyListeningWidget()
    }
}

@Composable
private fun ContinueCard(doc: DocumentEntity, onClick: () -> Unit) {
    val c = LocalContainer.current
    val snippet by produceState<String?>(null, doc.id, doc.lastChunkIndex) {
        value = withContext(Dispatchers.IO) { c.documents.chunks.get(doc.id, doc.lastChunkIndex)?.displayText }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DocumentCover(doc, Modifier.width(96.dp).height(144.dp))
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(1f)) {
            Text(doc.title, color = RC.TextPrimary, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(
                snippet ?: documentSourceLine(doc),
                color = RC.TextMuted,
                fontSize = 17.sp,
                lineHeight = 22.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ProgressRing(doc.progressFraction, size = 24.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    "${(doc.progressFraction * 100).toInt()}% · ${formatMinutes(doc.remainingMs)} left",
                    color = RC.TextMuted,
                    fontSize = 17.sp,
                    style = Tnum
                )
            }
        }
    }
}

@Composable
private fun MonthlyListeningWidget() {
    val c = LocalContainer.current
    val settings by c.settings.settings.collectAsState()
    val stats by c.listening.currentStats.collectAsState(initial = null)
    val month by c.listening.currentMonth.collectAsState(initial = YearMonth.now())
    var showDialog by remember { mutableStateOf(false) }

    val seconds = stats?.listenedSeconds ?: 0L
    val goalSeconds = settings.monthlyGoalMinutes * 60L
    val readout = if (settings.showStatsAsClock) {
        "%d:%02d".format(seconds / 3600, (seconds % 3600) / 60)
    } else {
        "${seconds / 60}"
    }
    val next = month.plusMonths(1).month.getDisplayName(TextStyle.SHORT, Locale.getDefault())

    Column(Modifier.fillMaxWidth().padding(horizontal = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            readout,
            color = RC.TextPrimary,
            fontSize = 104.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = (-2).sp,
            style = Tnum,
            modifier = Modifier.clip(RoundedCornerShape(16.dp)).clickable {
                c.settings.setShowStatsAsClock(!settings.showStatsAsClock)
            }
        )
        Text(
            if (settings.showStatsAsClock) "hours listened this month" else "minutes listened this month",
            color = RC.TextPrimary,
            fontSize = 21.sp,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(32.dp))
        val fraction = if (goalSeconds > 0) (seconds.toFloat() / goalSeconds).coerceIn(0f, 1f) else 0f
        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)).background(RC.GreenTrack)) {
            Box(Modifier.fillMaxWidth(fraction).height(8.dp).clip(RoundedCornerShape(50)).background(RC.Green))
        }
        Spacer(Modifier.height(28.dp))
        Text(
            "Monthly goal · %d:%02d hrs · Resets %s 1".format(settings.monthlyGoalMinutes / 60, settings.monthlyGoalMinutes % 60, next),
            color = RC.TextMuted,
            fontSize = 17.sp,
            style = Tnum,
            textAlign = TextAlign.Center,
            modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { showDialog = true }.padding(8.dp)
        )
    }

    if (showDialog) {
        val goals = listOf(60, 180, 300, 600, 900, 1200, 1800)
        AlertDialog(
            onDismissRequest = { showDialog = false },
            containerColor = RC.Card,
            title = { Text("Monthly goal", color = RC.TextPrimary) },
            text = {
                Column {
                    Text("Only time with audio playing counts. The counter restarts on the 1st of every month.", color = RC.TextMuted, fontSize = 14.sp)
                    Spacer(Modifier.height(14.dp))
                    for (g in goals) {
                        val selected = g == settings.monthlyGoalMinutes
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(if (selected) RC.CardHigh else RC.Card)
                                .clickable { c.listening.setGoalMinutes(g) }
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Text("${g / 60} h" + if (g % 60 != 0) " ${g % 60} min" else "", color = RC.TextPrimary, modifier = Modifier.weight(1f))
                            if (selected) Text("✓", color = RC.Check)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showDialog = false }) { Text("Done", color = RC.TextPrimary) } },
            dismissButton = {
                TextButton(onClick = { c.listening.resetCurrentMonth(); showDialog = false }) {
                    Text("Reset this month", color = RC.Danger)
                }
            }
        )
    }
}
