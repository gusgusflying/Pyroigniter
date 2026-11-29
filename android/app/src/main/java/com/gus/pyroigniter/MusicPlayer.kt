package com.gus.pyroigniter

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** What the conductor needs from a music player (a fake one in tests). */
interface MusicSource {
    val loaded: Boolean
    val playing: Boolean
    val finished: Boolean
    val durationS: Double
    suspend fun load(uri: String): Boolean
    fun playFrom(posS: Double)
    fun positionAt(atNs: Long): Double?
    fun stop()
    fun release()
}

/**
 * The show's music for advanced mode. Position comes from MediaPlayer's timestamp (the
 * audio hardware's own clock), so the show clock can follow what actually plays.
 * Times are System.nanoTime(), the same clock MediaTimestamp anchors to.
 */
class MusicPlayer(private val context: Context) : MusicSource {
    private var mp: MediaPlayer? = null
    @Volatile override var playing = false; private set
    @Volatile override var finished = false; private set
    override var durationS = 0.0; private set

    /** Opens and prepares [uri]. False if the file can't be played. */
    override suspend fun load(uri: String): Boolean {
        release()
        val ready = CompletableDeferred<Boolean>()
        val p = MediaPlayer()
        return runCatching {
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            p.setDataSource(context, Uri.parse(uri))
            p.setOnPreparedListener { ready.complete(true) }
            p.setOnErrorListener { _, _, _ -> ready.complete(false); playing = false; finished = true; true }
            p.setOnCompletionListener { playing = false; finished = true }
            p.prepareAsync()
            val ok = withTimeoutOrNull(10_000) { ready.await() } == true
            if (ok) { mp = p; durationS = p.duration / 1000.0 } else p.release()
            ok
        }.getOrElse { runCatching { p.release() }; false }
    }

    override val loaded get() = mp != null

    /** Starts playing from [posS] seconds into the song. */
    override fun playFrom(posS: Double) {
        val p = mp ?: return
        runCatching {
            val ms = (posS * 1000).toLong().coerceAtLeast(0)
            if (ms > 30) {
                if (Build.VERSION.SDK_INT >= 26) p.seekTo(ms, MediaPlayer.SEEK_CLOSEST) else p.seekTo(ms.toInt())
            }
            p.start(); playing = true; finished = false
        }
    }

    /**
     * Song position (s) at System.nanoTime() [atNs], from the player's timestamp, or null
     * while it isn't playing or hasn't produced a trustworthy timestamp yet.
     */
    override fun positionAt(atNs: Long): Double? {
        val p = mp ?: return null
        if (!playing) return null
        val ts = runCatching { p.timestamp }.getOrNull() ?: return null
        if (ts.mediaClockRate <= 0f) return null
        val anchorNs = ts.anchorSystemNanoTime
        if (atNs - anchorNs > 2_000_000_000L) return null            // stale
        return ts.anchorMediaTimeUs / 1e6 + (atNs - anchorNs) / 1e9 * ts.mediaClockRate
    }

    override fun stop() { runCatching { mp?.pause() }; playing = false }

    override fun release() {
        playing = false; finished = false
        runCatching { mp?.release() }
        mp = null
    }
}
