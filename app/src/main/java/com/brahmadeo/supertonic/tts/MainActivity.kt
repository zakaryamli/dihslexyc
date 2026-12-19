package com.brahmadeo.supertonic.tts

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.brahmadeo.supertonic.tts.playback.ReaderPlaybackService
import com.brahmadeo.supertonic.tts.ui.reader.IncomingAction
import com.brahmadeo.supertonic.tts.ui.reader.ReaderApp
import com.brahmadeo.supertonic.tts.ui.reader.ReaderTheme
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    private val incoming = MutableStateFlow<IncomingAction?>(null)
    private var controllerFuture: ListenableFuture<MediaController>? = null

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        val container = (application as ReaderApplication).container
        if (savedInstanceState == null) handleIntent(intent)
        requestNotificationPermission()

        setContent {
            val settings by container.settings.settings.collectAsState()
            ReaderTheme(pureBlack = settings.pureBlack) {
                ReaderApp(container, incoming)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Binding a controller keeps the MediaSessionService (notification, lock screen, BT) alive.
        val token = SessionToken(this, ComponentName(this, ReaderPlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync()
    }

    override fun onStop() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        val action: IncomingAction? = when (intent.action) {
            ACTION_OPEN_PLAYER -> IncomingAction.OpenPlayer
            Intent.ACTION_SEND -> {
                val type = intent.type.orEmpty()
                if (type.startsWith("text/")) {
                    val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
                    textAction(text, intent.getStringExtra(Intent.EXTRA_SUBJECT))
                } else {
                    IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { IncomingAction.ImportPdf(it) }
                }
            }
            Intent.ACTION_VIEW -> {
                val data = intent.data
                when {
                    data == null -> null
                    data.scheme == "supertonic" -> textAction(data.getQueryParameter("text").orEmpty(), null)
                    else -> IncomingAction.ImportPdf(data)
                }
            }
            else -> null
        }
        if (action != null) incoming.value = action
    }

    /** A shared link opens the extractor preloaded; any other text opens the paste screen prefilled. */
    private fun textAction(text: String, subject: String?): IncomingAction? {
        if (text.isBlank()) return null
        val url = Regex("https?://\\S+").find(text)?.value
        val isMostlyLink = url != null && text.length < url.length + 200
        return if (isMostlyLink) IncomingAction.OpenUrl(url)
        else IncomingAction.PasteText(if (subject.isNullOrBlank()) text else "$subject\n\n$text")
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    companion object {
        const val ACTION_OPEN_PLAYER = "com.brahmadeo.supertonic.tts.OPEN_PLAYER"
    }
}
