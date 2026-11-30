package com.gus.pyroigniter.desktop

import kotlinx.coroutines.delay
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.math.PI
import kotlin.math.sin

/**
 * Voice announcements + warning sounds, the same ones the phone app uses:
 *  - say(): spoken text (spd-say / espeak-ng / espeak, whichever is installed)
 *  - siren(): ~0.9 s rising "whoop-whoop" while boxes sit armed
 *  - buzz(ms): the harsh fire buzzer (0.7 s before a typed FIRE goes out)
 *
 * Tones are generated in code (same waveforms as the phone), no sound files needed.
 * Nothing here can block or break firing: no sound card or no speech engine just means silence.
 */
class Announcer {
    @Volatile var enabled = true
        set(v) { field = v; if (!v) { stopTones(); stopSpeech() } }

    // ------------------------------------------------------------------ speech
    /** The speech program found on this computer, or null (then say() is silent). */
    val speechEngine: String? by lazy {
        listOf("spd-say", "espeak-ng", "espeak").firstOrNull { exe ->
            System.getenv("PATH").orEmpty().split(':').any { java.io.File(it, exe).canExecute() }
        }
    }
    private val speech = Executors.newSingleThreadExecutor { r -> Thread(r, "pyro-speech").apply { isDaemon = true } }
    private val speechGen = AtomicInteger()
    @Volatile private var speaking: Process? = null

    /** [interrupt] = cut off whatever is being said (safety messages); otherwise queue. */
    fun say(text: String, interrupt: Boolean = true) {
        if (!enabled) return
        val exe = speechEngine ?: return
        val g = if (interrupt) { stopSpeech(); speechGen.get() } else speechGen.get()
        speech.submit {
            if (speechGen.get() != g || !enabled) return@submit
            runCatching {
                val cmd = when (exe) {
                    "spd-say" -> listOf(exe, "-w", "-r", "5", "-i", "100", text)
                    else -> listOf(exe, "-s", "175", "-a", "200", text)
                }
                val p = ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
                speaking = p
                if (!p.waitFor(15, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly()
                speaking = null
            }
        }
    }

    private fun stopSpeech() {
        speechGen.incrementAndGet()            // queued lines are dropped
        speaking?.destroy()
        if (speechEngine == "spd-say") runCatching { ProcessBuilder("spd-say", "-S").start() }
    }

    // ------------------------------------------------------------------ tones
    private val rate = 22050f
    private val format = AudioFormat(rate, 16, 1, true, false)
    private val audio = Executors.newSingleThreadExecutor { r -> Thread(r, "pyro-tones").apply { isDaemon = true; priority = Thread.MAX_PRIORITY } }
    private val toneGen = AtomicInteger()
    @Volatile private var line: SourceDataLine? = null
    /** False once opening the sound output failed (no sound card): tones are skipped. */
    @Volatile var audioOk = true; private set

    private fun openLine(): SourceDataLine? = line ?: runCatching {
        AudioSystem.getSourceDataLine(format).also { it.open(format, 4410 * 2); it.start(); line = it }
    }.onFailure { audioOk = false }.getOrNull()

    /** Plays [pcm] from the start, cutting off any tone that's playing. */
    private fun play(pcm: ShortArray) {
        if (!enabled || !audioOk) return
        val g = toneGen.incrementAndGet()
        audio.submit {
            val l = openLine() ?: return@submit
            runCatching {
                l.flush()
                val bytes = ByteArray(pcm.size * 2)
                for (i in pcm.indices) { bytes[2 * i] = pcm[i].toInt().toByte(); bytes[2 * i + 1] = (pcm[i].toInt() shr 8).toByte() }
                var off = 0
                val chunk = 882                  // 20 ms, so a newer sound takes over quickly
                while (off < bytes.size && toneGen.get() == g && enabled) {
                    val n = minOf(chunk, bytes.size - off)
                    l.write(bytes, off, n); off += n
                }
                if (toneGen.get() != g) l.flush()
            }
        }
    }

    fun stopTones() { toneGen.incrementAndGet(); runCatching { line?.flush() } }

    /** Two rising sweeps 700 → 1500 Hz, like a short siren. */
    private val sirenPcm: ShortArray by lazy {
        val one = (rate * 0.42).toInt(); val gap = (rate * 0.05).toInt()
        val out = ShortArray((one + gap) * 2)
        var phase = 0.0; var i = 0
        repeat(2) {
            for (n in 0 until one) {
                val f = 700.0 + 800.0 * n / one
                phase += 2 * PI * f / rate
                val env = minOf(1.0, n / 200.0, (one - n) / 200.0)
                out[i++] = (sin(phase) * 0.9 * env * Short.MAX_VALUE).toInt().toShort()
            }
            i += gap
        }
        out
    }

    fun siren() = play(sirenPcm)

    /** Square wave at 441 Hz (50 samples/cycle) + a 3rd harmonic edge, [ms] long. */
    private fun buzzerPcm(ms: Long): ShortArray {
        val n = (rate * ms / 1000).toInt()
        return ShortArray(n) { i ->
            val sq = if (i % 50 < 25) 1.0 else -1.0
            val h3 = sin(2 * PI * 3 * (i % 50) / 50.0) * 0.25
            val env = minOf(1.0, (n - i) / 100.0)     // no click at the end
            ((sq * 0.7 + h3) * env * Short.MAX_VALUE * 0.95).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    /**
     * Sounds the fire buzzer and returns after exactly [ms] of wall-clock time, whether or not
     * any sound could be played. Callers send the fire command after it returns.
     */
    suspend fun buzz(ms: Long, siren: Boolean = false) {
        stopSpeech()
        play(if (siren) mix(buzzerPcm(ms), sirenPcm) else buzzerPcm(ms))
        delay(ms)
    }

    /** Both sounds at once (the line plays one sound at a time), each at 60 %. */
    private fun mix(a: ShortArray, b: ShortArray) = ShortArray(maxOf(a.size, b.size)) { i ->
        ((a.getOrElse(i) { 0 } * 0.6) + (b.getOrElse(i) { 0 } * 0.6)).toInt().coerceIn(-32767, 32767).toShort()
    }

    fun release() {
        stopTones(); stopSpeech()
        runCatching { line?.close() }
        audio.shutdownNow(); speech.shutdownNow()
    }
}
