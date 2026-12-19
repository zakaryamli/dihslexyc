package com.brahmadeo.supertonic.tts.ui.reader

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.brahmadeo.supertonic.tts.data.DocumentEntity
import com.brahmadeo.supertonic.tts.data.LibrarySort
import com.brahmadeo.supertonic.tts.data.SourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class LibraryFilter(val label: String, val type: SourceType?) {
    ALL("All", null), WEB("Web", SourceType.WEB), PDF("PDF", SourceType.PDF), PASTED("Pasted", SourceType.PASTE)
}

@Composable
fun LibraryScreen(actions: AppActions, startSearching: Boolean) {
    val c = LocalContainer.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val settings by c.settings.settings.collectAsState()
    val all by c.documents.documents.observeLibrary().collectAsState(initial = null)

    var filter by remember { mutableStateOf(LibraryFilter.ALL) }
    var searching by remember { mutableStateOf(startSearching) }
    var query by remember { mutableStateOf("") }
    val selected = remember { mutableStateListOf<Long>() }
    val hidden = remember { mutableStateListOf<Long>() } // swiped away, waiting for undo
    var menuOpen by remember { mutableStateOf(false) }
    var showDeleteAll by remember { mutableStateOf(false) }
    var showSort by remember { mutableStateOf(false) }
    var confirmBatch by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<DocumentEntity?>(null) }
    var confirmDelete by remember { mutableStateOf<DocumentEntity?>(null) }

    val docs = remember(all, filter, query, settings.librarySort, hidden.toList()) {
        val base = all.orEmpty()
            .filter { it.id !in hidden }
            .filter { filter.type == null || it.sourceType == filter.type }
            .filter {
                query.isBlank() || it.title.contains(query, true) ||
                    (it.authorOrDomain?.contains(query, true) == true) ||
                    (it.sourceUrlOrPath?.contains(query, true) == true)
            }
        when (settings.librarySort) {
            LibrarySort.RECENT -> base // query already orders by last played
            LibrarySort.ADDED -> base.sortedByDescending { it.createdAt }
            LibrarySort.TITLE -> base.sortedBy { it.title.lowercase() }
            LibrarySort.DURATION -> base.sortedByDescending { it.totalEstimatedDurationMs }
        }
    }

    fun deleteNow(ids: List<Long>) {
        c.appScope.launch {
            ids.forEach {
                c.playback.onDocumentDeleted(it)
                c.documents.deleteDocument(it)
            }
        }
    }

    fun deleteWithUndo(doc: DocumentEntity) {
        hidden += doc.id
        scope.launch {
            val result = snackbar.showSnackbar("Deleted “${doc.title.take(40)}”", "Undo", duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) hidden.remove(doc.id)
            else { deleteNow(listOf(doc.id)); hidden.remove(doc.id) }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        // ---------------- header
        if (selected.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { selected.clear() }) { Icon(Icons.Rounded.Close, "Cancel selection", tint = RC.TextPrimary) }
                Text("${selected.size} selected", color = RC.TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                IconButton(onClick = { selected.clear(); selected.addAll(docs.map { it.id }) }) { Icon(Icons.Rounded.SelectAll, "Select all", tint = RC.TextPrimary) }
                IconButton(onClick = { confirmBatch = true }) { Icon(Icons.Rounded.Delete, "Delete selected", tint = RC.Danger) }
            }
        } else if (searching) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocus() }
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search your library", color = RC.TextMuted) },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Rounded.Search, null, tint = RC.TextMuted) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    shape = RoundedCornerShape(999.dp),
                    colors = fieldColors(),
                    modifier = Modifier.weight(1f).focusRequester(focus)
                )
                IconButton(onClick = { searching = false; query = "" }) { Icon(Icons.Rounded.Close, "Close search", tint = RC.TextPrimary) }
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 20.dp, top = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                ScreenTitle("Library", Modifier.weight(1f))
                CircleIconButton(Icons.Rounded.Search, "Search", size = 60.dp) { searching = true }
                Spacer(Modifier.width(12.dp))
                Box {
                    CircleIconButton(Icons.Rounded.MoreHoriz, "More options", size = 60.dp) { menuOpen = true }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, containerColor = RC.CardHigh) {
                        DropdownMenuItem(text = { Text("Sort by…") }, onClick = { menuOpen = false; showSort = true })
                        DropdownMenuItem(text = { Text("Select items") }, onClick = { menuOpen = false; docs.firstOrNull()?.let { selected += it.id } })
                        DropdownMenuItem(text = { Text("Clear audio cache only") }, onClick = {
                            menuOpen = false
                            c.appScope.launch {
                                val bytes = withContext(Dispatchers.IO) { c.audioCache.sizeBytes() }
                                c.documents.clearAudioCache()
                                snackbar.showSnackbar("Freed ${bytes / 1_048_576} MB of cached audio")
                            }
                        })
                        HorizontalDivider(color = RC.TrackBase)
                        DropdownMenuItem(
                            text = { Text("Delete all extractions", color = RC.Danger) },
                            leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = RC.Danger) },
                            onClick = { menuOpen = false; showDeleteAll = true }
                        )
                    }
                }
            }
        }

        // ---------------- filters
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(LibraryFilter.entries) { f -> FilterPill(f.label, filter == f) { filter = f } }
        }

        // ---------------- list
        when {
            all == null -> {}
            docs.isEmpty() -> EmptyLibrary(filtered = all.orEmpty().isNotEmpty(), actions = actions)
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(docs, key = { it.id }) { doc ->
                    SwipeableLibraryRow(
                        doc = doc,
                        selectionMode = selected.isNotEmpty(),
                        isSelected = doc.id in selected,
                        onClick = {
                            if (selected.isNotEmpty()) {
                                if (doc.id in selected) selected.remove(doc.id) else selected.add(doc.id)
                            } else {
                                c.playback.openDocument(doc.id)
                                actions.openPlayer()
                            }
                        },
                        onLongClick = { if (doc.id !in selected) selected.add(doc.id) },
                        onSwipeDelete = { deleteWithUndo(doc) },
                        onDelete = { confirmDelete = doc },
                        onRename = { renaming = doc },
                        onReset = { c.appScope.launch { c.documents.resetProgress(doc.id) } },
                        onOpenUrl = doc.sourceUrlOrPath?.takeIf { doc.sourceType == SourceType.WEB }?.let { url -> { actions.openWeb(url) } },
                        onEdit = { actions.openPaste(doc.id) }
                    )
                }
            }
        }
    }

    // ---------------- dialogs
    if (showDeleteAll) {
        val cacheBytes by produceState(0L) { value = withContext(Dispatchers.IO) { c.audioCache.sizeBytes() } }
        var wipeAudio by remember { mutableStateOf(true) }
        val count = all.orEmpty().size
        AlertDialog(
            onDismissRequest = { showDeleteAll = false },
            containerColor = RC.Card,
            title = { Text("Delete all extractions?", color = RC.TextPrimary) },
            text = {
                Column {
                    Text("$count item${if (count == 1) "" else "s"} with their text, progress and bookmarks will be removed. This can't be undone.", color = RC.TextMuted)
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(wipeAudio, { wipeAudio = it }, colors = CheckboxDefaults.colors(checkedColor = RC.White, checkmarkColor = RC.Background))
                        Text("Also delete cached audio (${cacheBytes / 1_048_576} MB)", color = RC.TextPrimary)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteAll = false
                    c.appScope.launch {
                        c.playback.onDocumentsCleared()
                        c.documents.deleteAll(wipeAudio)
                    }
                }) { Text("Delete all", color = RC.Danger) }
            },
            dismissButton = { TextButton(onClick = { showDeleteAll = false }) { Text("Cancel", color = RC.TextPrimary) } }
        )
    }

    if (confirmBatch) {
        AlertDialog(
            onDismissRequest = { confirmBatch = false },
            containerColor = RC.Card,
            title = { Text("Delete ${selected.size} item${if (selected.size == 1) "" else "s"}?", color = RC.TextPrimary) },
            text = { Text("Text, progress, bookmarks and cached audio will be removed.", color = RC.TextMuted) },
            confirmButton = {
                TextButton(onClick = {
                    deleteNow(selected.toList())
                    selected.clear()
                    confirmBatch = false
                }) { Text("Delete", color = RC.Danger) }
            },
            dismissButton = { TextButton(onClick = { confirmBatch = false }) { Text("Cancel", color = RC.TextPrimary) } }
        )
    }

    confirmDelete?.let { doc ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = RC.Card,
            title = { Text("Delete “${doc.title.take(60)}”?", color = RC.TextPrimary) },
            text = { Text("Text, progress, bookmarks and cached audio will be removed.", color = RC.TextMuted) },
            confirmButton = { TextButton(onClick = { deleteNow(listOf(doc.id)); confirmDelete = null }) { Text("Delete", color = RC.Danger) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel", color = RC.TextPrimary) } }
        )
    }

    renaming?.let { doc ->
        var title by remember(doc.id) { mutableStateOf(doc.title) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            containerColor = RC.Card,
            title = { Text("Rename", color = RC.TextPrimary) },
            text = { OutlinedTextField(title, { title = it }, singleLine = true, colors = fieldColors()) },
            confirmButton = {
                TextButton(onClick = {
                    c.appScope.launch { c.documents.rename(doc.id, title) }
                    renaming = null
                }) { Text("Save", color = RC.TextPrimary) }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel", color = RC.TextPrimary) } }
        )
    }

    if (showSort) {
        AlertDialog(
            onDismissRequest = { showSort = false },
            containerColor = RC.Card,
            title = { Text("Sort by", color = RC.TextPrimary) },
            text = {
                Column {
                    listOf(
                        LibrarySort.RECENT to "Recently played",
                        LibrarySort.ADDED to "Date added",
                        LibrarySort.TITLE to "Title",
                        LibrarySort.DURATION to "Duration"
                    ).forEach { (sort, label) ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(if (settings.librarySort == sort) RC.CardHigh else Color.Transparent)
                                .combinedClickable { c.settings.setLibrarySort(sort); showSort = false }
                                .padding(14.dp)
                        ) { Text(label, color = RC.TextPrimary) }
                    }
                }
            },
            confirmButton = {}
        )
    }
}

@Composable
fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = RC.TextPrimary,
    unfocusedTextColor = RC.TextPrimary,
    focusedBorderColor = RC.TextMuted,
    unfocusedBorderColor = RC.TrackBase,
    cursorColor = RC.White,
    focusedContainerColor = RC.Card,
    unfocusedContainerColor = RC.Card
)

@Composable
private fun SwipeableLibraryRow(
    doc: DocumentEntity,
    selectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onSwipeDelete: () -> Unit,
    onDelete: () -> Unit,
    onRename: () -> Unit,
    onReset: () -> Unit,
    onOpenUrl: (() -> Unit)?,
    onEdit: () -> Unit
) {
    val state = rememberSwipeToDismissBoxState()
    LaunchedEffect(state.currentValue) {
        if (state.currentValue == SwipeToDismissBoxValue.EndToStart) onSwipeDelete()
    }
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = !selectionMode,
        backgroundContent = {
            Box(Modifier.fillMaxSize().background(RC.Danger).padding(end = 28.dp), contentAlignment = Alignment.CenterEnd) {
                Icon(Icons.Rounded.Delete, "Delete", tint = Color.White)
            }
        }
    ) {
        var menu by remember { mutableStateOf(false) }
        Row(
            Modifier
                .fillMaxWidth()
                .background(if (isSelected) RC.Card else screenBackground(LocalPureBlack.current))
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selectionMode) {
                Icon(
                    if (isSelected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                    null,
                    tint = if (isSelected) RC.White else RC.TextMuted,
                    modifier = Modifier.padding(end = 14.dp).size(26.dp)
                )
            }
            DocumentCover(doc, Modifier.width(96.dp).height(136.dp))
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Text(documentSourceLine(doc), color = RC.TextMuted, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(doc.title, color = RC.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Medium, lineHeight = 26.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(documentStatusLine(doc), color = RC.TextMuted, fontSize = 17.sp, style = Tnum)
                    if (doc.isFinished) {
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.Rounded.CheckCircle, "Finished", tint = RC.Check, modifier = Modifier.size(22.dp))
                    }
                }
            }
            if (!selectionMode) Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreHoriz, "Item options", tint = RC.TextMuted) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = RC.CardHigh) {
                    DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; onRename() })
                    DropdownMenuItem(text = { Text("Reset progress") }, onClick = { menu = false; onReset() })
                    if (onOpenUrl != null) DropdownMenuItem(text = { Text("Open original URL") }, onClick = { menu = false; onOpenUrl() })
                    DropdownMenuItem(text = { Text("Edit text / re-chunk") }, onClick = { menu = false; onEdit() })
                    DropdownMenuItem(text = { Text("Delete", color = RC.Danger) }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

@Composable
private fun EmptyLibrary(filtered: Boolean, actions: AppActions) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            if (filtered) "Nothing matches" else "Your library is empty",
            color = RC.TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (filtered) "Try another filter or search." else "Import a webpage, a PDF or some text to start listening.",
            color = RC.TextMuted, fontSize = 16.sp
        )
        if (!filtered) {
            Spacer(Modifier.height(20.dp))
            PrimaryButton("Import content") { actions.openImportSheet() }
        }
    }
}
