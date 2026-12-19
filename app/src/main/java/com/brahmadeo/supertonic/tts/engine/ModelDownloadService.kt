package com.brahmadeo.supertonic.tts.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.brahmadeo.supertonic.tts.MainActivity
import com.brahmadeo.supertonic.tts.ReaderApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps the app in the foreground while model files download. Without it Android cuts network
 * access as soon as the screen turns off or the user switches apps ("Unable to resolve host").
 * The download itself runs in [ModelDownloadManager]; this service only mirrors its progress.
 */
class ModelDownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observer: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            (application as ReaderApplication).container.modelDownloads.cancel()
            stopSelfCompat()
            return START_NOT_STICKY
        }
        ensureChannel(this)
        val manager = (application as ReaderApplication).container.modelDownloads
        val first = buildNotification(manager.state.value)
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, first,
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        )
        if (observer == null) {
            observer = scope.launch {
                var lastPercent = -1
                manager.state.collect { s ->
                    if (!s.running) {
                        stopSelfCompat()
                        return@collect
                    }
                    val percent = (s.progress * 100).toInt()
                    if (percent != lastPercent) {
                        lastPercent = percent
                        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(s))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun buildNotification(s: ModelDownloadManager.State): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val cancel = PendingIntent.getService(
            this, 1, Intent(this, ModelDownloadService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val percent = (s.progress * 100).toInt().coerceIn(0, 100)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading voice model")
            .setContentText(if (s.totalBytes > 0) "$percent% · ${s.status}" else s.status.ifBlank { "Starting…" })
            .setProgress(100, percent, s.totalBytes <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, "Cancel", cancel)
            .build()
    }

    private fun stopSelfCompat() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "model_download"
        private const val NOTIFICATION_ID = 4102
        private const val ACTION_CANCEL = "com.brahmadeo.supertonic.tts.CANCEL_MODEL_DOWNLOAD"

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, ModelDownloadService::class.java))
        }

        private fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Model downloads", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
    }
}
