package com.brahmadeo.supertonic.tts.ui.reader

import android.app.Activity
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.brahmadeo.supertonic.tts.data.ChunkDao
import com.brahmadeo.supertonic.tts.data.ChunkText
import com.brahmadeo.supertonic.tts.data.SkipMode
import com.brahmadeo.supertonic.tts.playback.PlayStatus
import com.brahmadeo.supertonic.tts.playback.PlaybackSnapshot
import com.brahmadeo.supertonic.tts.playback.WordTiming
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

/**
 * Windowed text loader: only ~pages of 50 chunks around what's on screen live in memory, so a
 * multi-thousand-chunk PDF scrolls with flat RAM.
 */
class ChunkTextPager(private val dao: ChunkDao, private val docId: Long, private val scope: CoroutineScope) {
    private val pages = mutableStateMapOf<Int, List<ChunkText>>()
    private val loading = HashSet<Int>()

    fun get(index: Int): ChunkText? {
        val p = index / PAGE
        val page = pages[p]
        if (page == null) {
            request(p)
            return null
        }
        return page.getOrNull(index - p * PAGE)
    }

    private fun request(p: Int) {
        if (!loading.add(p)) return
        scope.launch {
            val rows = withContext(Dispatchers.IO) { dao.textRange(docId, p * PAGE, (p + 1) * PAGE) }
            pages[p] = rows
            loading.remove(p)
            pages.keys.filter { abs(it - p) > KEEP_PAGES }.forEach { pages.remove(it) }
        }
    }

    companion object {
        private const val PAGE = 50
        private const val KEEP_PAGES = 6
    }
}

@Composable
fun PlayerScreen(onCollapse: () -> Unit, actions: AppActions) {
    val c = LocalContainer.current
    val s by c.playback.state.collectAsState()
    val settings by c.settings.settings.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current

    if (!s.hasDocument) {
        LaunchedEffect(Unit) { onCollapse() }
        Box(Modifier.fillMaxSize().background(screenBackground(settings.pureBlack)))
        return
    }

    val pager = remember(s.documentId, s.totalChunks) { ChunkTextPager(c.documents.chunks, s.documentId, scope) }
    val bookmarks by remember(s.documentId) { c.documents.bookmarks.observe(s.documentId) }.collectAsState(initial = emptyList())
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = s.chunkIndex)
    var autoFollow by remember { mutableStateOf(true) }
    var sheet by remember { mutableStateOf<PlayerSheet?>(null) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }

    ImmersiveMode(fullscreen)
    BackHandler(enabled = fullscreen) { fullscreen = false }

    Column(
        Modifier.fillMaxSize().background(screenBackground(settings.pureBlack))
            .then(if (fullscreen) Modifier else Modifier.statusBarsPadding().navigationBarsPadding())
    ) {
        // ---------------- header (hidden in full-screen reading)
        AnimatedVisibility(!fullscreen, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onCollapse, modifier = Modifier.size(56.dp)) {
                Icon(Icons.Rounded.KeyboardArrowDown, "Collapse player", tint = RC.TextPrimary, modifier = Modifier.size(40.dp))
            }
            Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                Text(s.title, color = RC.TextPrimary, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(s.subtitle, color = RC.TextMuted, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Rounded.MoreHoriz, "More", tint = RC.TextPrimary, modifier = Modifier.size(30.dp))
                }
                DropdownMenu(menu, { menu = false }, containerColor = RC.CardHigh) {
                    DropdownMenuItem(text = { Text("Full-screen reading") }, onClick = { menu = false; fullscreen = true })
                    DropdownMenuItem(text = { Text("Jump to sentence…") }, onClick = { menu = false; sheet = PlayerSheet.JUMP })
                    DropdownMenuItem(text = { Text("Bookmarks") }, onClick = { menu = false; sheet = PlayerSheet.BOOKMARKS })
                    DropdownMenuItem(text = { Text("Text & font settings") }, onClick = { menu = false; sheet = PlayerSheet.TYPOGRAPHY })
                    DropdownMenuItem(
                        text = { Text("Retry failed sentences", color = if (s.failedChunks.isEmpty()) RC.TextMuted else RC.TextPrimary) },
                        enabled = s.failedChunks.isNotEmpty(),
                        onClick = { menu = false; c.playback.retryAllFailed() }
                    )
                    DropdownMenuItem(text = { Text("Export text") }, onClick = { menu = false; exportText(context, c, s) })
                    DropdownMenuItem(text = { Text("Delete item", color = RC.Danger) }, onClick = { menu = false; confirmDelete = true })
                }
            }
        }
        }

        // ---------------- lyrics
        Box(Modifier.weight(1f)) {
            LyricsList(s, pager, listState, onUserScroll = { autoFollow = false }, settings.fontSizeSp, settings.lineSpacing, settings.serif,
                topPadding = if (fullscreen) 72.dp else 24.dp)
            if (fullscreen) {
                FullscreenOverlay(
                    s = s,
                    following = autoFollow,
                    onPlayPause = { c.playback.togglePlayPause() },
                    onRecenter = { autoFollow = true },
                    onExit = { fullscreen = false },
                    modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(20.dp)
                )
            }
        }

        // ---------------- everything below the text (hidden in full-screen reading)
        AnimatedVisibility(!fullscreen, enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(), exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut()) {
        Column {
        // ---------------- error banner
        if (s.status == PlayStatus.ERROR) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp).clip(RoundedCornerShape(16.dp))
                    .background(RC.Card).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Warning, null, tint = RC.Warning)
                Spacer(Modifier.width(10.dp))
                Text(s.errorMessage ?: "Playback error", color = RC.TextPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f))
                if (s.errorRecoverable) TextButton(onClick = { c.playback.play() }) { Text("Retry", color = RC.TextPrimary) }
                else TextButton(onClick = { onCollapse(); actions.nav.navigate(Routes.VOICES) }) { Text("Fix", color = RC.TextPrimary) }
            }
        }

        // ---------------- utility strip
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { sheet = PlayerSheet.TYPOGRAPHY }) {
                Text("Aa", color = RC.TextMuted, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            }
            IconButton(onClick = {
                pager.get(s.chunkIndex)?.let { chunk ->
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Sentence", chunk.displayText))
                    scope.launch { snackbar.showSnackbar("Sentence copied") }
                }
            }) { Icon(Icons.Rounded.ContentCopy, "Copy sentence", tint = RC.TextMuted) }
            IconButton(onClick = {
                pager.get(s.chunkIndex)?.let { chunk ->
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, chunk.displayText), null))
                }
            }) { Icon(Icons.Rounded.Share, "Share sentence", tint = RC.TextMuted) }
            IconButton(onClick = { fullscreen = true }) { Icon(Icons.Rounded.Fullscreen, "Full-screen reading", tint = RC.TextMuted) }
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.height(48.dp).width(72.dp).clip(RoundedCornerShape(999.dp))
                    .border(1.dp, if (autoFollow) RC.TrackBase else RC.White, RoundedCornerShape(999.dp))
                    .background(if (autoFollow) Color.Transparent else RC.CardHigh)
                    .clickable { autoFollow = true },
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Rounded.MyLocation, "Sync to speech", tint = RC.TextPrimary) }
        }

        // ---------------- scrubber
        Scrubber(s, pager, Modifier.padding(horizontal = 24.dp)) { c.playback.seekToGlobal(it) }

        // ---------------- controls
        PlayerControls(s, settings.skipMode, onSleep = { sheet = PlayerSheet.SLEEP }, onSpeed = { sheet = PlayerSheet.SPEED })

        // ---------------- bottom utility row
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = { sheet = PlayerSheet.AUDIO }) {
                Icon(Icons.AutoMirrored.Rounded.VolumeUp, "Audio settings", tint = RC.TextPrimary, modifier = Modifier.size(32.dp))
            }
            VoicePill(s) { sheet = PlayerSheet.VOICE }
            val marked = bookmarks.any { it.chunkIndex == s.chunkIndex }
            Box(
                Modifier.size(48.dp).clip(CircleShape).combinedClickable(
                    onClick = {
                        val label = pager.get(s.chunkIndex)?.displayText ?: "Sentence ${s.chunkIndex + 1}"
                        c.appScope.launch { c.documents.toggleBookmark(s.documentId, s.chunkIndex, label, bookmarks) }
                    },
                    onLongClick = { sheet = PlayerSheet.BOOKMARKS }
                ),
                contentAlignment = Alignment.Center
            ) {
                Icon(if (marked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder, "Bookmark", tint = RC.TextPrimary, modifier = Modifier.size(32.dp))
            }
        }
        }
        }
    }

    // The viewport changes height when entering or leaving full screen: keep the spoken line in place.
    LaunchedEffect(fullscreen) {
        if (autoFollow) { delay(380); scrollToActive(listState, s.chunkIndex) }
    }

    // Recenter on the active sentence whenever it changes while following.
    LaunchedEffect(s.chunkIndex, autoFollow) {
        if (autoFollow) scrollToActive(listState, s.chunkIndex)
    }

    when (sheet) {
        null -> {}
        PlayerSheet.SLEEP -> SleepTimerSheet(s) { sheet = null }
        PlayerSheet.SPEED -> SpeedSheet(s.speed) { sheet = null }
        PlayerSheet.TYPOGRAPHY -> TypographySheet { sheet = null }
        PlayerSheet.VOICE -> VoiceQuickSheet { sheet = null }
        PlayerSheet.AUDIO -> EngineSettingsSheet(onDismiss = { sheet = null }, quick = true)
        PlayerSheet.BOOKMARKS -> BookmarksSheet(bookmarks, onJump = { c.playback.seekToChunk(it); autoFollow = true }) { sheet = null }
        PlayerSheet.JUMP -> JumpDialog(s) { sheet = null; autoFollow = true }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = RC.Card,
            title = { Text("Delete “${s.title.take(60)}”?", color = RC.TextPrimary) },
            text = { Text("Text, progress, bookmarks and cached audio will be removed.", color = RC.TextMuted) },
            confirmButton = {
                TextButton(onClick = {
                    val id = s.documentId
                    confirmDelete = false
                    c.playback.stop()
                    c.appScope.launch { c.documents.deleteDocument(id) }
                }) { Text("Delete", color = RC.Danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel", color = RC.TextPrimary) } }
        )
    }
}

enum class PlayerSheet { SLEEP, SPEED, TYPOGRAPHY, VOICE, AUDIO, BOOKMARKS, JUMP }

/** Hides the status and navigation bars (swipe from an edge shows them briefly) and keeps the screen on. */
@Composable
private fun ImmersiveMode(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(enabled) {
        var ctx = view.context
        while (ctx is ContextWrapper && ctx !is Activity) ctx = ctx.baseContext
        val window = (ctx as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        if (enabled && controller != null) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            view.keepScreenOn = true
        }
        onDispose {
            if (enabled) {
                controller?.show(WindowInsetsCompat.Type.systemBars())
                view.keepScreenOn = false
            }
        }
    }
}

/**
 * The only chrome left in full-screen reading: a small pill that fades almost out after a few
 * seconds. While faded, the first tap only wakes it, so nothing is triggered by accident.
 */
@Composable
private fun FullscreenOverlay(
    s: PlaybackSnapshot,
    following: Boolean,
    onPlayPause: () -> Unit,
    onRecenter: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier
) {
    var touched by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var dim by remember { mutableStateOf(false) }
    LaunchedEffect(touched) {
        dim = false
        delay(3000)
        dim = true
    }
    val alpha by animateFloatAsState(if (dim) 0.22f else 0.95f, tween(400), label = "overlay")
    fun act(block: () -> Unit) {
        if (dim) touched = System.currentTimeMillis() else { block(); touched = System.currentTimeMillis() }
    }
    Row(
        modifier.graphicsLayer { this.alpha = alpha }.clip(RoundedCornerShape(999.dp)).background(RC.CardHigh)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!following) {
            IconButton(onClick = { act(onRecenter) }) { Icon(Icons.Rounded.MyLocation, "Sync to speech", tint = RC.TextPrimary) }
        }
        IconButton(onClick = { act(onPlayPause) }) {
            if (s.status == PlayStatus.BUFFERING) CircularProgressIndicator(Modifier.size(22.dp), color = RC.TextPrimary, strokeWidth = 2.dp)
            else Icon(if (s.status == PlayStatus.PLAYING) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                if (s.status == PlayStatus.PLAYING) "Pause" else "Play", tint = RC.TextPrimary)
        }
        IconButton(onClick = { act(onExit) }) { Icon(Icons.Rounded.FullscreenExit, "Exit full screen", tint = RC.TextPrimary) }
    }
}

private suspend fun scrollToActive(listState: LazyListState, index: Int) {
    val viewport = listState.layoutInfo.viewportSize.height
    if (viewport == 0) {
        listState.scrollToItem(index)
        return
    }
    val anchor = viewport * 0.37f
    val visible = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    if (visible != null) {
        listState.animateScrollBy(visible.offset - anchor, tween(450))
    } else {
        listState.scrollToItem(index)
        listState.scrollBy(-anchor)
    }
}

private fun exportText(context: Context, c: com.brahmadeo.supertonic.tts.AppContainer, s: PlaybackSnapshot) {
    c.appScope.launch {
        val safe = s.title.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().take(60).ifBlank { "document" }
        val file = File(context.cacheDir, "exports/$safe.txt")
        c.documents.exportText(s.documentId, file)
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, s.title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, "Export text").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

// ---------------------------------------------------------------- lyrics

@Composable
private fun LyricsList(
    s: PlaybackSnapshot,
    pager: ChunkTextPager,
    listState: LazyListState,
    onUserScroll: () -> Unit,
    fontSizeSp: Int,
    lineSpacing: Float,
    serif: Boolean,
    topPadding: Dp = 24.dp
) {
    val c = LocalContainer.current
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { if (it is DragInteraction.Start) onUserScroll() }
    }
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = topPadding, bottom = 320.dp),
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithContent {
                drawContent()
                // Fade the top edge like the reference (already-read lines dissolve).
                drawRect(
                    Brush.verticalGradient(0f to Color.Transparent, 0.12f to Color.Black, 1f to Color.Black),
                    blendMode = BlendMode.DstIn
                )
            }
    ) {
        items(count = s.totalChunks, key = { it }) { index ->
            val chunk = pager.get(index)
            ChunkLine(
                index = index,
                chunk = chunk,
                s = s,
                fontSizeSp = fontSizeSp,
                lineSpacing = lineSpacing,
                serif = serif,
                onClick = {
                    if (index in s.failedChunks) c.playback.retryChunk(index) else c.playback.seekToChunk(index)
                }
            )
        }
    }
}

@Composable
private fun ChunkLine(
    index: Int,
    chunk: ChunkText?,
    s: PlaybackSnapshot,
    fontSizeSp: Int,
    lineSpacing: Float,
    serif: Boolean,
    onClick: () -> Unit
) {
    val active = index == s.chunkIndex
    val past = index < s.chunkIndex
    val buffering = s.status == PlayStatus.BUFFERING && s.bufferingChunk == index
    val failed = index in s.failedChunks
    val text = chunk?.displayText ?: " "
    val fontSize = fontSizeSp.sp
    val lineHeight = (fontSizeSp * lineSpacing).sp
    val family = if (serif) FontFamily.Serif else FontFamily.Default
    val bottomGap: Dp = if (chunk?.paragraphBreakAfter == true) 22.dp else 10.dp

    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = bottomGap)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        if (active) {
            ActiveChunkText(text, s, fontSize, lineHeight, family, buffering)
        } else {
            val baseColor = if (past) RC.TextPast else RC.TextUpcoming
            Text(
                text,
                color = baseColor,
                fontSize = fontSize,
                lineHeight = lineHeight,
                fontFamily = family,
                textAlign = TextAlign.Justify,
                modifier = Modifier.padding(vertical = 4.dp).then(if (buffering) Modifier.pulsingBorder() else Modifier)
            )
        }
        if (buffering) GeneratingBadge()
        if (failed) {
            Row(
                Modifier.padding(top = 6.dp).clip(RoundedCornerShape(999.dp)).background(RC.Card).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(RC.Warning))
                Spacer(Modifier.width(8.dp))
                Text("Couldn't generate · tap to retry or skip", color = RC.TextMuted, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun ActiveChunkText(
    text: String,
    s: PlaybackSnapshot,
    fontSize: androidx.compose.ui.unit.TextUnit,
    lineHeight: androidx.compose.ui.unit.TextUnit,
    family: FontFamily,
    buffering: Boolean
) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val spans = remember(text, s.chunkDurationMs) { WordTiming.estimate(text, s.chunkDurationMs) }
    val wordIndex = if (s.status == PlayStatus.PLAYING || s.status == PlayStatus.PAUSED || s.status == PlayStatus.BUFFERING)
        WordTiming.activeIndex(spans, s.positionInChunkMs) else -1
    val word = spans.getOrNull(wordIndex)
    val density = LocalDensity.current
    val padH = with(density) { 12.dp.toPx() }
    val padV = with(density) { 3.dp.toPx() }
    val radius = with(density) { 14.dp.toPx() }

    // Word pill target rectangle, animated so the highlight glides between words.
    val target: Rect? = layout?.let { l ->
        if (word == null || word.end > l.layoutInput.text.length) null
        else runCatching { l.getPathForRange(word.start, word.end).getBounds() }.getOrNull()
    }
    val left by animateFloatAsState(target?.left ?: 0f, tween(110), label = "wl")
    val top by animateFloatAsState(target?.top ?: 0f, tween(110), label = "wt")
    val right by animateFloatAsState(target?.right ?: 0f, tween(110), label = "wr")
    val bottom by animateFloatAsState(target?.bottom ?: 0f, tween(110), label = "wb")

    val annotated: AnnotatedString = buildAnnotatedString {
        append(text)
        if (word != null && word.end <= text.length) addStyle(SpanStyle(color = Color.White), word.start, word.end)
    }
    Text(
        annotated,
        color = RC.TextPrimary,
        fontSize = fontSize,
        lineHeight = lineHeight,
        fontFamily = family,
        textAlign = TextAlign.Justify,
        onTextLayout = { layout = it },
        modifier = Modifier
            .padding(vertical = 4.dp)
            .then(if (buffering) Modifier.pulsingBorder() else Modifier)
            .drawBehind {
                val l = layout ?: return@drawBehind
                // Sentence container hugging each wrapped line.
                for (line in 0 until l.lineCount) {
                    val lLeft = l.getLineLeft(line)
                    val lRight = l.getLineRight(line)
                    drawRoundRect(
                        RC.ChunkPill,
                        topLeft = Offset(lLeft - padH, l.getLineTop(line) - padV),
                        size = Size(lRight - lLeft + 2 * padH, l.getLineBottom(line) - l.getLineTop(line) + 2 * padV),
                        cornerRadius = CornerRadius(radius)
                    )
                }
                if (target != null && right > left) {
                    drawRoundRect(
                        RC.WordPill,
                        topLeft = Offset(left - padH * 0.75f, top - padV * 0.5f),
                        size = Size(right - left + padH * 1.5f, bottom - top + padV),
                        cornerRadius = CornerRadius(radius * 0.8f)
                    )
                }
            }
    )
}

@Composable
private fun Modifier.pulsingBorder(): Modifier {
    val t = rememberInfiniteTransition(label = "pulse")
    val alpha by t.animateFloat(0.15f, 0.7f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "a")
    return this.border(1.5.dp, RC.WordPill.copy(alpha = alpha), RoundedCornerShape(12.dp)).padding(horizontal = 6.dp)
}

@Composable
private fun GeneratingBadge() {
    Row(
        Modifier.padding(top = 8.dp).clip(RoundedCornerShape(999.dp)).background(RC.Card).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(Modifier.size(14.dp), color = RC.TextMuted, strokeWidth = 2.dp)
        Spacer(Modifier.width(8.dp))
        Text("Generating audio…", color = RC.TextMuted, fontSize = 13.sp)
    }
}

// ---------------------------------------------------------------- scrubber

@Composable
private fun Scrubber(s: PlaybackSnapshot, pager: ChunkTextPager, modifier: Modifier = Modifier, onSeek: (Long) -> Unit) {
    val c = LocalContainer.current
    var drag by remember { mutableStateOf<Float?>(null) }
    val total = s.totalMs.coerceAtLeast(1)
    val playedFraction = drag ?: (s.elapsedMs.toFloat() / total).coerceIn(0f, 1f)
    val bufferedFraction = (s.bufferedUntilMs.toFloat() / total).coerceIn(0f, 1f)

    Column(modifier) {
        drag?.let { f ->
            val idx = c.playback.chunkAtGlobal((f * total).toLong())
            val preview = pager.get(idx)?.displayText ?: ""
            Column(
                Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(12.dp)).background(RC.CardHigh).padding(10.dp)
            ) {
                Text("Sentence ${idx + 1} of ${s.totalChunks}", color = RC.TextMuted, fontSize = 12.sp, style = Tnum)
                Text(preview, color = RC.TextPrimary, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(36.dp)
                .pointerInput(total) {
                    detectTapGestures { pos -> onSeek((pos.x / size.width * total).toLong()) }
                }
                .pointerInput(total) {
                    detectHorizontalDragGestures(
                        onDragStart = { drag = (it.x / size.width).coerceIn(0f, 1f) },
                        onDragEnd = { drag?.let { onSeek((it * total).toLong()) }; drag = null },
                        onDragCancel = { drag = null },
                        onHorizontalDrag = { change, _ -> drag = (change.position.x / size.width).coerceIn(0f, 1f) }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.fillMaxWidth().height(if (drag != null) 14.dp else 10.dp)) {
                val h = size.height
                val r = CornerRadius(h / 2)
                drawRoundRect(RC.TrackBase, size = size, cornerRadius = r)
                drawRoundRect(RC.TrackBuffered, size = Size(size.width * maxOf(bufferedFraction, playedFraction), h), cornerRadius = r)
                drawRoundRect(RC.White, size = Size((size.width * playedFraction).coerceAtLeast(h), h), cornerRadius = r)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            val shownElapsed = drag?.let { (it * total).toLong() } ?: s.elapsedMs
            Text(formatClock(shownElapsed), color = RC.TextMuted, fontSize = 17.sp, style = Tnum, modifier = Modifier.weight(1f))
            val remaining = (s.totalMs - shownElapsed).coerceAtLeast(0)
            Text((if (s.hasEstimates) "~" else "") + formatClock(remaining), color = RC.TextMuted, fontSize = 17.sp, style = Tnum)
        }
    }
}

// ---------------------------------------------------------------- controls

@Composable
private fun PlayerControls(s: PlaybackSnapshot, skipMode: SkipMode, onSleep: () -> Unit, onSpeed: () -> Unit) {
    val c = LocalContainer.current
    val p = c.playback
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Box(Modifier.size(56.dp).clip(CircleShape).clickable(onClick = onSleep), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Bedtime, "Sleep timer", tint = if (s.sleepEndsAtElapsed != null || s.sleepAtChunkEnd) RC.White else RC.TextPrimary.copy(alpha = 0.85f), modifier = Modifier.size(32.dp))
            if (s.sleepEndsAtElapsed != null || s.sleepAtChunkEnd) Box(Modifier.align(Alignment.TopEnd).padding(10.dp).size(8.dp).clip(CircleShape).background(RC.Check))
        }
        // Tap: -15 s (or previous sentence in sentence mode). Long press: the other one.
        Box(
            Modifier.size(64.dp).clip(CircleShape).combinedClickable(
                onClick = { if (skipMode == SkipMode.SECONDS) p.rewind() else p.previousChunk() },
                onLongClick = { if (skipMode == SkipMode.SECONDS) p.previousChunk() else p.rewind() }
            ),
            contentAlignment = Alignment.Center
        ) {
            if (skipMode == SkipMode.SECONDS) SkipIcon(15, forward = false, size = 44.dp)
            else Icon(Icons.Rounded.SkipPrevious, "Previous sentence", tint = RC.White, modifier = Modifier.size(44.dp))
        }
        val buffering = s.status == PlayStatus.BUFFERING
        Box(
            Modifier.size(92.dp).clip(CircleShape).clickable { p.togglePlayPause() },
            contentAlignment = Alignment.Center
        ) {
            Crossfade(targetState = buffering, label = "playBuffer") { isBuffering ->
                if (isBuffering) {
                    Box(Modifier.size(92.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(66.dp), color = RC.White, strokeWidth = 4.dp)
                        Icon(Icons.Rounded.Pause, "Pause", tint = RC.White.copy(alpha = 0.6f), modifier = Modifier.size(30.dp))
                    }
                } else {
                    Icon(
                        if (s.status == PlayStatus.PLAYING) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        if (s.status == PlayStatus.PLAYING) "Pause" else "Play",
                        tint = RC.White,
                        modifier = Modifier.size(92.dp)
                    )
                }
            }
        }
        Box(
            Modifier.size(64.dp).clip(CircleShape).combinedClickable(
                onClick = { if (skipMode == SkipMode.SECONDS) p.forward() else p.nextChunk() },
                onLongClick = { if (skipMode == SkipMode.SECONDS) p.nextChunk() else p.forward() }
            ),
            contentAlignment = Alignment.Center
        ) {
            if (skipMode == SkipMode.SECONDS) SkipIcon(30, forward = true, size = 44.dp)
            else Icon(Icons.Rounded.SkipNext, "Next sentence", tint = RC.White, modifier = Modifier.size(44.dp))
        }
        Box(Modifier.size(56.dp).clip(CircleShape).clickable(onClick = onSpeed), contentAlignment = Alignment.Center) {
            val label = if (s.speed % 1f == 0f) "${s.speed.toInt()}x" else "%.2fx".format(s.speed).replace(Regex("0x$"), "x")
            Text(label, color = RC.White, fontSize = if (label.length > 3) 17.sp else 24.sp, fontWeight = FontWeight.SemiBold, style = Tnum)
        }
    }
}

/** Circular arrow with the number of seconds inside, like the reference. */
@Composable
fun SkipIcon(seconds: Int, forward: Boolean, size: Dp) {
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Icon(
            Icons.Rounded.Replay,
            null,
            tint = RC.White,
            modifier = Modifier.size(size).graphicsLayer { if (forward) scaleX = -1f }
        )
        Text(
            "$seconds",
            color = RC.White,
            fontSize = (size.value * 0.3f).sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = (size.value * 0.1f).dp)
        )
    }
}

@Composable
private fun VoicePill(s: PlaybackSnapshot, onClick: () -> Unit) {
    val c = LocalContainer.current
    val metas by c.db.voiceMetaDao().observeAll().collectAsState(initial = emptyList())
    val engine = c.engines[s.engineId]
    val voice = remember(s.engineId, s.voiceId) { engine?.listVoices()?.firstOrNull { it.id == s.voiceId } }
    val label = voiceLabel(voice, metas.firstOrNull { it.voiceKey == "${s.engineId}:${s.voiceId}" }, s.voiceId.ifBlank { "Default voice" })
    Row(
        Modifier.height(56.dp).clip(RoundedCornerShape(999.dp)).border(1.dp, RC.TrackBase, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick).padding(start = 10.dp, end = 22.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        VoiceAvatar(s.engineId + s.voiceId, 34.dp)
        Spacer(Modifier.width(12.dp))
        Text(label, color = RC.TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 160.dp))
    }
}
