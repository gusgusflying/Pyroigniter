package com.gus.pyroigniter

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import android.os.SystemClock
import kotlin.random.Random

/**
 * DRY RUN: pretend firing boxes that exist only inside the app.
 *
 * Each simulated box speaks the same text protocol as firmware v3 (ARM, FIRE, SHOW …,
 * CD, fuse guard, countdown, status every 500 ms) and answers with the same JSON, so
 * the whole app can be exercised. There is no Bluetooth and no hardware involved:
 * addresses start with "SIM:" and the view model routes them here instead of to BLE.
 * Simulated boxes always report key IN and continuity on every channel, so every
 * checklist passes.
 */
/** The firmware's slew step: a quarter of the error, rounded, at least 1 ms, at most 20 ms. */
internal fun quarterStep(e: Long): Long {
    var c = (if (e >= 0) e + 2 else e - 2) / 4
    if (c == 0L) c = e.coerceIn(-1, 1)
    return c.coerceIn(-20, 20)
}

class Simulator(private val scope: CoroutineScope) {

    companion object {
        const val PREFIX = "SIM:"
        private const val CHANNELS = 8
        private const val PULSE_MS = 500L
        private const val MAX_CONCURRENT = 4
        private const val ARM_IDLE_MS = 60_000L
    }

    private val _links = MutableStateFlow<Map<String, BleManager.LinkInfo>>(emptyMap())
    val links: StateFlow<Map<String, BleManager.LinkInfo>> = _links
    private val _incoming = MutableSharedFlow<BleManager.Msg>(extraBufferCapacity = 256)
    val incoming: SharedFlow<BleManager.Msg> = _incoming

    private val boxes = mutableMapOf<String, SimBox>()

    fun has(address: String) = address.startsWith(PREFIX)

    fun start(count: Int) {
        stop()
        (1..count).forEach { n ->
            val addr = "$PREFIX$n"
            val name = "DryRun-$n"
            boxes[addr] = SimBox(addr, listOf(90.0, -70.0, 45.0, -110.0)[(n - 1) % 4])
            _links.update { it + (addr to BleManager.LinkInfo(addr, name, BleManager.Link.CONNECTING, BoardType.ESP32)) }
            scope.launch {
                delay(300L + n * 150L)
                if (addr in boxes) {
                    _links.update { it + (addr to BleManager.LinkInfo(addr, name, BleManager.Link.READY, BoardType.ESP32)) }
                    boxes[addr]?.begin()
                }
            }
        }
    }

    fun stop() {
        boxes.values.forEach { it.close() }
        boxes.clear()
        _links.value = emptyMap()
    }

    fun remove(address: String) {
        boxes.remove(address)?.close()
        _links.update { it - address }
    }

    suspend fun send(address: String, cmd: String): Boolean {
        delay(15L + Random.nextLong(25))              // a little fake radio latency
        val b = boxes[address] ?: return false
        b.command(cmd)
        return true
    }

    // ===================================================================== box
    /** [ppm]: how fast this pretend box's crystal runs (advanced mode has something to correct). */
    private inner class SimBox(val address: String, private val ppm: Double = 0.0) {
        private var job: Job? = null
        private val lock = Any()

        private var state = "SAFE"
        private var token = ""
        private var lastActivity = 0L
        private var outMask = 0
        private val fireUntil = LongArray(CHANNELS)
        private var pendingMask = 0
        private val pendingDue = LongArray(CHANNELS)
        private val pendingCue = IntArray(CHANNELS) { -1 }
        private val show = mutableListOf<Pair<Long, Int>>()   // (ms, ch)
        private var showLoaded = false
        private var showNext = 0
        private var showT0 = 0L
        private val contMask = (1 shl CHANNELS) - 1           // dry run: every channel "connected"

        private fun localUs(): Long = (System.nanoTime() / 1000.0 * (1 + ppm / 1e6)).toLong()
        private fun now() = localUs() / 1000
        private fun emit(json: String) { _incoming.tryEmit(BleManager.Msg(address, json)) }
        private fun evt(e: String, k: String? = null, v: String? = null) =
            emit(if (k != null) """{"t":"evt","evt":"$e","$k":"$v"}""" else """{"t":"evt","evt":"$e"}""")
        private fun reject(r: String) = evt("rejected", "reason", r)

        fun begin() {
            emit("""{"t":"evt","evt":"boot"}""")
            job = scope.launch(Dispatchers.Default) {
                var lastStatus = 0L
                while (isActive) {
                    synchronized(lock) { tick() }
                    val t = now()
                    if (t - lastStatus >= 500) { lastStatus = t; synchronized(lock) { status() } }
                    delay(10)
                }
            }
        }

        fun close() { job?.cancel() }

        private fun status() {
            val armLeft = if (state == "ARMED") maxOf(0L, ARM_IDLE_MS - (now() - lastActivity)) else 0L
            val showMs = if (state == "COUNTDOWN" || state == "SHOW") now() - showT0 else 0L
            val dur = show.maxOfOrNull { it.first } ?: 0L
            emit("""{"t":"status","state":"$state","key":1,"vbat":12.70,"ch":$CHANNELS,"cont":$contMask,""" +
                 """"loaded":${if (showLoaded) 1 else 0},"showN":${show.size},"showDur":$dur,"showMs":$showMs,""" +
                 """"next":$showNext,"armLeftMs":$armLeft,"q":${Integer.bitCount(pendingMask)},"fw":3,"bat":12.70}""")
            if (++statusCount % 6 == 1) emit("""{"t":"info","dev":"box","ver":"4.6.0","fw":4,"ch":$CHANNELS,"bp":98,"bt":"sla","bs":1}""")
        }
        private var statusCount = 0

        private fun disarm(reason: String) {
            val wasLive = state != "SAFE"
            val wasShow = state == "COUNTDOWN" || state == "SHOW"
            state = "SAFE"; token = ""; outMask = 0; pendingMask = 0; showNext = 0
            if (wasShow && reason != "show_complete") evt("show_aborted", "reason", reason)
            if (wasLive) evt("disarmed", "reason", reason)
        }

        // ------------------------------------------------- fuse guard (same as firmware)
        private fun startFire(ch: Int) { outMask = outMask or (1 shl (ch - 1)); fireUntil[ch - 1] = now() + PULSE_MS }

        private fun emitFired(ch: Int, cue: Int, due: Long, queued: Boolean) {
            val q = if (queued) 1 else 0
            if (cue >= 0) emit("""{"t":"evt","evt":"cue","i":$cue,"ch":$ch,"ms":${show[cue].first},"at":${now() - showT0},"q":$q}""")
            else emit("""{"t":"evt","evt":"fired","ch":$ch,"q":$q,"waitMs":${now() - due}}""")
        }

        private fun requestFire(ch: Int, cue: Int) {
            if (Integer.bitCount(outMask) < MAX_CONCURRENT) { startFire(ch); emitFired(ch, cue, now(), false) }
            else { pendingMask = pendingMask or (1 shl (ch - 1)); pendingDue[ch - 1] = now(); pendingCue[ch - 1] = cue }
        }

        private fun tick() {
            val t = now()
            val mayFire = state == "ARMED" || state == "SHOW"
            if (!mayFire) { outMask = 0; pendingMask = 0 }
            for (i in 0 until CHANNELS) if (outMask and (1 shl i) != 0 && t >= fireUntil[i]) outMask = outMask and (1 shl i).inv()
            while (mayFire && pendingMask != 0 && Integer.bitCount(outMask) < MAX_CONCURRENT) {
                val best = (0 until CHANNELS).filter { pendingMask and (1 shl it) != 0 }.minBy { pendingDue[it] }
                pendingMask = pendingMask and (1 shl best).inv()
                startFire(best + 1)
                emitFired(best + 1, pendingCue[best], pendingDue[best], true)
            }
            when (state) {
                "ARMED" -> if (t - lastActivity > ARM_IDLE_MS) disarm("timeout")
                "COUNTDOWN" -> if (t >= showT0) { state = "SHOW"; evt("show_started") }
                "SHOW" -> {
                    while (showNext < show.size && show[showNext].first <= t - showT0) {
                        requestFire(show[showNext].second, showNext); showNext++
                    }
                    if (showNext >= show.size && outMask == 0 && pendingMask == 0) { evt("show_complete"); disarm("show_complete") }
                }
            }
        }

        private fun startCountdown(cd: Long) {
            if (cd !in 3000..600_000) { reject("bad_countdown"); return }
            showNext = 0; showT0 = now() + cd + Random.nextLong(-40, 40); state = "COUNTDOWN"
            emit("""{"t":"evt","evt":"countdown","cdMs":$cd}""")
        }

        // ------------------------------------------------------------ commands
        fun command(raw: String) = synchronized(lock) {
            val cmd = raw.trim()
            val p = cmd.split(" ")
            when {
                cmd == "PING" -> {}
                p[0] == "SEL" -> {}                            // screen only (the pretend boxes have none)
                p[0] == "PROBE" && p.size == 2 -> {
                    val running = state == "COUNTDOWN" || state == "SHOW"
                    val c = if (running) localUs() - showT0 * 1000 else 0L
                    val reply = """{"t":"pk","n":${p[1]},"c":$c,"r":${if (running) 1 else 0},"p":200}"""
                    scope.launch { delay(15L + Random.nextLong(25)); emit(reply) }
                }
                p[0] == "NUDGE" && p.size == 2 -> {
                    val e = p[1].toLongOrNull() ?: 0L
                    if ((state == "COUNTDOWN" || state == "SHOW") && e in -10_000..10_000) {
                        if (state == "COUNTDOWN") showT0 -= e
                        else if (e in -2000..2000) showT0 -= quarterStep(e)
                    }
                }
                cmd == "STATUS" -> status()
                cmd == "DISARM" -> if (state != "SAFE") disarm("user") else status()
                cmd == "ARM" -> {
                    if (state != "SAFE") { reject("not_safe_state"); return@synchronized }
                    token = "%06d".format(Random.nextInt(1_000_000))
                    state = "ARMED"; lastActivity = now()
                    evt("armed", "token", token)
                }
                p[0] == "FIRE" && p.size == 3 -> {
                    val ch = p[2].toIntOrNull() ?: 0
                    when {
                        state != "ARMED" -> reject("not_armed")
                        p[1] != token -> disarm("bad_token")
                        ch !in 1..CHANNELS -> reject("bad_channel")
                        (outMask or pendingMask) and (1 shl (ch - 1)) != 0 -> reject("already_firing")
                        else -> { requestFire(ch, -1); lastActivity = now() }
                    }
                }
                p[0] == "CD" && p.size == 4 -> {
                    val cd = p[2].toLongOrNull() ?: 0; val mask = p[3].toLongOrNull() ?: 0
                    when {
                        state != "ARMED" -> reject("not_armed")
                        p[1] != token -> disarm("bad_token")
                        mask == 0L || mask shr CHANNELS != 0L -> reject("bad_channel")
                        else -> {
                            show.clear()
                            (0 until CHANNELS).filter { mask and (1L shl it) != 0L }.forEach { show += 0L to it + 1 }
                            showLoaded = true; lastActivity = now()
                            startCountdown(cd)
                        }
                    }
                }
                p[0] == "SHOW" && p.size >= 2 -> when (p[1]) {
                    "CLEAR" -> if (state != "SAFE") reject("not_safe_state") else { show.clear(); showLoaded = false; evt("show_cleared") }
                    "ADD" -> {
                        val ch = p.getOrNull(2)?.toIntOrNull() ?: 0; val ms = p.getOrNull(3)?.toLongOrNull() ?: -1
                        when {
                            state != "SAFE" -> reject("not_safe_state")
                            ch !in 1..CHANNELS -> reject("bad_channel")
                            ms !in 0..3_600_000 -> reject("cue_too_late")
                            show.any { it.second == ch } -> reject("channel_reused")
                            else -> { show += ms to ch; showLoaded = false }
                        }
                    }
                    "END" -> {
                        val n = p.getOrNull(2)?.toIntOrNull() ?: -1
                        if (state != "SAFE") reject("not_safe_state")
                        else if (n != show.size || n == 0) { show.clear(); showLoaded = false; reject("count_mismatch") }
                        else {
                            show.sortBy { it.first }
                            showLoaded = true; showNext = 0
                            val chMask = show.fold(0) { m, c -> m or (1 shl (c.second - 1)) }
                            emit("""{"t":"evt","evt":"show_loaded","n":${show.size},"durMs":${show.last().first},"chMask":$chMask}""")
                        }
                    }
                    "START" -> {
                        val cd = p.getOrNull(3)?.toLongOrNull() ?: 5000L
                        when {
                            state != "ARMED" -> reject("not_armed")
                            p.getOrNull(2) != token -> disarm("bad_token")
                            !showLoaded -> reject("no_show_loaded")
                            else -> startCountdown(cd)
                        }
                    }
                    "ABORT" -> if (state == "COUNTDOWN" || state == "SHOW") disarm("user_abort")
                    else -> reject("unknown_show_command")
                }
                else -> reject("unknown_command")
            }
        }
    }
}
