package com.brahmadeo.supertonic.tts.ui.reader

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.HideImage
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.brahmadeo.supertonic.tts.data.SourceType
import com.brahmadeo.supertonic.tts.importer.ExtractedPage
import com.brahmadeo.supertonic.tts.importer.WebExtraction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import kotlin.coroutines.resume

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebImportScreen(actions: AppActions, initialUrl: String?) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val settings by c.settings.settings.collectAsState()

    var webView by remember { mutableStateOf<WebView?>(null) }
    var rendererGeneration by remember { mutableIntStateOf(0) }
    var urlField by remember { mutableStateOf(initialUrl ?: "") }
    var currentUrl by remember { mutableStateOf(initialUrl) }
    var progress by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var canBack by remember { mutableStateOf(false) }
    var canForward by remember { mutableStateOf(false) }
    var favicon by remember { mutableStateOf<Bitmap?>(null) }
    var extracting by remember { mutableStateOf(false) }
    var shortResult by remember { mutableStateOf<ExtractedPage?>(null) }

    fun destroyWebView() {
        webView?.apply {
            stopLoading()
            loadUrl("about:blank")
            (parent as? ViewGroup)?.removeView(this)
            removeAllViews()
            destroy()
        }
        webView = null
    }

    fun close() {
        destroyWebView()
        actions.nav.popBackStack()
    }

    fun load(input: String) {
        val url = WebExtraction.normalizeInput(input)
        if (url.isBlank()) return
        focus.clearFocus()
        urlField = url
        currentUrl = url
        webView?.loadUrl(url)
    }

    suspend fun evaluate(script: String): String? = suspendCancellableCoroutine { cont ->
        val wv = webView
        if (wv == null) cont.resume(null) else wv.evaluateJavascript(script) { cont.resume(it) }
    }

    fun save(page: ExtractedPage) {
        val url = currentUrl
        val domain = WebExtraction.domainOf(url)
        val icon = favicon
        scope.launch {
            extracting = true
            try {
                val id = c.documents.importParagraphs(
                    title = page.title.ifBlank { domain ?: "Web page" },
                    authorOrDomain = page.siteName ?: domain ?: page.byline,
                    sourceType = SourceType.WEB,
                    sourceUrl = url,
                    paragraphs = page.paragraphs,
                    favicon = icon
                )
                destroyWebView()
                actions.nav.popBackStack()
                c.playback.openDocument(id)
                actions.openPlayer()
            } catch (e: Exception) {
                extracting = false
                snackbar.showSnackbar(e.message ?: "Couldn't save this page")
            }
        }
    }

    fun extract(selectionOnly: Boolean) {
        if (webView == null || extracting) return
        scope.launch {
            extracting = true
            try {
                var page: ExtractedPage? = null
                if (selectionOnly) {
                    val raw = evaluate(WebExtraction.SELECTION_SCRIPT)
                    page = withContext(Dispatchers.Default) { WebExtraction.decode(raw)?.let(WebExtraction::fromSelection) }
                    if (page == null) {
                        snackbar.showSnackbar("Select some text on the page first (long-press a word).")
                        return@launch
                    }
                    save(page)
                    return@launch
                }
                val script = withContext(Dispatchers.IO) { WebExtraction.readabilityScript(context) }
                val raw = evaluate(script)
                page = withContext(Dispatchers.Default) { WebExtraction.decode(raw)?.let(WebExtraction::fromReadability) }
                if (page == null || page.characterCount < WebExtraction.MIN_CHARS) {
                    // SPAs / custom readers: strip chrome and take article/main/body text.
                    val fallbackRaw = evaluate(WebExtraction.FALLBACK_SCRIPT)
                    val fallback = withContext(Dispatchers.Default) { WebExtraction.decode(fallbackRaw)?.let(WebExtraction::fromFullHtml) }
                    if (fallback != null && fallback.characterCount > (page?.characterCount ?: 0)) {
                        page = fallback.copy(title = page?.title?.ifBlank { null } ?: fallback.title)
                    }
                }
                when {
                    page == null || page.characterCount == 0 -> snackbar.showSnackbar("No readable text found on this page.")
                    page.characterCount < WebExtraction.MIN_CHARS -> shortResult = page
                    else -> { save(page); return@launch }
                }
            } finally {
                if (shortResult == null) extracting = false
            }
        }
    }

    BackHandler {
        if (webView?.canGoBack() == true) webView?.goBack() else close()
    }

    DisposableEffect(Unit) { onDispose { destroyWebView() } }

    Column(Modifier.fillMaxSize().background(RC.Background).statusBarsPadding().navigationBarsPadding().imePadding()) {
        // ---------------- toolbar
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = ::close) { Icon(Icons.Rounded.Close, "Close browser", tint = RC.TextPrimary) }
            OutlinedTextField(
                value = urlField,
                onValueChange = { urlField = it },
                singleLine = true,
                placeholder = { Text("Paste a link or search", color = RC.TextMuted) },
                shape = RoundedCornerShape(999.dp),
                colors = fieldColors(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { load(urlField) }),
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 15.sp),
                modifier = Modifier.weight(1f).height(52.dp)
            )
            IconButton(onClick = { if (loading) webView?.stopLoading() else webView?.reload() }) {
                Icon(if (loading) Icons.Rounded.Close else Icons.Rounded.Refresh, if (loading) "Stop" else "Reload", tint = RC.TextPrimary)
            }
        }
        if (loading) {
            LinearProgressIndicator(
                progress = { progress / 100f },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = RC.White,
                trackColor = RC.Background,
                drawStopIndicator = {}
            )
        } else Spacer(Modifier.height(2.dp))

        // ---------------- web content
        Box(Modifier.weight(1f).fillMaxWidth()) {
            key(rendererGeneration) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            setBackgroundColor(android.graphics.Color.rgb(14, 15, 15))
                            this.settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                loadsImagesAutomatically = !settings.blockImages
                                blockNetworkImage = settings.blockImages
                                builtInZoomControls = true
                                displayZoomControls = false
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                mediaPlaybackRequiresUserGesture = true
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                                    if (c.settings.current.blockAds && WebExtraction.isAdHost(request?.url?.host)) {
                                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                    }
                                    return null
                                }

                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                    val scheme = request?.url?.scheme?.lowercase() ?: return false
                                    if (scheme == "http" || scheme == "https" || scheme == "about" || scheme == "data") return false
                                    // intent:// links often carry a web fallback; use it so the page still opens here.
                                    if (scheme == "intent") {
                                        val fallback = runCatching {
                                            android.content.Intent.parseUri(request.url.toString(), android.content.Intent.URI_INTENT_SCHEME)
                                                .getStringExtra("browser_fallback_url")
                                        }.getOrNull()
                                        if (fallback != null && fallback.startsWith("http")) view?.loadUrl(fallback)
                                    }
                                    return true // stay on the current page instead of an "unknown URL scheme" error
                                }

                                override fun onPageStarted(view: WebView?, url: String?, icon: Bitmap?) {
                                    loading = true
                                    if (url != null && url != "about:blank") { urlField = url; currentUrl = url }
                                    favicon = icon
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    loading = false
                                    canBack = view?.canGoBack() == true
                                    canForward = view?.canGoForward() == true
                                }

                                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                    canBack = view?.canGoBack() == true
                                    canForward = view?.canGoForward() == true
                                    if (url != null && url != "about:blank") { urlField = url; currentUrl = url }
                                }

                                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                                    // The renderer crashed or was killed for memory: rebuild the tab, keep the app alive.
                                    if (view === webView) {
                                        (view?.parent as? ViewGroup)?.removeView(view)
                                        view?.destroy()
                                        webView = null
                                        rendererGeneration++
                                    }
                                    return true
                                }
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) { progress = newProgress }
                                override fun onReceivedIcon(view: WebView?, icon: Bitmap?) { favicon = icon }
                            }
                            webView = this
                            val start = currentUrl
                            if (start != null) loadUrl(WebExtraction.normalizeInput(start))
                        }
                    },
                    update = { wv ->
                        wv.settings.loadsImagesAutomatically = !settings.blockImages
                        wv.settings.blockNetworkImage = settings.blockImages
                    }
                )
            }
            if (currentUrl == null) {
                PasteLinkLanding(
                    onOpen = { load(it) },
                    onPasteText = { destroyWebView(); actions.nav.popBackStack(); actions.openPaste() }
                )
            }
            if (extracting) {
                Box(Modifier.fillMaxSize().background(RC.Background.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                    Row(Modifier.clip(RoundedCornerShape(16.dp)).background(RC.Card).padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(22.dp), color = RC.White, strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Extracting text…", color = RC.TextPrimary)
                    }
                }
            }
        }

        // ---------------- bottom bar (hidden on the paste-a-link step)
        if (currentUrl != null) {
            Column(Modifier.fillMaxWidth().background(RC.Sheet).padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { webView?.goBack() }, enabled = canBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = if (canBack) RC.TextPrimary else RC.TextPast)
                    }
                    IconButton(onClick = { webView?.goForward() }, enabled = canForward) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Forward", tint = if (canForward) RC.TextPrimary else RC.TextPast)
                    }
                    IconButton(onClick = { c.settings.setBlockImages(!settings.blockImages); webView?.reload() }) {
                        Icon(if (settings.blockImages) Icons.Rounded.HideImage else Icons.Rounded.Image,
                            if (settings.blockImages) "Images blocked" else "Images shown", tint = RC.TextMuted)
                    }
                    IconButton(onClick = { c.settings.setBlockAds(!settings.blockAds); webView?.reload() }) {
                        Icon(Icons.Rounded.Shield, if (settings.blockAds) "Ad filter on" else "Ad filter off",
                            tint = if (settings.blockAds) RC.Check else RC.TextMuted)
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { extract(selectionOnly = true) }, enabled = !extracting) {
                        Text("Use selection", color = RC.TextPrimary, maxLines = 1)
                    }
                }
                Spacer(Modifier.height(4.dp))
                PrimaryButton(
                    "Extract & Listen",
                    enabled = !extracting,
                    icon = Icons.Rounded.Headphones,
                    modifier = Modifier.fillMaxWidth().height(56.dp)
                ) { extract(selectionOnly = false) }
            }
        }
    }

    shortResult?.let { page ->
        AlertDialog(
            onDismissRequest = { shortResult = null; extracting = false },
            containerColor = RC.Card,
            title = { Text("Very little text found", color = RC.TextPrimary) },
            text = {
                Text(
                    "Only ${page.characterCount} characters were extracted. The page may still be loading, or it uses a layout the extractor can't read. Try again, select the text manually, or paste it.",
                    color = RC.TextMuted
                )
            },
            confirmButton = {
                TextButton(onClick = { shortResult = null; save(page) }) { Text("Use anyway", color = RC.TextPrimary) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { shortResult = null; extracting = false; SharedInbox.pendingText = null; destroyWebView(); actions.nav.popBackStack(); actions.openPaste() }) {
                        Text("Paste instead", color = RC.TextPrimary)
                    }
                    TextButton(onClick = { shortResult = null; extracting = false; extract(false) }) { Text("Retry", color = RC.TextPrimary) }
                }
            }
        )
    }
}

/** ElevenReader-style first step: paste a link, then land directly on the site. */
@Composable
private fun PasteLinkLanding(onOpen: (String) -> Unit, onPasteText: () -> Unit) {
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    var link by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    fun clipboardText(): String? {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        return cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
    }

    Column(
        Modifier.fillMaxSize().background(RC.Background).padding(horizontal = 24.dp).verticalScroll(rememberScrollState())
    ) {
        Spacer(Modifier.height(36.dp))
        Box(Modifier.size(56.dp).clip(CircleShape).background(RC.Card), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Link, null, tint = RC.TextPrimary, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(18.dp))
        Text("Paste a link", color = RC.TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(
            "Open the page, scroll to the chapter or article you want, then tap Extract & Listen.",
            color = RC.TextMuted, fontSize = 15.sp, lineHeight = 21.sp
        )
        Spacer(Modifier.height(22.dp))
        OutlinedTextField(
            value = link,
            onValueChange = { link = it },
            singleLine = true,
            placeholder = { Text("https://…", color = RC.TextMuted) },
            leadingIcon = { Icon(Icons.Rounded.Language, null, tint = RC.TextMuted) },
            trailingIcon = {
                if (link.isNotEmpty()) IconButton(onClick = { link = "" }) { Icon(Icons.Rounded.Close, "Clear", tint = RC.TextMuted) }
            },
            shape = RoundedCornerShape(18.dp),
            colors = fieldColors(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (link.isNotBlank()) onOpen(link) }),
            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester)
        )
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionPill(
                "Paste & open", Icons.Rounded.ContentPaste, modifier = Modifier.weight(1f)
            ) {
                val clip = clipboardText()
                if (clip.isNullOrBlank()) {
                    scope.launch { snackbar.showSnackbar("Clipboard is empty — copy a link first") }
                } else {
                    val url = Regex("https?://\\S+").find(clip)?.value ?: clip.lineSequence().first()
                    link = url
                    onOpen(url)
                }
            }
            PrimaryButton("Open", enabled = link.isNotBlank(), modifier = Modifier.weight(1f).height(60.dp)) { onOpen(link) }
        }
        Spacer(Modifier.height(28.dp))
        Text("You can also type a search instead of a link.", color = RC.TextMuted, fontSize = 13.sp)
        TextButton(onClick = onPasteText, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
            Text("Have the text already? Paste text instead", color = RC.TextPrimary, fontSize = 14.sp)
        }
    }
}
