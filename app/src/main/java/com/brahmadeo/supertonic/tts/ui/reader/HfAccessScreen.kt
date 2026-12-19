package com.brahmadeo.supertonic.tts.ui.reader

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.brahmadeo.supertonic.tts.engine.PhononModelStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val HF = "https://huggingface.co"

/**
 * Guided, in-app way to accept the Phonon 40M terms: sign in to Hugging Face once, then tap
 * "Agree and access repository" on each model page. Access is checked after every page load;
 * downloads then use this sign-in, so no token has to be created or pasted.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun HfAccessScreen(actions: AppActions) {
    val c = LocalContainer.current
    val snackbar = LocalSnackbar.current
    val installed by c.phononModels.installed.collectAsState()
    val gated = remember { PhononModelStore.MODELS.filter { it.gated } }
    val access = remember { mutableStateMapOf<String, Boolean>() }
    var current by remember { mutableStateOf(gated.first().id) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var signedIn by remember { mutableStateOf(false) }
    var checks by remember { mutableIntStateOf(0) }

    fun pageFor(id: String) = "$HF/${PhononModelStore.model(id)!!.repo}"
    fun open(id: String) {
        current = id
        val target = pageFor(id)
        webView?.loadUrl(if (signedIn) target else "$HF/login?next=" + android.net.Uri.encode(target.removePrefix(HF)))
    }

    fun hasSession(): Boolean = CookieManager.getInstance().getCookie(HF)?.contains("token=") == true

    // Re-check access after each page load (accepting terms reloads the page).
    LaunchedEffect(checks) {
        if (checks == 0) return@LaunchedEffect
        CookieManager.getInstance().flush()
        signedIn = hasSession()
        val auth = c.hfAuth()
        for (m in gated) access[m.id] = m.id in installed || c.phononModels.hasAccess(m, auth)
        // Move on to the next model still waiting for its terms.
        if (access[current] == true) {
            gated.firstOrNull { access[it.id] != true }?.let { next ->
                delay(700)
                open(next.id)
            }
        }
    }

    BackHandler { if (webView?.canGoBack() == true) webView?.goBack() else actions.nav.popBackStack() }
    DisposableEffect(Unit) {
        onDispose {
            CookieManager.getInstance().flush()
            webView?.apply { stopLoading(); (parent as? ViewGroup)?.removeView(this); destroy() }
            webView = null
        }
    }

    val allAccepted = gated.all { access[it.id] == true }
    val toDownload = gated.filter { access[it.id] == true && it.id !in installed }

    Column(Modifier.fillMaxSize().background(RC.Background).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { actions.nav.popBackStack() }) { Icon(Icons.Rounded.Close, "Close", tint = RC.TextPrimary) }
            Column(Modifier.weight(1f)) {
                Text("Get access to Phonon 40M", color = RC.TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    if (!signedIn) "1 · Sign in to Hugging Face (email & password)"
                    else "2 · Tap “Agree and access repository” on the page",
                    color = RC.TextMuted, fontSize = 13.sp
                )
            }
            IconButton(onClick = { webView?.goBack() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = RC.TextMuted) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (m in gated) {
                val ok = access[m.id] == true
                val selected = m.id == current
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                        .background(if (selected) RC.White else RC.Card)
                        .clickable { open(m.id) }
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Lock, null,
                        tint = if (ok) RC.Check else if (selected) RC.Background else RC.TextMuted,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(m.label.substringAfter("· "), color = if (selected) RC.Background else RC.TextPrimary, fontSize = 14.sp, maxLines = 1)
                }
            }
        }
        if (progress in 1..99) {
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().height(2.dp),
                color = RC.White, trackColor = RC.Background, drawStopIndicator = {})
        } else Spacer(Modifier.height(2.dp))

        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) { checks++ }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) { progress = newProgress }
                        }
                        webView = this
                        signedIn = hasSession()
                        val target = pageFor(current)
                        loadUrl(if (signedIn) target else "$HF/login?next=" + android.net.Uri.encode(target.removePrefix(HF)))
                    }
                }
            )
        }

        Column(Modifier.fillMaxWidth().background(RC.Sheet).padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(
                when {
                    allAccepted && toDownload.isEmpty() -> "All set: the 40M models are downloaded."
                    allAccepted -> "Access granted for every model. Download them now (75 MB each)."
                    access[current] == true -> "Access granted. Moving to the next model…"
                    else -> "Models are CC BY-NC 4.0: free for personal, non-commercial use."
                },
                color = RC.TextMuted, fontSize = 13.sp
            )
            Spacer(Modifier.height(8.dp))
            PrimaryButton(
                if (toDownload.isEmpty()) "Done" else "Download ${toDownload.joinToString(" + ") { it.label.substringAfter("· ") }}",
                icon = if (toDownload.isEmpty()) null else Icons.Rounded.Download,
                modifier = Modifier.fillMaxWidth().height(54.dp)
            ) {
                if (toDownload.isNotEmpty()) {
                    c.downloadPhononAll(toDownload.map { it.id })
                    c.appScope.launch { snackbar.showSnackbar("Downloading in the background — see the notification") }
                }
                actions.nav.popBackStack()
            }
        }
    }
}
