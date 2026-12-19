package com.brahmadeo.supertonic.tts.ui.reader

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.LibraryBooks
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.brahmadeo.supertonic.tts.AppContainer
import com.brahmadeo.supertonic.tts.importer.PdfImporter
import com.brahmadeo.supertonic.tts.playback.PlayStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import androidx.compose.foundation.basicMarquee
import androidx.compose.ui.graphics.Color

val LocalContainer = compositionLocalOf<AppContainer> { error("No AppContainer") }
val LocalSnackbar = compositionLocalOf { SnackbarHostState() }

/** Things that arrive from outside the UI (share sheet, notification, file open). */
sealed interface IncomingAction {
    data class OpenUrl(val url: String) : IncomingAction
    data class PasteText(val text: String) : IncomingAction
    data class ImportPdf(val uri: Uri) : IncomingAction
    data object OpenPlayer : IncomingAction
}

/** Holds text shared into the app so it never travels through navigation arguments. */
object SharedInbox {
    var pendingText: String? = null
}

object Routes {
    const val HOME = "home"
    const val LIBRARY = "library?search={search}"
    const val VOICES = "voices"
    const val WEB = "web?url={url}"
    const val PASTE = "paste?docId={docId}"
    const val PLAYER = "player"
    const val HF_ACCESS = "hf_access"

    fun library(search: Boolean = false) = "library?search=$search"
    fun web(url: String? = null) = if (url == null) "web" else "web?url=" + Uri.encode(url)
    fun paste(docId: Long? = null) = if (docId == null) "paste" else "paste?docId=$docId"
}

class AppActions(
    val nav: NavHostController,
    val pickPdf: () -> Unit,
    val openImportSheet: () -> Unit
) {
    fun openPlayer() {
        if (nav.currentDestination?.route != Routes.PLAYER) nav.navigate(Routes.PLAYER) { launchSingleTop = true }
    }
    fun openWeb(url: String? = null) = nav.navigate(Routes.web(url))
    fun openPaste(docId: Long? = null) = nav.navigate(Routes.paste(docId))
    fun openLibrarySearch() = nav.navigate(Routes.library(true)) { launchSingleTop = true }
    fun openHfAccess() = nav.navigate(Routes.HF_ACCESS) { launchSingleTop = true }
}

/** For components deep in sheets that need to navigate. */
val LocalActions = compositionLocalOf<AppActions?> { null }

@Composable
fun ReaderApp(container: AppContainer, incoming: MutableStateFlow<IncomingAction?>) {
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showImport by remember { mutableStateOf(false) }

    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) container.pdfImporter.start(uri)
    }
    val actions = remember(nav) {
        AppActions(
            nav = nav,
            pickPdf = { pdfLauncher.launch(arrayOf("application/pdf")) },
            openImportSheet = { showImport = true }
        )
    }

    // Toasts from the player / previews.
    LaunchedEffect(Unit) {
        launch { container.playback.messages.collect { snackbar.showSnackbar(it) } }
        launch { container.previews.errors.collect { snackbar.showSnackbar(it) } }
    }

    // Share sheet / notification / file-open handling.
    val pending by incoming.collectAsState()
    LaunchedEffect(pending) {
        when (val action = pending) {
            is IncomingAction.OpenUrl -> actions.openWeb(action.url)
            is IncomingAction.PasteText -> {
                SharedInbox.pendingText = action.text
                actions.openPaste()
            }
            is IncomingAction.ImportPdf -> container.pdfImporter.start(action.uri)
            IncomingAction.OpenPlayer -> if (container.playback.state.value.hasDocument) actions.openPlayer()
            null -> {}
        }
        if (pending != null) incoming.value = null
    }

    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val showChrome = route == null || route == Routes.HOME || route.startsWith("library") || route == Routes.VOICES
    val pureBlack = LocalPureBlack.current

    androidx.compose.runtime.CompositionLocalProvider(
        LocalContainer provides container,
        LocalSnackbar provides snackbar,
        LocalActions provides actions
    ) {
        Scaffold(
            containerColor = screenBackground(pureBlack),
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (showChrome) {
                    Column(Modifier.background(screenBackground(pureBlack))) {
                        MiniPlayer(onOpen = actions::openPlayer)
                        BottomNav(route, nav, onImport = { showImport = true })
                    }
                }
            }
        ) { padding ->
            NavHost(
                navController = nav,
                startDestination = Routes.HOME,
                modifier = Modifier.fillMaxSize().padding(bottom = if (showChrome) padding.calculateBottomPadding() else 0.dp),
                enterTransition = { fadeIn(tween(160)) },
                exitTransition = { fadeOut(tween(120)) }
            ) {
                composable(Routes.HOME) { HomeScreen(actions) }
                composable(
                    Routes.LIBRARY,
                    arguments = listOf(navArgument("search") { type = NavType.BoolType; defaultValue = false })
                ) { entry -> LibraryScreen(actions, startSearching = entry.arguments?.getBoolean("search") == true) }
                composable(Routes.VOICES) { VoicesScreen() }
                composable(
                    Routes.WEB,
                    arguments = listOf(navArgument("url") { type = NavType.StringType; nullable = true; defaultValue = null }),
                    enterTransition = { slideInVertically(tween(260)) { it / 6 } + fadeIn(tween(200)) }
                ) { entry -> WebImportScreen(actions, initialUrl = entry.arguments?.getString("url")) }
                composable(
                    Routes.PASTE,
                    arguments = listOf(navArgument("docId") { type = NavType.LongType; defaultValue = -1L }),
                    enterTransition = { slideInVertically(tween(260)) { it / 6 } + fadeIn(tween(200)) }
                ) { entry ->
                    val id = entry.arguments?.getLong("docId")?.takeIf { it >= 0 }
                    PasteScreen(actions, editDocumentId = id)
                }
                composable(
                    Routes.HF_ACCESS,
                    enterTransition = { slideInVertically(tween(260)) { it / 6 } + fadeIn(tween(200)) }
                ) { HfAccessScreen(actions) }
                composable(
                    Routes.PLAYER,
                    enterTransition = { slideInVertically(tween(320)) { it } },
                    exitTransition = { fadeOut(tween(100)) },
                    popExitTransition = { slideOutVertically(tween(280)) { it } }
                ) { PlayerScreen(onCollapse = { nav.popBackStack() }, actions = actions) }
            }
        }

        if (showImport) {
            ImportSheet(
                onDismiss = { showImport = false },
                onWeb = { showImport = false; actions.openWeb() },
                onPdf = { showImport = false; actions.pickPdf() },
                onPaste = { showImport = false; actions.openPaste() }
            )
        }

        PdfImportDialog(onOpen = { id ->
            container.playback.openDocument(id)
            actions.openPlayer()
        })
    }
}

// ---------------------------------------------------------------- bottom navigation

private data class Tab(val label: String, val icon: ImageVector, val route: String?)

@Composable
private fun BottomNav(route: String?, nav: NavHostController, onImport: () -> Unit) {
    val tabs = listOf(
        Tab("Home", Icons.Rounded.Home, Routes.HOME),
        Tab("Import", Icons.Rounded.AddCircle, null),
        Tab("Library", Icons.AutoMirrored.Rounded.LibraryBooks, Routes.library()),
        Tab("Voices", Icons.Rounded.GraphicEq, Routes.VOICES)
    )
    Row(
        Modifier
            .fillMaxWidth()
            .background(RC.Background)
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceAround
    ) {
        for (tab in tabs) {
            val selected = when {
                tab.route == null -> false
                tab.route.startsWith("library") -> route?.startsWith("library") == true
                else -> route == tab.route
            }
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(if (selected) RC.NavActive else Color.Transparent)
                    .clickable {
                        if (tab.route == null) onImport()
                        // Plain tab switch: keep only Home below the tab. Saved/restored tab stacks
                        // mixed up Library (a route with an argument) with Voices.
                        else if (!selected) {
                            if (tab.route == Routes.HOME) nav.popBackStack(Routes.HOME, inclusive = false)
                            else nav.navigate(tab.route) {
                                popUpTo(Routes.HOME)
                                launchSingleTop = true
                            }
                        }
                    }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(tab.icon, tab.label, tint = if (selected) RC.White else RC.Inactive, modifier = Modifier.size(28.dp))
                Spacer(Modifier.height(4.dp))
                Text(tab.label, color = if (selected) RC.White else RC.Inactive, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

// ---------------------------------------------------------------- mini player

@Composable
private fun MiniPlayer(onOpen: () -> Unit) {
    val container = LocalContainer.current
    val s by container.playback.state.collectAsState()
    AnimatedVisibility(
        visible = s.hasDocument,
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut()
    ) {
        var dragged by remember { mutableStateOf(0f) }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, bottom = 8.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(RC.Card)
                .pointerInput(s.status) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            // Swipe down dismisses (only when not actively playing).
                            if (dragged > 60f && !s.isPlayingOrBuffering) container.playback.stop()
                            dragged = 0f
                        },
                        onVerticalDrag = { _, delta -> dragged += delta }
                    )
                }
                .clickable(onClick = onOpen)
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DocumentCover(s.title, s.sourceType, s.cover, Modifier.width(40.dp).height(52.dp), compact = true)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    s.title,
                    color = RC.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 1500)
                )
                Text(s.subtitle, color = RC.TextMuted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { container.playback.rewind() }) { SkipIcon(15, forward = false, size = 30.dp) }
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                val buffering = s.status == PlayStatus.BUFFERING
                if (buffering) CircularProgressIndicator(Modifier.size(40.dp), color = RC.TextMuted, strokeWidth = 2.dp)
                IconButton(onClick = { container.playback.togglePlayPause() }) {
                    Icon(
                        if (s.status == PlayStatus.PLAYING || buffering) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        "Play or pause",
                        tint = RC.White,
                        modifier = Modifier.size(34.dp)
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------- import sheet

@Composable
fun ImportSheet(onDismiss: () -> Unit, onWeb: () -> Unit, onPdf: () -> Unit, onPaste: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        containerColor = RC.Sheet,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = null
    ) {
        Column(Modifier.padding(horizontal = 24.dp).padding(top = 24.dp, bottom = 36.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text("Import content", color = RC.TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text("Choose how you want to import", color = RC.TextMuted, fontSize = 17.sp)
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "Close", tint = RC.TextPrimary, modifier = Modifier.size(28.dp)) }
            }
            Spacer(Modifier.height(20.dp))
            ImportRow(Icons.Rounded.Language, "Webpage Browser", "Paste a link, open the page, extract the text", onWeb)
            ImportRow(Icons.Rounded.PictureAsPdf, "Extract PDF", "Pick a PDF from your device", onPdf)
            ImportRow(Icons.Rounded.ContentPaste, "Paste Text", "Paste or type any text", onPaste)
        }
    }
}

@Composable
private fun ImportRow(icon: ImageVector, label: String, hint: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(RC.Card), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = RC.TextPrimary, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.width(18.dp))
        Column {
            Text(label, color = RC.TextPrimary, fontSize = 21.sp, fontWeight = FontWeight.Medium)
            Text(hint, color = RC.TextMuted, fontSize = 14.sp)
        }
    }
}

// ---------------------------------------------------------------- pdf progress

@Composable
private fun PdfImportDialog(onOpen: (Long) -> Unit) {
    val importer = LocalContainer.current.pdfImporter
    val state by importer.state.collectAsState()
    when (val s = state) {
        is PdfImporter.State.Running -> AlertDialog(
            onDismissRequest = {},
            containerColor = RC.Card,
            title = { Text("Importing PDF", color = RC.TextPrimary) },
            text = {
                Column {
                    Text(s.name, color = RC.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(12.dp))
                    if (s.total > 0) {
                        LinearProgressIndicator(
                            progress = { s.page / s.total.toFloat() },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
                            color = RC.White,
                            trackColor = RC.TrackBase,
                            drawStopIndicator = {}
                        )
                        Spacer(Modifier.height(8.dp))
                        Text("${s.phase} page ${s.page} of ${s.total}…", color = RC.TextPrimary, style = Tnum)
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = RC.White, trackColor = RC.TrackBase)
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = importer::cancel) { Text("Cancel", color = RC.TextPrimary) } }
        )
        is PdfImporter.State.Done -> LaunchedEffect(s.documentId) {
            importer.acknowledge()
            onOpen(s.documentId)
        }
        is PdfImporter.State.Failed -> AlertDialog(
            onDismissRequest = importer::acknowledge,
            containerColor = RC.Card,
            title = { Text("Couldn't import PDF", color = RC.TextPrimary) },
            text = { Text(s.message, color = RC.TextMuted) },
            confirmButton = { TextButton(onClick = importer::acknowledge) { Text("OK", color = RC.TextPrimary) } }
        )
        PdfImporter.State.Idle -> {}
    }
}
