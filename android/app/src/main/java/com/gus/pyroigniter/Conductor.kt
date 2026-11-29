package com.gus.pyroigniter

import com.gus.pyroigniter.show.ShowSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/** How one box's clock compares with the phone's show clock. */
data class BoxSync(
    val label: String,
    val errMs: Double? = null,      // last measured offset (master − box), ms; + = box is behind
    val rttMs: Double? = null,      // Bluetooth round trip, ms (median of recent)
    val goodAtNs: Long = 0,         // last usable measurement
    val samples: Int = 0,
    val nudges: Int = 0,
)

enum class MusicState { NONE, LOADING, WAITING, PLAYING, ENDED, FAILED }

data class ConductorUi(
    val running: Boolean = false,
    val music: MusicState = MusicState.NONE,
    val musicName: String? = null,
    val musicLocked: Boolean = false,
    val songPosS: Double? = null,
    val boxes: Map<String, BoxSync> = emptyMap(),
)

/** What to play during a run. */
data class MusicPlan(val uri: String, val name: String, val musicOffsetS: Double, val planOffsetS: Double, val latencyMs: Int)

/**
 * Phone advanced mode: what the PyroLink + desktop do, over Bluetooth.
 *
 *  - Show clock: free-running from the countdown start, then locked to the music the moment
 *    it plays (the player's hardware timestamp), so cues follow what you hear.
 *  - Timing probes: each box answers "PROBE n" with its own show clock at the instant the
 *    command arrived. The round trip gives the one-way delay; only quick, clean round trips
 *    are used. The box's offset from the show clock is then corrected with "NUDGE <ms>"
 *    (snap during the countdown, gentle slew once cues fire, done by the box itself).
 *  - Probes also run before a show (link check: round-trip times only).
 *
 * Boxes always keep their own crystal clock: if probes stop, the show carries on unsynced;
 * a lost Bluetooth link stops that box, as always.
 */
class Conductor(
    private val scope: CoroutineScope,
    private val music: MusicSource,
    private val sendTimed: suspend (String, String, (Long) -> Unit) -> Boolean,
    private val send: suspend (String, String) -> Boolean,
    private val log: (String) -> Unit,
) {
    companion object {
        const val PROBE_EVERY_MS = 250L
        const val WINDOW_COUNTDOWN = 3  // good samples per correction: snap during the countdown
        const val WINDOW_SHOW = 2       // and per slew step once cues fire (the box applies ¼ of it)
        const val MUSIC_LEAD_MS = 100.0 // players take ~0.1 s to actually start: start that much early
        const val DEADBAND_MS = 2.0
        const val WARN_MS = 40.0
        const val STALE_MS = 3000L
    }

    private val _ui = MutableStateFlow(ConductorUi())
    val ui: StateFlow<ConductorUi> = _ui

    // ---- show clock
    @Volatile private var running = false
    @Volatile private var freeBaseNs = 0L
    @Volatile private var freeBaseMs = 0.0
    @Volatile private var plan: MusicPlan? = null
    @Volatile private var musicStarted = false
    @Volatile private var locked = false

    /** The show (board) clock at System.nanoTime() [t]: music-locked when it can be. */
    fun masterAt(t: Long): Double {
        val p = plan
        if (locked && p != null) music.positionAt(t)?.let { return ShowSync.boardMsFromSong(it, p.musicOffsetS, p.planOffsetS, p.latencyMs) }
        return freeBaseMs + (t - freeBaseNs) / 1e6
    }

    fun masterMsNow(): Long? = if (running) masterAt(System.nanoTime()).toLong() else null

    // ---- per box
    private class Track(val label: String) {
        var lastProbeNs = 0L
        val rtts = ArrayDeque<Double>()
        val errs = ArrayDeque<Double>()
        var sync = BoxSync(label)
        var inRun = false
    }
    private val tracks = HashMap<String, Track>()
    private val pending = HashMap<Long, Pair<String, Long>>()     // probe n -> (address, issued ns)
    private var probeN = 1L
    private var job: Job? = null

    /** Which boxes to probe ([inRun] = also correct their clocks). Called every ~250 ms by the app. */
    @Synchronized
    fun setTargets(boxes: Map<String, String>, inRun: Set<String>) {
        tracks.keys.retainAll(boxes.keys)
        boxes.forEach { (a, label) -> tracks.getOrPut(a) { Track(label) }.inRun = a in inRun }
        if (job?.isActive != true && boxes.isNotEmpty()) job = scope.launch { loop() }
        publish()
    }

    /** A run starts: the countdown began at System.nanoTime() [startNs], T=0 after [countdownMs]. */
    fun startRun(startNs: Long, countdownMs: Long, music: MusicPlan?) {
        freeBaseNs = startNs; freeBaseMs = -countdownMs.toDouble()
        plan = music; musicStarted = false; locked = false
        synchronized(this) { tracks.values.forEach { it.errs.clear(); it.sync = it.sync.copy(errMs = null, nudges = 0) } }
        running = true
        _ui.value = _ui.value.copy(running = true, music = if (music == null) MusicState.NONE else MusicState.LOADING, musicName = music?.name,
                                   musicLocked = false, songPosS = null)
        if (music != null) scope.launch {
            val ok = this@Conductor.music.load(music.uri)
            if (!running) return@launch
            if (!ok) { log("⚠ Music couldn't be opened: ${music.name}. The show runs on the boxes' clocks."); _ui.value = _ui.value.copy(music = MusicState.FAILED); return@launch }
            _ui.value = _ui.value.copy(music = MusicState.WAITING)
        }
    }

    fun stopRun() {
        running = false
        music.stop(); music.release()
        plan = null; locked = false; musicStarted = false
        _ui.value = _ui.value.copy(running = false, music = MusicState.NONE, musicLocked = false, songPosS = null)
    }

    fun shutdown() { stopRun(); job?.cancel(); job = null }

    // ---- the loop: music start/lock, probes
    private suspend fun loop() {
        while (scope.isActive) {
            val now = System.nanoTime()
            if (running) serviceMusic(now)
            val due = synchronized(this) {
                pending.entries.removeIf { now - it.value.second > 2_000_000_000L }
                tracks.filter { now - it.value.lastProbeNs >= PROBE_EVERY_MS * 1_000_000 }.keys.toList()
                    .onEach { tracks[it]!!.lastProbeNs = now }
            }
            due.forEach { a -> scope.launch { probe(a) } }
            if (synchronized(this) { tracks.isEmpty() } && !running) { publish(); return }
            publish()
            delay(if (running && !musicStarted) 5 else 40)
        }
    }

    private fun serviceMusic(now: Long) {
        val p = plan ?: return
        if (!musicStarted) {
            if (!music.loaded) return
            val m = masterAt(now)
            val startBoard = ShowSync.boardMsFromSong(0.0, p.musicOffsetS, p.planOffsetS, p.latencyMs)
            if (m < startBoard - MUSIC_LEAD_MS) return
            val pos = maxOf(0.0, ShowSync.reportedSongPos(m + MUSIC_LEAD_MS, p.musicOffsetS, p.planOffsetS, p.latencyMs))
            if (pos >= music.durationS) { musicStarted = true; _ui.value = _ui.value.copy(music = MusicState.ENDED); return }
            music.playFrom(pos)
            musicStarted = true
            log("♫ Music started at %.1f s".format(pos))
            _ui.value = _ui.value.copy(music = MusicState.PLAYING)
            return
        }
        if (!locked && music.playing && music.positionAt(now) != null) {
            val before = freeBaseMs + (now - freeBaseNs) / 1e6
            locked = true
            val after = masterAt(now)
            log("♫ Show clock locked to the music (%+.0f ms)".format(after - before))
            _ui.value = _ui.value.copy(musicLocked = true)
        } else if (locked && !music.playing) {
            // song over (or failed): keep counting on from where the music left the clock
            // (the free-running clock was kept aligned with the music while it played)
            val m = freeBaseMs + (now - freeBaseNs) / 1e6
            freeBaseNs = now; freeBaseMs = m
            locked = false
            log("♫ Music ended: the show clock runs on")
            _ui.value = _ui.value.copy(musicLocked = false, music = MusicState.ENDED)
        }
        if (locked) {
            // keep the free-running clock aligned, so losing the music never jumps the clock
            val m = masterAt(now); freeBaseNs = now; freeBaseMs = m
        }
    }

    private suspend fun probe(address: String) {
        val n = synchronized(this) { probeN++ }
        synchronized(this) { pending[n] = address to System.nanoTime() }
        val ok = sendTimed(address, "PROBE $n") { at -> synchronized(this) { pending[n]?.let { pending[n] = it.first to at } } }
        if (!ok) synchronized(this) { pending.remove(n) }
    }

    /** {"t":"pk","n":..,"c":<box show clock, µs>,"r":0|1,"p":<µs inside the box>} arrived at [atNs]. */
    fun onProbeReply(address: String, j: JSONObject, atNs: Long) {
        val corr: Pair<Int, String>?
        synchronized(this) {
            val (a, sentNs) = pending.remove(j.optLong("n")) ?: return
            if (a != address) return
            val t = tracks[address] ?: return
            val rttMs = (atNs - sentNs - j.optLong("p") * 1000) / 1e6
            if (rttMs <= 0 || rttMs > 1500) return
            t.rtts.addLast(rttMs); while (t.rtts.size > 20) t.rtts.removeFirst()
            val minRtt = t.rtts.min()
            val med = t.rtts.sorted()[t.rtts.size / 2]
            t.sync = t.sync.copy(rttMs = med)
            // quick round trips only: the quicker, the less room for an uneven out/back split
            val good = rttMs <= maxOf(minRtt + 10.0, med)
            if (!good || j.optInt("r") != 1 || !running) return
            // the box read its clock when the command arrived: half a (clean) round trip after we sent it
            val arriveNs = sentNs + ((rttMs / 2) * 1e6).toLong()
            val err = masterAt(arriveNs) - j.optLong("c") / 1000.0
            val window = if (masterAt(atNs) < 0) WINDOW_COUNTDOWN else WINDOW_SHOW
            t.errs.addLast(err); while (t.errs.size > window) t.errs.removeFirst()
            val e = t.errs.average()
            t.sync = t.sync.copy(errMs = e, goodAtNs = atNs, samples = t.sync.samples + 1)
            corr = if (t.inRun && t.errs.size >= window && abs(e) >= DEADBAND_MS) {
                t.errs.clear(); t.sync = t.sync.copy(nudges = t.sync.nudges + 1)
                e.roundToInt() to t.label
            } else null
        }
        corr?.let { (ms, label) ->
            if (abs(ms) >= 150) log("⚠ $label clock was ${"%+d".format(ms)} ms off the show clock — corrected")
            scope.launch { send(address, "NUDGE $ms") }
        }
    }

    private fun publish() {
        val now = System.nanoTime()
        val p = plan
        val boxes = synchronized(this) { tracks.mapValues { it.value.sync } }
        _ui.value = _ui.value.copy(
            boxes = boxes,
            songPosS = if (locked && p != null) music.positionAt(now)?.let { it - p.latencyMs / 1000.0 } else null,
        )
    }

    /** True if [s] hasn't had a usable timing measurement for a while. */
    fun stale(s: BoxSync, now: Long = System.nanoTime()) = s.goodAtNs == 0L || now - s.goodAtNs > STALE_MS * 1_000_000
}
