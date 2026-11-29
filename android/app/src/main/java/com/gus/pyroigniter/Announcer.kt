package com.gus.pyroigniter

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

/**
 * Voice announcements + warning sounds. Everything plays on the ALARM audio stream,
 * so it follows the phone's alarm volume (loud, and not muted by media volume).
 *
 *  - say(): spoken text (Android text-to-speech)
 *  - siren(): ~0.9 s rising "whoop-whoop" used while boxes are armed
 *  - buzzer(on): harsh continuous buzzer while a fire button is held
 *
 * Tones are generated in code — no sound files needed.
 */
class Announcer(context: Context) : TextToSpeech.OnInitListener {

    @Volatile var enabled = true
        set(v) { field = v; if (!v) { tts.stop(); buzzer(false) } }

    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val tts = TextToSpeech(context.applicationContext, this)
    @Volatile private var ttsReady = false
    private var utterance = 0

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        tts.language = Locale.US
        tts.setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        tts.setSpeechRate(1.05f)
        ttsReady = true
    }

    /** [interrupt] = cut off whatever is being said (safety messages); otherwise queue. */
    fun say(text: String, interrupt: Boolean = true) {
        if (!enabled || !ttsReady) return
        tts.speak(text, if (interrupt) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "a${utterance++}")
    }

    // ------------------------------------------------------------------ tones
    private val rate = 22050

    private fun track(pcm: ShortArray): AudioTrack =
        AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
            .also { it.write(pcm, 0, pcm.size) }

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
    private val sirenTrack by lazy { track(sirenPcm) }

    fun siren() {
        if (!enabled) return
        runCatching {
            sirenTrack.stop(); sirenTrack.reloadStaticData(); sirenTrack.play()
        }
    }

    /** Square wave at 441 Hz (exactly 50 samples/cycle so the loop is seamless) + a 3rd harmonic edge. */
    private val buzzerPcm: ShortArray by lazy {
        ShortArray(50 * 120) { n ->
            val sq = if (n % 50 < 25) 1.0 else -1.0
            val h3 = sin(2 * PI * 3 * (n % 50) / 50.0) * 0.25
            ((sq * 0.7 + h3) * Short.MAX_VALUE * 0.95).toInt().coerceIn(-32767, 32767).toShort()
        }
    }
    private val buzzerTrack by lazy { track(buzzerPcm) }
    @Volatile private var buzzing = false

    fun buzzer(on: Boolean) {
        if (on == buzzing) return
        if (on && !enabled) return
        buzzing = on
        runCatching {
            if (on) {
                buzzerTrack.stop(); buzzerTrack.reloadStaticData()
                buzzerTrack.setLoopPoints(0, buzzerPcm.size, -1)
                buzzerTrack.play()
            } else {
                buzzerTrack.pause(); buzzerTrack.flush(); buzzerTrack.stop()
            }
        }
    }

    fun release() {
        buzzer(false)
        runCatching { tts.stop(); tts.shutdown() }
        runCatching { sirenTrack.release() }
        runCatching { buzzerTrack.release() }
    }
}
