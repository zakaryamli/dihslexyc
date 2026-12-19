package com.brahmadeo.supertonic.tts.ui.reader

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.brahmadeo.supertonic.tts.data.SourceType
import com.brahmadeo.supertonic.tts.text.TextChunker
import kotlinx.coroutines.launch

private const val MAX_EDIT_CHARS = 300_000L

/** Paste new text, or (with [editDocumentId]) edit an existing document's text and re-chunk it. */
@Composable
fun PasteScreen(actions: AppActions, editDocumentId: Long?) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var text by remember { mutableStateOf(SharedInbox.pendingText ?: "") }
    var loading by remember { mutableStateOf(editDocumentId != null) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { SharedInbox.pendingText = null }
    LaunchedEffect(editDocumentId) {
        val id = editDocumentId ?: return@LaunchedEffect
        val doc = c.documents.documents.get(id)
        if (doc == null || c.documents.fullTextLength(id) > MAX_EDIT_CHARS) {
            snackbar.showSnackbar("This document is too large to edit on the phone.")
            actions.nav.popBackStack()
            return@LaunchedEffect
        }
        title = doc.title
        text = c.documents.fullText(id)
        loading = false
    }

    val chars = text.length
    val minutes = TextChunker.estimateDurationMs(text) / 60_000.0

    fun pasteClipboard() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
        if (clip.isNullOrBlank()) scope.launch { snackbar.showSnackbar("Clipboard is empty") }
        else text = if (text.isBlank()) clip else text + "\n\n" + clip
    }

    fun save() {
        if (text.isBlank() || saving) return
        saving = true
        val finalTitle = title.trim().ifBlank {
            text.trim().split(Regex("\\s+")).take(6).joinToString(" ").take(80)
        }
        c.appScope.launch {
            try {
                if (editDocumentId != null) {
                    val wasOpen = c.playback.currentDocumentId() == editDocumentId
                    if (wasOpen) c.playback.stop()
                    c.documents.replaceText(editDocumentId, finalTitle, text)
                    actions.nav.popBackStack()
                    snackbar.showSnackbar("Text updated")
                } else {
                    val id = c.documents.importParagraphs(finalTitle, null, SourceType.PASTE, null, TextChunker.paragraphsOf(text))
                    actions.nav.popBackStack()
                    c.playback.openDocument(id)
                    actions.openPlayer()
                }
            } catch (e: Exception) {
                saving = false
                snackbar.showSnackbar(e.message ?: "Couldn't save")
            }
        }
    }

    Column(Modifier.fillMaxSize().background(RC.Background).statusBarsPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { actions.nav.popBackStack() }) { Icon(Icons.Rounded.Close, "Close", tint = RC.TextPrimary) }
            Text(if (editDocumentId != null) "Edit text" else "Paste text", color = RC.TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = ::pasteClipboard) {
                Icon(Icons.Rounded.ContentPaste, null, tint = RC.TextPrimary)
                Spacer(Modifier.width(6.dp))
                Text("Paste", color = RC.TextPrimary)
            }
        }
        if (loading) {
            CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(32.dp), color = RC.White)
            return@Column
        }
        Column(Modifier.weight(1f).padding(horizontal = 20.dp)) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                singleLine = true,
                placeholder = { Text("Title (optional)", color = RC.TextMuted) },
                shape = RoundedCornerShape(16.dp),
                colors = fieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text("Paste or type the text you want to hear…", color = RC.TextMuted) },
                shape = RoundedCornerShape(16.dp),
                colors = fieldColors(),
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 17.sp, lineHeight = 25.sp),
                modifier = Modifier.fillMaxWidth().weight(1f)
            )
        }
        Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("%,d characters".format(chars), color = RC.TextPrimary, style = Tnum)
                Text(if (chars == 0) "—" else "≈ %.0f min listen".format(maxOf(1.0, minutes)), color = RC.TextMuted, style = Tnum)
            }
            PrimaryButton(
                if (saving) "Saving…" else if (editDocumentId != null) "Save" else "Save & Listen",
                enabled = text.isNotBlank() && !saving
            ) { save() }
        }
    }
}
