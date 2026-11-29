package com.gus.pyroigniter

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

/**
 * Advanced mode's Bluetooth clock sync, in real time, against pretend boxes that behave like
 * firmware 4.5 (PROBE answers with the clock at arrival; NUDGE snaps in the countdown and
 * slews a quarter, max 20 ms, during the show) over a link with random 8–35 ms each way.
 * The crystals are made far worse than real ones (±200 ppm; real ones are ±10–50) and every box starts up to
 * 80 ms off, and the music starts 120 ms late, so there's plenty to correct in a few seconds.
 */
class ConductorTest {
    private class FakeBox(val ppm: Double) {
        var state = "SAFE"; var showT0Ms = 0.0
        fun localMs(t: Long = System.nanoTime()) = t / 1e6 * (1 + ppm / 1e6)
        fun showMs(t: Long = System.nanoTime()) = localMs(t) - showT0Ms
        @Synchronized fun handle(cmd: String): String? {
            val p = cmd.split(" ")
            return when (p[0]) {
                "PROBE" -> {
                    val run = state == "COUNTDOWN" || state == "SHOW"
                    val c = if (run) (showMs() * 1000).toLong() else 0L
                    """{"t":"pk","n":${p[1]},"c":$c,"r":${if (run) 1 else 0},"p":300}"""
                }
                "NUDGE" -> {
                    val e = p[1].toLong()
                    if (state == "COUNTDOWN") showT0Ms -= e
                    else if (state == "SHOW" && abs(e) <= 2000) showT0Ms -= quarterStep(e)
                    null
                }
                else -> null
            }
        }
        @Synchronized fun tick() { if (state == "COUNTDOWN" && showMs() >= 0) state = "SHOW" }
    }

    private class FakeMusic(val startLatencyMs: Long) : MusicSource {
        override var loaded = false; override var playing = false; override var finished = false
        override val durationS = 60.0
        private var startNs = 0L; private var startPos = 0.0
        override suspend fun load(uri: String): Boolean { delay(200); loaded = true; return true }
        override fun playFrom(posS: Double) { startPos = posS; startNs = System.nanoTime() + startLatencyMs * 1_000_000; playing = true }
        override fun positionAt(atNs: Long): Double? =
            if (!playing || System.nanoTime() < startNs) null else startPos + (atNs - startNs) / 1e9
        override fun stop() { playing = false }
        override fun release() { loaded = false; playing = false }
    }

    @Test fun boxesFollowTheShowClockAndTheMusic() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val boxes = mapOf("A" to FakeBox(+200.0), "B" to FakeBox(-200.0))
        val music = FakeMusic(startLatencyMs = 120)
        lateinit var c: Conductor
        val logs = mutableListOf<String>()
        c = Conductor(scope, music,
            sendTimed = { a, cmd, on ->
                on(System.nanoTime())
                scope.launch {
                    delay(8L + Random.nextLong(27))
                    val reply = boxes.getValue(a).handle(cmd)
                    if (reply != null) { delay(8L + Random.nextLong(27)); c.onProbeReply(a, JSONObject(reply), System.nanoTime()) }
                }
                true
            },
            send = { a, cmd -> scope.launch { delay(8L + Random.nextLong(27)); boxes.getValue(a).handle(cmd) }; true },
            log = { synchronized(logs) { logs += it } })
        scope.launch { while (true) { boxes.values.forEach { it.tick() }; delay(2) } }

        // pre-show: link check only, no corrections
        c.setTargets(mapOf("A" to "Box 1", "B" to "Box 2"), emptySet())
        delay(800)
        assertTrue(c.ui.value.boxes.values.all { (it.rttMs ?: 0.0) in 10.0..90.0 })

        // countdown of 2 s; each box starts up to 80 ms off (Bluetooth start commands)
        val start = System.nanoTime()
        boxes.getValue("A").apply { showT0Ms = localMs(start) + 2000 + 80; state = "COUNTDOWN" }
        boxes.getValue("B").apply { showT0Ms = localMs(start) + 2000 - 60; state = "COUNTDOWN" }
        c.setTargets(mapOf("A" to "Box 1", "B" to "Box 2"), setOf("A", "B"))
        // music starts at show time 1 s (board 1000 ms with no plan offset)
        c.startRun(start, 2000, MusicPlan("fake://song", "Song", musicOffsetS = 1.0, planOffsetS = 0.0, latencyMs = 0))

        delay(1700)   // still in the countdown: the snap should already have lined them up
        for ((a, b) in boxes) {
            val now = System.nanoTime()
            val off = c.masterAt(now) - b.showMs(now)
            println("countdown $a off %.1f ms".format(off))
            assertTrue("$a off by $off ms in the countdown", abs(off) < 15)
        }
        delay(7000)   // into the show, music locked (it started 120 ms late), drifting crystals
        assertTrue(c.ui.value.musicLocked)
        assertEquals(MusicState.PLAYING, c.ui.value.music)
        for ((a, b) in boxes) {
            val now = System.nanoTime()
            val off = c.masterAt(now) - b.showMs(now)
            println("show $a off %.1f ms · %s".format(off, c.ui.value.boxes[a]))
            assertTrue("$a off by $off ms during the show", abs(off) < 15)   // typically within ~7 ms; real-time test, loose for busy CI machines
        }
        // and the show clock really is the music: board = song position + 1 s
        val now = System.nanoTime()
        assertEquals(music.positionAt(now)!! * 1000 + 1000, c.masterAt(now), 1.0)
        synchronized(logs) { logs.forEach(::println) }
        c.shutdown(); scope.cancel()
    }
}
