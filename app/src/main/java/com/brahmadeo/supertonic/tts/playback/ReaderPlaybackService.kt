package com.brahmadeo.supertonic.tts.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.brahmadeo.supertonic.tts.MainActivity
import com.brahmadeo.supertonic.tts.ReaderApplication

/**
 * Foreground media service: lock-screen/notification controls, Bluetooth buttons and audio focus
 * all go through the shared [PlaybackEngine] player. Media3 promotes the service to the
 * foreground while playing or buffering, and the player's wake lock keeps synthesis running
 * with the screen off.
 */
class ReaderPlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val engine = (application as ReaderApplication).container.playback
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .setAction(MainActivity.ACTION_OPEN_PLAYER)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        session = MediaSession.Builder(this, engine.sessionPlayer)
            .setSessionActivity(open)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        // The player belongs to the app-wide PlaybackEngine; only the session is released here.
        session?.release()
        session = null
        super.onDestroy()
    }
}
