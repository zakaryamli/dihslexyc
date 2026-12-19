@file:OptIn(UnstableApi::class)

package com.brahmadeo.supertonic.tts.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.TransferListener
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.atomic.AtomicLong

/**
 * Opens a cached chunk WAV, blocking (on ExoPlayer's loader thread, never the UI) until the
 * synthesis worker has written it. This is what turns "chunk i+1 is still generating" into a
 * genuine ExoPlayer BUFFERING state: audio stops cleanly, the media session stays in the
 * foreground, the wake lock is held so synthesis continues with the screen off, and playback
 * resumes by itself the instant the file lands — no user tap needed.
 *
 * Waits are abandoned when ExoPlayer cancels the load (thread interrupt) or the playlist is
 * rebuilt ([epoch] moves on). A `.failed` marker is served as a short silence.
 */
class WaitingFileDataSource(
    private val cache: AudioCache,
    private val epoch: AtomicLong,
    private val createdAtEpoch: Long
) : DataSource {

    private val delegate = FileDataSource()

    override fun addTransferListener(transferListener: TransferListener) =
        delegate.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        val path = dataSpec.uri.path ?: throw IOException("No path in ${dataSpec.uri}")
        val target = File(path)
        val failed = cache.failedMarker(target)
        var source = target
        val deadline = System.currentTimeMillis() + MAX_WAIT_MS
        while (!target.exists()) {
            if (failed.exists()) {
                source = cache.silenceFile()
                break
            }
            if (epoch.get() != createdAtEpoch) throw InterruptedIOException("Playlist replaced")
            if (System.currentTimeMillis() > deadline) throw IOException("Timed out waiting for audio")
            try {
                Thread.sleep(POLL_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException("Load canceled")
            }
        }
        if (source === target) target.setLastModified(System.currentTimeMillis()) // LRU touch
        val spec = if (source === target) dataSpec.withUri(Uri.fromFile(target))
        else dataSpec.buildUpon().setUri(Uri.fromFile(source)).setPosition(0).setLength(-1).build()
        return delegate.open(spec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = delegate.read(buffer, offset, length)

    override fun getUri(): Uri? = delegate.uri

    override fun close() = delegate.close()

    companion object {
        private const val POLL_MS = 25L
        private const val MAX_WAIT_MS = 10 * 60 * 1000L
    }
}
