package com.gus.pyroigniter.desktop

import java.io.File
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import kotlin.math.abs
import kotlin.math.max

/**
 * A music track: decoded once to 16-bit PCM for playback, plus a peak envelope for the
 * waveform under the timeline. WAV/AIFF work out of the box; MP3 through mp3spi.
 * The Player tab also uses it to run live shows, so [prepare] opens the audio device
 * ahead of time and [play] then starts within a few milliseconds.
 */
class MusicTrack private constructor(
    val file: File,
    val durationS: Double,
    /** Peak level 0..1 for every [PEAK_RATE]-th of a second. */
    val peaks: FloatArray,
    private val format: AudioFormat,
    private val pcm: ByteArray,
) {
    @Volatile private var clip: Clip? = null
    @Volatile private var openFailed = false
    private val lock = Any()

    /** Opens the audio output now (it takes a moment). Returns false if there is no audio output. */
    fun prepare(): Boolean = synchronized(lock) {
        if (clip != null) return true
        if (openFailed) return false
        runCatching { AudioSystem.getClip().also { it.open(format, pcm, 0, pcm.size) } }
            .onSuccess { clip = it }.onFailure { openFailed = true }
        clip != null
    }

    /** Starts playback at [fromS] into the track. Returns false if there is no audio output. */
    fun play(fromS: Double): Boolean = synchronized(lock) {
        if (!prepare()) return false
        val c = clip ?: return false
        c.stop()
        if (fromS >= durationS) return true
        c.framePosition = (max(0.0, fromS) * format.frameRate).toInt()
        c.start()
        return true
    }

    fun stop() { synchronized(lock) { clip?.stop() } }

    /** Where playback is, in seconds into the track, or null when not playing. */
    val positionS: Double? get() = clip?.takeIf { it.isRunning }?.let { it.microsecondPosition / 1e6 }

    fun close() { synchronized(lock) { runCatching { clip?.close() }; clip = null } }

    companion object {
        const val PEAK_RATE = 50

        fun load(file: File): MusicTrack {
            val src = AudioSystem.getAudioInputStream(file)
            val base = src.format
            val rate = if (base.sampleRate > 0) base.sampleRate else 44100f
            val ch = base.channels.coerceAtLeast(1)
            val target = AudioFormat(AudioFormat.Encoding.PCM_SIGNED, rate, 16, ch, ch * 2, rate, false)
            val pcm = AudioSystem.getAudioInputStream(target, src).use { it.readAllBytes() }
            val frames = pcm.size / (ch * 2)
            val perPeak = (rate / PEAK_RATE).toInt().coerceAtLeast(1)
            val peaks = FloatArray((frames + perPeak - 1) / perPeak)
            var i = 0
            while (i < frames) {
                var p = 0
                val end = minOf(frames, i + perPeak)
                var f = i
                while (f < end) {
                    for (c in 0 until ch) {
                        val o = (f * ch + c) * 2
                        val s = (pcm[o].toInt() and 0xFF) or (pcm[o + 1].toInt() shl 8)
                        p = max(p, abs(s.toShort().toInt()))
                    }
                    f += 2   // every other frame is plenty for a picture
                }
                peaks[i / perPeak] = p / 32768f
                i += perPeak
            }
            return MusicTrack(file, frames / rate.toDouble(), peaks, target, pcm)
        }
    }
}
