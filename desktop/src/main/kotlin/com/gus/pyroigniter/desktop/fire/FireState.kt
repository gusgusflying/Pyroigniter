package com.gus.pyroigniter.desktop.fire

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.gus.pyroigniter.desktop.Announcer
import com.gus.pyroigniter.desktop.MusicTrack
import com.gus.pyroigniter.show.Plan
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/** Something that carries PyroLink lines: the real USB port, or the built-in simulator. */
interface Transport {
    fun write(line: String): Boolean
    fun close()
}

/** What one box last told us (same fields the phone app reads). */
data class BoardStatus(
    val state: String = "UNKNOWN",   // SAFE | ARMED | COUNTDOWN | SHOW
    val keyIn: Boolean = false,
    val batteryV: Float = 0f,
    val channels: Int = 0,
    val contMask: Long = 0,
    val showLoaded: Boolean = false,
    val showCount: Int = 0,
    val showDurMs: Long = 0,
    val showMs: Long = 0,
    val nextCue: Int = 0,
    val armLeftMs: Long = 0,
    val queued: Int = 0,
    val fw: Int = 0,
    val syncErrMs: Long = 0,         // "sy": last beacon error (the box's timing check)
    val owner: Int = 0,              // 0 none, 1 phone (Bluetooth), 2 desktop (2.4 GHz)
    val testMode: Boolean = false,   // box is in no-match test mode ("tm")
    val checking: Boolean = false,   // key-on channel check running ("ck")
    val packV: Float = -1f,          // firing battery ("bat", box 4.3+); -1 = can't tell (key out and no sense divider)
) {
    fun cont(ch: Int) = ch in 1..channels && (contMask shr (ch - 1)) and 1L == 1L
    val anyContinuity get() = contMask != 0L
    val live get() = state == "ARMED" || state == "COUNTDOWN" || state == "SHOW"
    val showActive get() = state == "COUNTDOWN" || state == "SHOW"
    val phoneOwns get() = owner == 1
}

/**
 * Post-fire continuity check, per fired channel (box firmware 4.2+). The box watches the
 * channel for ~1.5 s after its pulse.
 *  CONFIRMED = continuity went away: the bridgewire burned through, the match fired.
 *  CLOSED    = it still had continuity. MJG matches are built to fire in series and often stay
 *              closed after a good ignition, so this is only a FAIL when the strict rule is on.
 *  UNKNOWN   = no answer (key pulled, older firmware, or no report in time).
 */
enum class FireCheck { PENDING, CONFIRMED, CLOSED, UNKNOWN }

/** One log line. Repeats of the same line stack into one entry (count + latest time). */
data class LogEntry(val time: String, val text: String, val count: Int = 1, val firstTime: String = time, val key: String? = null) {
    val warn get() = "⚠" in text || "✋" in text || "✗" in text
    override fun toString() = "$time  $text" + if (count > 1) "  ×$count" else ""
}

/** Which radio the PyroLink uses for a box right now. */
enum class Via { ESPNOW, LORA }

/** OFF = ESP-NOW only · AUTO = LoRa takes over a box whose ESP-NOW is lost or weak · ON = LoRa for every box. */
enum class LoraMode(val wire: String, val label: String) { OFF("OFF", "Off"), AUTO("AUTO", "Auto backup"), ON("ON", "LoRa only") }

data class BoxState(
    val no: Int,
    val online: Boolean = true,
    val rssi: Int = 0,
    val via: Via = Via.ESPNOW,
    val netRssi: Int = 0,
    val loraRssi: Int = 0,
    val loraSnr: Int = 0,
    val board: BoardStatus = BoardStatus(),
    val statusAt: Long = 0,
    val token: String? = null,
    val busy: Boolean = false,
    val fired: Set<Int> = emptySet(),
    val signature: String? = null,   // the plan part this box verified (Plan.signature)
    val driftMs: Long? = null,       // box clock − master clock, during a run
    val checks: Map<Int, FireCheck> = emptyMap(),   // post-fire check per channel fired since ARM
    val loraCap: Int = -1,           // 1 = has working LoRa, 0 = no LoRa (DevKit / radio failed), -1 = not reported
    val hw: String? = null,          // "heltec_v3" | "devkit" (from the box's info line)
    val release: String? = null,     // firmware release, e.g. "4.2.0" (null = older than 4.2)
    val batPct: Int = -1,            // firing battery charge % (from the box's info line)
    val batType: String? = null,     // "sla" | "lifepo4" | "lipo3s"
    val batSense: Boolean? = null,   // the box has the battery sense divider (reads with the key out)
    val ota: Boolean? = null,        // the box can take firmware over the radio (4.7+ with a two-slot flash layout)
) {
    /** Battery volts: the box's own reading (4.3+), else the key-side voltage while the key is in. */
    val batteryV: Float? get() = board.packV.takeIf { it >= 0 } ?: board.batteryV.takeIf { board.keyIn && it > 0 }
    val batteryLow get() = batPct in 0 until LOW_BAT_PCT
    val hasLora get() = loraCap == 1
    val noLora get() = loraCap == 0
    val label get() = "Box $no"
    val armed get() = board.state == "ARMED"
    fun fresh(now: Long = System.currentTimeMillis()) = online && now - statusAt < STALE_MS

    /** [test] = the app is in no-match test mode: the continuity rule is inverted. */
    fun armChecks(safetyOn: Boolean, test: Boolean = false, now: Long = System.currentTimeMillis()): List<Pair<String, Boolean>> = listOf(
        "Linked" to online,
        "Status live" to fresh(now),
        "Not in use by the phone" to !(board.live && board.phoneOwns),
        "Arm key IN" to board.keyIn,
        "Key-on channel check finished" to !board.checking,
    ) + (if (test) listOf(
        "Box in no-match test mode" to board.testMode,
        "Nothing connected (every channel open)" to (board.contMask == 0L),
    ) else listOf(
        "At least one channel has continuity" to board.anyContinuity,
        "Box not in test mode" to !board.testMode,
    )) + listOf(
        "Box SAFE" to (board.state == "SAFE"),
        "App safety OFF" to !safetyOn,
    )
    fun canArm(safetyOn: Boolean, uploading: Boolean, test: Boolean = false) = armChecks(safetyOn, test).all { it.second } && !busy && !uploading
    fun canFire(ch: Int, safetyOn: Boolean, test: Boolean = false) = fresh() && armed && token != null && board.keyIn && !safetyOn && !busy &&
        ch in 1..board.channels && (if (test) board.testMode && board.contMask == 0L else board.cont(ch))

    companion object { const val STALE_MS = 2500L; const val LOW_BAT_PCT = 20 }
}

data class CueHit(val box: Int, val channel: Int, val plannedMs: Long, val actualMs: Long, val queued: Boolean)

/** A show running on one or more boxes, locked to the music. */
data class Run(
    val boxes: Set<Int>,
    val countdownMs: Long,
    val title: String,
    val withMusic: Boolean,
    val done: Set<Int> = emptySet(),
    val failed: Set<Int> = emptySet(),   // boxes stopped by the strict post-fire rule (the rest carry on)
    val startedNs: Long = System.nanoTime(),
) {
    val finished get() = (done + failed).containsAll(boxes)
}

enum class LinkStatus { OFF, CONNECTING, ONLINE, SILENT }

/** The panel's tabs: connect to a PyroLink, fire, and everything you set once. */
enum class PanelTab(val label: String) { CONNECT("Connect"), FIRE("Fire"), SETTINGS("Settings") }

/** Everything the music + sync loop needs, captured when the show starts. */
private class SyncCtx(val music: MusicTrack?, val musicOffsetS: Double, val planOffsetS: Double, val latencyMs: Int)

/**
 * The desktop firing controller. Talks to the PyroLink USB radio, which relays the
 * v3 box protocol to every box over 2.4 GHz and beacons the master show clock.
 *
 * App-side safeties (on top of everything the boxes enforce themselves):
 *  - SAFETY switch, ON at start-up and after anything goes wrong. Arming needs it OFF;
 *    turning it ON disarms every box this app armed.
 *  - A box can only be armed when it's linked, its status is fresh, the key is in, it
 *    has continuity, it's SAFE and the phone isn't controlling it.
 *  - Single channels fire only after FIRE is typed in the firing overlay (then a 0.7 s buzzer), only on an armed box,
 *    only on a channel with continuity.
 *  - A show starts only when every box in it holds THIS plan (verified by count,
 *    length and checksum), is armed by us, has fresh status and continuity on every
 *    channel the show uses, and you confirm the start.
 *  - Any box dropping out, refusing, disarming, or the PyroLink going quiet stops the
 *    whole show on every box. ABORT (button, Esc, or the PyroLink's own button) always works.
 *  - Heartbeat: PING to the PyroLink every 500 ms; if this app hangs or closes, the
 *    PyroLink tells every box within 3 s and they disarm.
 */
class FireState(val voice: Announcer = Announcer()) {
    companion object {
        const val CONT_LOG_MS = 5000L
        const val FIRE_CHECK_TIMEOUT_MS = 6000L
        /** Fire buzzer between the typed FIRE and the command, same as the phone's hold time. */
        const val FIRE_BUZZ_MS = 700L
        /** Compose Desktop's UI thread (the Swing EDT). All state changes happen here. */
        val Ui = java.util.concurrent.Executor { javax.swing.SwingUtilities.invokeLater(it) }.asCoroutineDispatcher()
    }
    private val scope = CoroutineScope(SupervisorJob() + Ui)
    private val time = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")

    // ---------------------------------------------------------------- UI state
    var ports by mutableStateOf<List<PortInfo>>(emptyList()); private set
    var portPath by mutableStateOf<String?>(null)
    var link by mutableStateOf(LinkStatus.OFF); private set
    var linkFw by mutableStateOf(0); private set
    /** The connected PyroLink's firmware release ("1.2.0"; null = older than 1.2) and board ("heltec_v3" | "devkit"). */
    var linkRelease by mutableStateOf<String?>(null); private set
    var linkHw by mutableStateOf<String?>(null); private set
    var wifiChannel by mutableStateOf(0); private set
    var simulated by mutableStateOf(false); private set
    var boxes by mutableStateOf<List<BoxState>>(emptyList()); private set
    var safetyOn by mutableStateOf(true); private set
    var log by mutableStateOf<List<LogEntry>>(emptyList()); private set
    /**
     * Strict post-fire rule. OFF (default): a fired channel that keeps continuity is logged
     * as a warning. ON: it's a FAIL, and during a show that box is aborted (the others carry on).
     */
    var strictFireCheck by mutableStateOf(false)
    var uploading by mutableStateOf(false); private set
    var run by mutableStateOf<Run?>(null); private set
    var cueHits by mutableStateOf<List<CueHit>>(emptyList()); private set
    var conflict by mutableStateOf<Set<Int>>(emptySet()); private set
    /** LoRa backup setting (saved by AppState) and whether the PyroLink has a working LoRa radio. */
    var loraMode by mutableStateOf(LoraMode.OFF); private set
    var loraAvailable by mutableStateOf(false); private set
    private var runPlan: Plan? = null
    /** No-match test mode: outputs are energized with nothing connected (see startTestMode). */
    var testMode by mutableStateOf(false); private set

    // ---------------------------------------------------------------- single-channel firing (type FIRE)
    /** Channels picked for the firing overlay: (box, channel). The overlay is open while this isn't empty. */
    var fireTargets by mutableStateOf<List<Pair<Int, Int>>>(emptyList()); private set
    val fireOverlay get() = fireTargets.isNotEmpty()
    /** True during the 0.7 s buzzer between the typed FIRE and the commands going out. */
    var firing by mutableStateOf(false); private set
    private var fireJob: Job? = null
    /** Voice + warning sounds on (saved in settings). */
    var soundsOn by mutableStateOf(true); private set
    fun setSounds(on: Boolean, announce: Boolean = true) { soundsOn = on; voice.enabled = on; if (on && announce) voice.say("Voice on.") }
    var panelOpen by mutableStateOf(false)
    var panelTab by mutableStateOf(PanelTab.CONNECT)
    fun openPanel(tab: PanelTab) { panelTab = if (tab == PanelTab.CONNECT) PanelTab.FIRE else tab; panelOpen = true }
    var toast by mutableStateOf<String?>(null)
    /** Set when a run ends; the Player shows it until the next start. */
    var lastResult by mutableStateOf<String?>(null); private set

    // Read every frame by the Player (written by the clock loop thread).
    @Volatile var clockMs: Long = 0; private set
    @Volatile var clockRunning: Boolean = false; private set
    @Volatile var musicPlaying: Boolean = false; private set
    @Volatile var syncErrMs: Long = 0; private set     // audio − free-running clock, last correction

    val anyLive get() = run != null || boxes.any { it.token != null || (it.board.live && it.board.owner == 2) }
    val boxesOnLora get() = boxes.filter { it.online && it.via == Via.LORA }
    /** Linked boxes that said they have no LoRa radio (DevKit boards, or a radio that failed). */
    val boxesWithoutLora get() = boxes.filter { it.online && it.noLora }
    /** Show the LoRa options at all: only when the PyroLink has a working LoRa radio. */
    val loraUsable get() = connected && loraAvailable

    /**
     * Picks the radio setting. Only while nothing is armed: changing radios under an
     * armed box could drop it. [initial] = restoring the saved setting at start-up.
     */
    fun setLoraMode(m: LoraMode, initial: Boolean = false): Boolean {
        if (!initial && anyLive) { say("Disarm everything before changing the radio setting"); return false }
        loraMode = m
        transport?.write("LORA ${m.wire}")
        if (!initial) log("LoRa backup: ${m.label}")
        return true
    }
    val connected get() = link == LinkStatus.ONLINE
    fun box(no: Int) = boxes.firstOrNull { it.no == no && it.online }

    // ---------------------------------------------------------------- plumbing
    private var transport: Transport? = null
    private val nextId = AtomicLong(1)
    private val acks = ConcurrentHashMap<Long, CompletableDeferred<Boolean>>()
    private val pendingLoad = HashMap<Int, CompletableDeferred<JSONObject>>()
    private var lastLinkReport = 0L
    private var heartbeatJob: Job? = null
    private var clockJob: Job? = null
    private var ctx: SyncCtx? = null
    @Volatile private var musicStopRequested = false

    init {
        refreshPorts()
        // freshness + link watchdog
        scope.launch {
            while (isActive) {
                delay(250)
                if (link == LinkStatus.ONLINE && System.currentTimeMillis() - lastLinkReport > 2000) {
                    link = LinkStatus.SILENT
                    linkLost("PyroLink stopped answering")
                }
                // recompose freshness-dependent views
                if (boxes.any { it.online && !it.fresh() && it.statusAt > 0 }) boxes = boxes.toList()
                syncSelection()
            }
        }
        // Like the phone: while any box sits ARMED (not in a countdown/show), siren + "Channels armed" every ~4.5 s.
        scope.launch {
            while (isActive) {
                delay(4500)
                if (stillArmedIdle()) {
                    voice.siren()
                    delay(1000)
                    if (stillArmedIdle()) voice.say("Channels armed", interrupt = false)
                }
            }
        }
    }

    // ---------------------------------------------------------------- box screens (firmware 4.6+)
    private val selSent = HashMap<Int, Pair<Long, Long>>()     // box -> (mask, sent at)

    /** Shows the channels picked in the firing overlay on each box's own screen (display only). */
    private fun syncSelection() {
        if (!connected) { selSent.clear(); return }
        val now = System.currentTimeMillis()
        for (b in boxes.filter { it.online && com.gus.pyroigniter.desktop.firmware.Release.compare(it.release, "4.6.0") >= 0 }) {
            val mask = fireTargets.filter { it.first == b.no }.fold(0L) { m, (_, ch) -> m or (1L shl (ch - 1)) }
            val last = selSent[b.no]
            if (last?.first == mask && (mask == 0L || now - last.second < 60_000)) continue
            if (last == null && mask == 0L) { selSent[b.no] = 0L to now; continue }
            selSent[b.no] = mask to now
            scope.launch { send(b.no, "SEL $mask") }
        }
    }

    private fun stillArmedIdle() = run == null && !firing && boxes.any { it.online && it.token != null }

    fun refreshPorts() { ports = LinkPort.list(); if (portPath == null) portPath = ports.firstOrNull { it.looksLikeEsp32 }?.path }

    fun connect(path: String? = portPath) {
        if (path == null) { say("Pick the PyroLink's serial port first"); return }
        disconnect()
        link = LinkStatus.CONNECTING
        portPath = path
        try {
            var self: Transport? = null
            val t = object : Transport {
                // The close callback belongs to this port only: when a dry run replaces it, the old
                // port's late "closed" must not tear down the pretend link that took its place.
                val p = LinkPort.open(path, ::onLineFromThread) { why -> scope.launch { onTransportClosed(self, why) } }
                override fun write(line: String) = p.write(line)
                override fun close() = p.close()
            }
            self = t
            transport = Recorded(t)
            simulated = false
            afterOpen("PyroLink on $path")
        } catch (e: Exception) {
            link = LinkStatus.OFF
            say(e.message ?: "Couldn't open $path")
        }
    }

    /** Dry run: a simulated PyroLink with [n] boxes. Nothing real is touched. */
    fun connectSimulator(n: Int = 2) {
        disconnect()
        log = emptyList(); traffic.clear()                         // a dry run starts with a clean log (and ends with one)
        simOutOfRange = emptySet()
        simNoMatches = emptySet()
        simStayClosed = emptySet()
        link = LinkStatus.CONNECTING
        transport = Recorded(SimLink(n, ::onLineFromThread))
        simulated = true
        afterOpen("🧪 DRY RUN: simulated PyroLink with $n box(es). Nothing real is connected.")
    }

    private fun afterOpen(msg: String) {
        lastLinkReport = System.currentTimeMillis()
        log(msg)
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch(Dispatchers.IO) {
            while (isActive) { transport?.write("PING"); delay(500) }
        }
        scope.launch(Dispatchers.IO) { delay(300); transport?.write("INFO"); transport?.write("LORA ${loraMode.wire}") }
    }

    fun disconnect() {
        val t = transport
        if (t == null) {                           // nothing open, but never leave a dry run stuck on
            if (simulated) { markLinkDown("Dry run off"); endDryRun(); log = emptyList(); traffic.clear(); log("Dry run off: the log starts fresh") }
            return
        }
        val wasSim = simulated
        if (anyLive) { t.write("ABORT") }
        heartbeatJob?.cancel(); heartbeatJob = null
        transport = null
        t.close()
        markLinkDown(if (wasSim) "Dry run off" else "Disconnected")
        if (wasSim) { endDryRun(); log = emptyList(); traffic.clear(); log("Dry run off: the log starts fresh") }
    }

    /** Leaving a dry run: forget the pretend boxes and their settings, so nothing of it lingers. */
    private fun endDryRun() {
        simulated = false
        boxes = emptyList()
        simOutOfRange = emptySet(); simNoMatches = emptySet(); simStayClosed = emptySet()
        if (testMode) testMode = false
    }

    /** Settings / Fire tab: dry run on (2 pretend boxes) or off. */
    fun setDryRun(on: Boolean) {
        if (on == simulated) return
        if (on) {
            if (anyLive || run != null) { say("Disarm everything first"); return }
            connectSimulator(2)
        } else {
            // Ending a dry run always works: stop any pretend show and disarm the pretend boxes first.
            if (run != null || anyLive) abortAll("Dry run ended")
            disconnect()
        }
    }

    internal fun onTransportClosed(which: Transport?, why: String?) {
        if (transport == null || transport !== which) return
        transport = null
        heartbeatJob?.cancel()
        markLinkDown("PyroLink disconnected" + (why?.let { " ($it)" } ?: ""))
    }

    private fun markLinkDown(msg: String) {
        val wasLive = anyLive
        cancelFire()
        link = LinkStatus.OFF
        linkRelease = null; linkHw = null
        if (run != null) endRun("✋ ABORT: $msg", aborted = true, notifyBoxes = false)
        boxes = boxes.map { it.copy(online = false, token = null, busy = false) }
        acks.values.forEach { it.complete(false) }; acks.clear()
        pendingLoad.values.forEach { it.cancel() }; pendingLoad.clear()
        safetyOn = true
        testMode = false
        log(msg + if (wasLive) " — the boxes disarm on their own within 3 s" else "")
    }

    private fun linkLost(msg: String) {
        if (run != null) abortAll(msg)
        safetyOn = true
        log("⚠ $msg")
    }

    /** Every line to and from the PyroLink, for the Fire tab's raw log. */
    val traffic = Traffic()
    /** Milliseconds since the PyroLink's last report (0 = none yet). */
    val linkReportAgeMs get() = if (lastLinkReport == 0L) 0L else System.currentTimeMillis() - lastLinkReport
    private inner class Recorded(val inner: Transport) : Transport {
        override fun write(line: String): Boolean { traffic.add(true, line); return inner.write(line) }
        override fun close() = inner.close()
    }

    /** Firmware relay replies ({"t":"ota"}) go straight here, off the UI thread (FirmwareUpdater). */
    @Volatile var otaListener: ((JSONObject) -> Unit)? = null

    /** One raw line to the PyroLink (firmware relay). False if there's no real link. */
    fun writeLink(line: String): Boolean = if (simulated) false else transport?.write(line) ?: false

    private fun onLineFromThread(line: String) {
        traffic.add(false, line)
        if (line.startsWith("{\"t\":\"ota\"")) {
            runCatching { JSONObject(line) }.getOrNull()?.let { j -> otaListener?.invoke(j) }
            return
        }
        // Acks are completed straight away (a suspended sender may be waiting on them).
        if (line.startsWith("{\"t\":\"ack\"")) {
            runCatching { JSONObject(line) }.getOrNull()?.let { j ->
                acks.remove(j.optLong("id"))?.complete(j.optInt("ok") == 1)
            }
            return
        }
        scope.launch { onLine(line) }
    }

    /** Relays one v3 command to box [no]. True once the box has acknowledged it over the air. */
    suspend fun send(no: Int, cmd: String): Boolean {
        val t = transport ?: return false
        val id = nextId.getAndIncrement()
        val d = CompletableDeferred<Boolean>().also { acks[id] = it }
        val sentNs = System.nanoTime()
        if (!t.write("@$no:$id $cmd")) { acks.remove(id); return false }
        val ok = withTimeoutOrNull(2500) { d.await() }
        val ms = (System.nanoTime() - sentNs) / 1_000_000
        traffic.note(no, if (ok == null) "✗ no ack for #$id ($cmd) after $ms ms" else "ack #$id ${if (ok) "ok" else "REFUSED"} · $ms ms · $cmd")
        return ok ?: run { acks.remove(id); false }
    }

    // ---------------------------------------------------------------- incoming
    private fun onLine(line: String) {
        if (line.startsWith("@")) {
            val sp = line.indexOf(' ')
            val no = line.substring(1, if (sp < 0) line.length else sp).toIntOrNull() ?: return
            val j = runCatching { JSONObject(line.substring(sp + 1)) }.getOrNull() ?: return
            onBoxMessage(no, j)
            return
        }
        val j = runCatching { JSONObject(line) }.getOrNull() ?: return
        when (j.optString("t")) {
            "link" -> onLinkReport(j)
            "evt" -> when (j.optString("evt")) {
                "box_lost" -> {
                    val no = j.optInt("b")
                    log("Box $no lost its 2.4 GHz link")
                    boxes = boxes.map { if (it.no == no) it.copy(online = false, token = null) else it }
                    if (inRun(no)) abortAll("Box $no lost its link")
                }
                "box_join" -> log("Box ${j.optInt("b")} linked")
                "box_conflict" -> {
                    val no = j.optInt("b")
                    if (no !in conflict) { conflict = conflict + no; say("Two boxes are set to number $no — renumber one and re-flash it") }
                }
                "abort_button" -> { log("✋ ABORT button on the PyroLink pressed"); if (run != null) endRun("✋ Stopped from the PyroLink button", aborted = true, notifyBoxes = false); safetyOn = true }
                "abort_host" -> {}
                "link_boot" -> log("PyroLink started")
                "path" -> {
                    val no = j.optInt("b")
                    val lora = j.optString("via") == "lora"
                    updateBox(no) { it.copy(via = if (lora) Via.LORA else Via.ESPNOW) }
                    when {
                        lora && j.optString("why") == "mode" -> log("Box $no on LoRa")
                        lora -> say("⚠ Box $no: " + when (j.optString("why")) {
                            "weak" -> "ESP-NOW signal weak"
                            "unreachable" -> "not reachable on ESP-NOW"
                            else -> "ESP-NOW signal lost"
                        } + " — switched to LoRa backup")
                        j.optString("why") == "mode" -> log("Box $no on ESP-NOW")
                        else -> log("✓ Box $no back on ESP-NOW")
                    }
                }
                "lora_mode" -> {}
                "lora_failed" -> say("The PyroLink's LoRa radio didn't start — LoRa backup unavailable")
                "radio_failed" -> say("PyroLink radio failed to start — unplug it and plug it back in")
            }
        }
    }

    private fun onLinkReport(j: JSONObject) {
        lastLinkReport = System.currentTimeMillis()
        if (link != LinkStatus.ONLINE) {
            link = LinkStatus.ONLINE; log("PyroLink online (Wi-Fi channel ${j.optInt("wch")})")
            if (panelTab == PanelTab.CONNECT) panelTab = PanelTab.FIRE
        }
        linkFw = j.optInt("fw"); wifiChannel = j.optInt("wch")
        linkRelease = j.optString("ver").ifEmpty { null }; linkHw = j.optString("hw").ifEmpty { null }
        loraAvailable = j.optInt("lok") == 1
        val arr = j.optJSONArray("boxes")
        val seen = HashMap<Int, JSONObject>()
        if (arr != null) for (i in 0 until arr.length()) arr.getJSONObject(i).let { seen[it.optInt("b")] = it }
        val kept = boxes.map { b ->
            val s = seen[b.no]
            if (s != null) b.linkFields(s) else b.copy(online = false, token = null)
        }
        val added = seen.keys.filter { no -> boxes.none { it.no == no } }.map { no -> BoxState(no).linkFields(seen[no]!!) }
        boxes = (kept + added).sortedBy { it.no }
        conflict = conflict.filter { it in seen }.toSet()
    }

    private fun BoxState.linkFields(s: JSONObject) = copy(
        online = true, rssi = s.optInt("rssi"), via = if (s.optString("via") == "lora") Via.LORA else Via.ESPNOW,
        netRssi = s.optInt("nr"), loraRssi = s.optInt("lr"), loraSnr = s.optInt("ls"),
        loraCap = if (s.has("lc")) s.optInt("lc", -1) else loraCap)

    private fun updateBox(no: Int, f: (BoxState) -> BoxState) { boxes = boxes.map { if (it.no == no) f(it) else it } }

    private fun onBoxMessage(no: Int, j: JSONObject) {
        if (boxes.none { it.no == no }) boxes = (boxes + BoxState(no)).sortedBy { it.no }
        val tag = "Box $no"
        when (j.optString("t")) {
            "status" -> {
                val now = System.currentTimeMillis()
                val b = BoardStatus(
                    state = j.optString("state", "UNKNOWN"), keyIn = j.optInt("key") == 1,
                    batteryV = j.optDouble("vbat", 0.0).toFloat(), channels = j.optInt("ch", 0),
                    contMask = j.optLong("cont", 0), showLoaded = j.optInt("loaded") == 1,
                    showCount = j.optInt("showN"), showDurMs = j.optLong("showDur"), showMs = j.optLong("showMs"),
                    nextCue = j.optInt("next"), armLeftMs = j.optLong("armLeftMs", 0), queued = j.optInt("q", 0),
                    fw = j.optInt("fw", 0), syncErrMs = j.optLong("sy", 0), owner = j.optInt("own", 0),
                    testMode = j.optInt("tm") == 1, checking = j.optInt("ck") == 1,
                    packV = if (j.has("bat")) j.optDouble("bat", -1.0).toFloat() else -1f,
                )
                val drift = if (clockRunning && b.showActive) b.showMs - clockMs else null
                updateBox(no) {
                    it.copy(board = b, statusAt = now, online = true, driftMs = drift,
                            token = if (b.live && b.owner != 1) it.token else null,
                            signature = if (b.showLoaded) it.signature else null)
                }
                // No-match test: continuity anywhere means something is connected. Stop the test everywhere.
                if (testMode && b.testMode && b.contMask != 0L) matchDetected(no, b.contMask)
                if (drift != null && abs(drift) > 250 && run?.boxes?.contains(no) == true && b.state == "SHOW")
                    log("⚠ $tag is ${drift} ms off the music clock")
                logContinuity(no, b, now)
            }
            "info" -> {
                updateBox(no) {
                    it.copy(loraCap = j.optInt("lora", it.loraCap), hw = j.optString("hw").ifEmpty { it.hw },
                            release = j.optString("ver").ifEmpty { it.release },
                            batPct = if (j.has("bp")) j.optInt("bp", -1) else it.batPct,
                            batType = j.optString("bt").ifEmpty { it.batType },
                            batSense = if (j.has("bs")) j.optInt("bs") == 1 else it.batSense,
                            ota = if (j.has("ota")) j.optInt("ota") == 1 else it.ota)
                }
                box(no)?.let { b ->
                    if (b.batteryLow && no !in lowBatWarned) { lowBatWarned += no; say("⚠ Box $no battery low: %.1f V (%d %%)".format(b.batteryV ?: 0f, b.batPct)) }
                    if (b.batPct >= LOW_BAT_RESET_PCT) lowBatWarned -= no
                }
                // Backup for missed fire_check events: the masks of confirmed / still-closed channels.
                val pfo = j.optLong("pfo"); val pfs = j.optLong("pfs")
                box(no)?.checks?.filterValues { it == FireCheck.PENDING }?.keys?.forEach { ch ->
                    val bit = 1L shl (ch - 1)
                    if (pfo and bit != 0L) onFireCheck(no, ch, "open") else if (pfs and bit != 0L) onFireCheck(no, ch, "closed")
                }
            }
            "evt" -> when (val evt = j.optString("evt")) {
                "armed" -> { updateBox(no) { it.copy(token = j.optString("token").ifEmpty { null }, board = it.board.copy(state = "ARMED", owner = 2), fired = emptySet(), checks = emptyMap()) }; log("$tag ARMED")
                             voice.say("$tag armed.", interrupt = false); voice.siren() }
                "fire_check" -> onFireCheck(no, j.optInt("ch"), j.optString("res"))
                "fired" -> { val ch = j.optInt("ch"); updateBox(no) { it.copy(fired = it.fired + ch) }; expectFireCheck(no, ch)
                             log("🔥 $tag fired ch $ch" + if (j.optInt("q") == 1) " (fuse guard waited ${j.optLong("waitMs")} ms)" else "") }
                "show_cleared" -> {}
                "ota_begin" -> log("⬆ $tag: receiving new firmware")
                "ota_done" -> log("⬆ $tag: new firmware checked, restarting")
                "ota_stopped" -> log("⚠ $tag: firmware update stopped (${j.optString("why")}) — it keeps its old firmware")
                "ota_confirmed" -> log("✓ $tag: new firmware ${j.optString("ver")} confirmed")
                "show_loaded" -> pendingLoad[no]?.complete(j)
                "countdown" -> log("$tag countdown ${j.optLong("cdMs") / 1000} s")
                "show_started" -> log("$tag T=0")
                "cue" -> {
                    val ch = j.optInt("ch")
                    // Over LoRa the box reports fired channels, not their planned times: take those from the plan.
                    val planned = j.optLong("ms", -1).takeIf { it >= 0 }
                        ?: runPlan?.cues?.firstOrNull { it.box == no && it.channel == ch }?.actualMs ?: j.optLong("at")
                    val hit = CueHit(no, ch, planned, j.optLong("at"), j.optInt("q") == 1)
                    cueHits = cueHits + hit
                    updateBox(no) { it.copy(fired = it.fired + hit.channel) }
                    expectFireCheck(no, ch)
                    log("🔥 $tag ch ${hit.channel} @ %.2f s (%+d ms)%s".format(hit.actualMs / 1000.0, hit.actualMs - hit.plannedMs, if (hit.queued) " fuse guard" else ""))
                }
                "show_complete" -> {
                    log("✓ $tag finished")
                    val r = run
                    if (r != null && no in r.boxes) {
                        val nr = r.copy(done = r.done + no)
                        if (nr.finished) finishRun(nr) else run = nr
                    }
                }
                "show_aborted" -> { val reason = j.optString("reason"); log("✋ $tag stopped: $reason"); if (inRun(no)) abortAll("$tag stopped ($reason)") }
                "disarmed" -> {
                    val reason = j.optString("reason")
                    updateBox(no) { it.copy(token = null, board = it.board.copy(state = "SAFE", owner = 0)) }
                    if (reason != "show_complete") { log("$tag disarmed: $reason"); voice.say("$tag disarmed.", interrupt = false) }
                    dropTargets(no)
                    if (reason != "show_complete" && inRun(no)) abortAll("$tag disarmed ($reason)")
                }
                "rejected" -> {
                    val missing = j.optString("missing")
                    if (j.optString("reason") == "match_detected") { matchDetected(no, j.optLong("mask")); return }
                    val msg = if (missing.isNotEmpty()) {
                        val m = missing.toLongOrNull() ?: 0
                        "$tag: no continuity on ch ${(1..32).filter { (m shr (it - 1)) and 1L == 1L }.joinToString(", ")}"
                    } else when (val r = j.optString("reason")) {
                        "other_controller" -> "$tag is being controlled from the phone"
                        "checking" -> "$tag is still running its key-on channel check"
                        "test_mode" -> "$tag is in no-match test mode (desktop only)"
                        else -> "$tag refused: $r"
                    }
                    say(msg)
                    pendingLoad[no]?.completeExceptionally(IllegalStateException(msg))
                    if (inRun(no)) abortAll(msg)
                }
                "boot" -> log("$tag rebooted")
                "cont_check" -> {
                    val m = j.optLong("mask"); val n = j.optInt("ch", 8)
                    val ok = (1..n).filter { (m shr (it - 1)) and 1L == 1L }
                    log("$tag key-on check: " + (if (ok.isEmpty()) "no channel has continuity" else "continuity on ch ${ok.joinToString(", ")}") +
                        (if (ok.size < n) " · open: ${(1..n).filterNot { it in ok }.joinToString(", ")}" else ""))
                }
                "test_mode" -> {
                    val on = j.optInt("on") == 1
                    updateBox(no) { it.copy(board = it.board.copy(testMode = on)) }
                    log("$tag no-match test mode ${if (on) "ON" else "off (${j.optString("why")})"}")
                }
                "match_detected" -> matchDetected(no, j.optLong("mask"))
                else -> log("$tag event: $evt")
            }
        }
    }

    private fun inRun(no: Int): Boolean { val r = run ?: return false; return no in r.boxes && no !in r.done && no !in r.failed }

    /** Every box of the run is done or was stopped by the post-fire rule. */
    private fun finishRun(r: Run) {
        if (r.failed.isEmpty()) endRun("✓ ${r.title} complete", aborted = false, notifyBoxes = false)
        else endRun("⚠ ${r.title} finished — ${r.failed.sorted().joinToString { "Box $it" }} stopped by the post-fire check",
                    aborted = false, notifyBoxes = false)
    }

    // ---------------------------------------------------------------- post-fire check
    private val lowBatWarned = HashSet<Int>()
    private val LOW_BAT_RESET_PCT = 25
    private val lastContText = HashMap<Int, String>()
    private val lastContAt = HashMap<Int, Long>()

    /**
     * While a box is live for this app (armed / countdown / show, real firing only), log its
     * continuity every [CONT_LOG_MS] and whenever it changes. Unchanged lines stack (×N).
     */
    private fun logContinuity(no: Int, b: BoardStatus, now: Long) {
        if (!b.live || b.owner != 2 || testMode || b.channels <= 0) { lastContText.remove(no); return }
        val bx = boxes.firstOrNull { it.no == no } ?: return
        val unfired = (1..b.channels).filterNot { it in bx.fired }
        val ok = unfired.filter { b.cont(it) }; val open = unfired.filterNot { b.cont(it) }
        val text = "Box $no continuity: " + (if (ok.isEmpty()) "none" else "✓ ${ok.joinToString(",")}") +
            (if (open.isNotEmpty()) " · open ${open.joinToString(",")}" else "") +
            (if (bx.fired.isNotEmpty()) " · fired ${bx.fired.sorted().joinToString(",")}" else "")
        if (text != lastContText[no] || now - (lastContAt[no] ?: 0) >= CONT_LOG_MS) {
            lastContText[no] = text; lastContAt[no] = now
            log(text, key = "cont:$no")
        }
    }

    private fun expectFireCheck(no: Int, ch: Int) {
        if (testMode || box(no)?.board?.testMode == true) return   // nothing connected: nothing to confirm
        updateBox(no) { it.copy(checks = it.checks + (ch to FireCheck.PENDING)) }
        scope.launch {
            delay(FIRE_CHECK_TIMEOUT_MS)
            if (boxes.firstOrNull { it.no == no }?.checks?.get(ch) == FireCheck.PENDING) onFireCheck(no, ch, "timeout")
        }
    }

    private fun onFireCheck(no: Int, ch: Int, res: String) {
        val b = boxes.firstOrNull { it.no == no } ?: return
        if (b.checks[ch] != FireCheck.PENDING) return             // already decided (or not ours)
        val tag = "Box $no ch $ch"
        val result = when (res) {
            "open" -> FireCheck.CONFIRMED
            "closed" -> FireCheck.CLOSED
            else -> FireCheck.UNKNOWN
        }
        updateBox(no) { it.copy(checks = it.checks + (ch to result)) }
        when (result) {
            FireCheck.CONFIRMED -> log("✓ $tag fired — continuity lost: confirmed")
            FireCheck.CLOSED -> if (strictFireCheck) {
                say("✗ $tag FAILED the post-fire check: still shows continuity after firing")
                if (inRun(no)) failBoxInRun(no)
            } else log("⚠ $tag fired — still shows continuity (not confirmed; MJG matches often stay closed after firing)")
            FireCheck.UNKNOWN -> log("⚠ $tag fired — no post-fire check " + when (res) {
                "timeout" -> if (b.release == null) "(box firmware older than 4.2)" else "(no report in time)"
                else -> "(arm key out, no reading)"
            })
            FireCheck.PENDING -> {}
        }
    }

    /** Strict rule failed on [no] during a show: stop THAT box, keep the rest of the show going. */
    private fun failBoxInRun(no: Int) {
        val r = run ?: return
        val nr = r.copy(failed = r.failed + no)
        run = nr
        log("✋ Box $no aborted by the post-fire check — the other boxes carry on")
        scope.launch { if (!send(no, "SHOW ABORT FIRECHK")) send(no, "SHOW ABORT") }
        if (nr.finished) finishRun(nr)
    }

    // ---------------------------------------------------------------- safety + manual
    fun setSafety(on: Boolean) {
        if (!on && !connected) { say("Connect the PyroLink first"); return }
        val was = safetyOn
        safetyOn = on
        log(if (on) "Safety ON" else "Safety OFF")
        if (on != was) voice.say(if (on) "Safety on." else "Safety off.")
        if (on) { cancelFire(); disarmAll() }
    }

    fun arm(no: Int) {
        val b = box(no) ?: return
        if (!b.canArm(safetyOn, uploading, testMode)) { say("${b.label} isn't ready to arm"); return }
        command(no, "ARM")
    }

    fun disarm(no: Int) {
        val b = boxes.firstOrNull { it.no == no } ?: return
        if (b.board.showActive) command(no, "SHOW ABORT", force = true)
        command(no, "DISARM", force = true)
    }

    fun disarmAll() {
        if (run != null) { abortAll("Safety on"); return }
        boxes.filter { it.online && (it.token != null || (it.board.live && it.board.owner == 2)) }.forEach { disarm(it.no) }
    }

    fun fire(no: Int, ch: Int) {
        val b = box(no) ?: return
        if (!b.canFire(ch, safetyOn, testMode)) { say("${b.label} ch $ch not ready"); return }
        command(no, "FIRE ${b.token} $ch")
    }

    /** A channel was picked in the selector: open the firing overlay with it. */
    fun selectToFire(no: Int, ch: Int) {
        if (firing) return
        val b = box(no) ?: return
        if (!b.canFire(ch, safetyOn, testMode)) { say(if (b.token == null) "Arm ${b.label} first" else "${b.label} ch $ch not ready"); return }
        if (no to ch in fireTargets) return
        fireTargets = (fireTargets + (no to ch)).sortedWith(compareBy({ it.first }, { it.second }))
        voice.say("${b.label}, channel $ch armed.")
    }

    /** Overlay chip: add or remove one more channel. */
    fun toggleTarget(no: Int, ch: Int) {
        if (firing) return
        if (no to ch in fireTargets) fireTargets = fireTargets - (no to ch) else selectToFire(no, ch)
    }

    /** Cancel button (or ABORT / safety): close the overlay; during the buzzer, nothing is sent. */
    fun cancelFire() {
        fireJob?.cancel(); fireJob = null
        if (firing) { voice.stopTones(); log("Fire cancelled before it was sent") }
        firing = false
        fireTargets = emptyList()
    }

    private fun dropTargets(no: Int) {
        if (fireTargets.none { it.first == no }) return
        if (firing) return                       // the send loop re-checks every channel itself
        fireTargets = fireTargets.filter { it.first != no }
    }

    /** Why the typed FIRE can't go out, or null. */
    fun fireTargetsBlocker(): String? {
        if (fireTargets.isEmpty()) return "Pick a channel"
        val bad = fireTargets.filter { (no, ch) -> box(no)?.canFire(ch, safetyOn, testMode) != true }
        return if (bad.isEmpty()) null else "Not ready: " + bad.joinToString { (no, ch) -> "Box $no ch $ch" }
    }

    /**
     * FIRE was typed and Enter pressed: the buzzer sounds for [buzzMs], then the fire
     * commands go out. Every channel is checked again after the buzzer, so an ABORT, safety
     * or disarm during it means nothing is sent.
     */
    fun fireConfirmed(buzzMs: Long = FIRE_BUZZ_MS) {
        if (firing) return
        fireTargetsBlocker()?.let { say(it); return }
        val targets = fireTargets
        firing = true
        log("FIRE typed: " + targets.joinToString { (no, ch) -> "Box $no ch $ch" })
        fireJob = scope.launch {
            voice.buzz(buzzMs)
            for ((no, ch) in targets) {
                if (!firing) break
                val b = box(no)
                if (b == null || !b.canFire(ch, safetyOn, testMode)) { say("Box $no ch $ch not fired: no longer ready"); continue }
                if (!send(no, "FIRE ${b.token} $ch")) say("${b.label} ch $ch: fire command not delivered")
            }
            firing = false
            fireJob = null
            fireTargets = emptyList()
        }
    }

    private fun command(no: Int, cmd: String, force: Boolean = false) {
        val b = boxes.firstOrNull { it.no == no } ?: return
        if (b.busy && !force) return
        updateBox(no) { it.copy(busy = true) }
        scope.launch {
            val ok = send(no, cmd)
            updateBox(no) { it.copy(busy = false) }
            if (!ok) say("${b.label}: '${cmd.substringBefore(' ')}' not delivered")
        }
    }

    // ---------------------------------------------------------------- upload
    fun uploadBlocker(plan: Plan): String? {
        if (!connected) return "Connect the PyroLink"
        if (plan.hasErrors || plan.cues.isEmpty()) return "Fix the plan errors first"
        if (run != null) return "A show is running"
        if (conflict.isNotEmpty()) return "Two boxes share number ${conflict.first()}"
        for (no in plan.boxesUsed) {
            val b = box(no) ?: return "Box $no not linked"
            if (!b.fresh()) return "${b.label} status is stale"
            if (b.board.state != "SAFE") return "${b.label} must be SAFE to upload"
            if (plan.cuesFor(no).any { it.channel > b.board.channels }) return "${b.label} has only ${b.board.channels} channels"
        }
        return null
    }

    fun uploadShow(plan: Plan) {
        uploadBlocker(plan)?.let { say(it); return }
        uploading = true
        scope.launch {
            var allOk = true
            for (no in plan.boxesUsed) {
                updateBox(no) { it.copy(signature = null) }
                val wait = CompletableDeferred<JSONObject>().also { pendingLoad[no] = it }
                var ok = true
                for (line in plan.uploadScript(no)) if (!send(no, line)) { ok = false; break }
                val loaded = if (ok) withTimeoutOrNull(5000) { runCatching { wait.await() }.getOrNull() } else null
                pendingLoad.remove(no)
                val cues = plan.cuesFor(no)
                val crcOk = loaded == null || !loaded.has("crc") || loaded.optLong("crc") == ShowSync.crc(plan, no)
                if (loaded?.optInt("n") == cues.size && loaded.optLong("durMs") == cues.maxOf { it.boardMs } && crcOk) {
                    updateBox(no) { it.copy(signature = plan.signature(no)) }
                    log("Box $no: ${cues.size} cues uploaded & verified")
                } else {
                    allOk = false
                    log("⚠ Box $no: upload failed" + if (!crcOk) " (checksum mismatch)" else "")
                    break
                }
            }
            uploading = false
            say(if (allOk) "Show loaded on ${plan.boxesUsed.size} box(es) ✓" else "Upload failed — try again")
        }
    }

    fun armShowBoxes(plan: Plan) {
        if (safetyOn) { say("Turn safety OFF to arm"); return }
        plan.boxesUsed.mapNotNull { box(it) }.filter { it.board.state == "SAFE" }.forEach { b ->
            if (b.canArm(safetyOn, uploading, testMode)) command(b.no, "ARM") else say("${b.label} isn't ready to arm")
        }
    }

    /** Why the show can't start yet, or null if every box is ready. */
    fun startBlocker(plan: Plan): String? {
        if (!connected) return "Connect the PyroLink"
        if (run != null) return "A show is running"
        if (safetyOn) return "Safety is on"
        if (plan.cues.isEmpty()) return "Nothing to fire"
        if (conflict.isNotEmpty()) return "Two boxes share number ${conflict.first()}"
        for (no in plan.boxesUsed) {
            val b = box(no) ?: return "Box $no not linked"
            if (b.signature != plan.signature(no)) return "Upload the show to ${b.label}"
            if (!b.fresh()) return "${b.label} status is stale"
            if (!b.armed || b.token == null) return "Arm ${b.label}"
            if (testMode) {
                if (!b.board.testMode) return "${b.label} isn't in no-match test mode"
                if (b.board.contMask != 0L) return "${b.label}: something is connected — test refused"
            } else {
                val open = plan.cuesFor(no).map { it.channel }.filterNot { b.board.cont(it) }
                if (open.isNotEmpty()) return "${b.label}: no continuity on ch ${open.joinToString(", ")}"
            }
        }
        return null
    }

    // ---------------------------------------------------------------- no-match test mode
    /**
     * Why no-match test mode can't start, or null. Every linked box joins the test, and
     * every one of them must read OPEN on every channel (key in, so the reading means something).
     */
    fun testModeBlocker(): String? {
        if (!connected) return "Connect the PyroLink"
        if (run != null || anyLive) return "Disarm everything first"
        val online = boxes.filter { it.online }
        if (online.isEmpty()) return "No boxes linked"
        for (b in online) {
            if (!b.fresh()) return "${b.label} status is stale"
            if (b.board.live && b.board.phoneOwns) return "${b.label} is being used by the phone"
            if (!b.board.keyIn) return "${b.label}: put the arm key in (the box can only prove nothing is connected with the key in)"
            if (b.board.checking) return "${b.label} is still running its key-on check"
            if (b.board.contMask != 0L) {
                val chs = (1..16).filter { (b.board.contMask shr (it - 1)) and 1L == 1L }
                return "${b.label} shows continuity on ch ${chs.joinToString(", ")} — disconnect every match first"
            }
        }
        return null
    }

    /** Call only after the user has gone through the confirmation dialog. */
    fun startTestMode() {
        testModeBlocker()?.let { say(it); return }
        testMode = true
        log("🧪 No-match test mode ON — outputs will be energized with nothing connected")
        boxes.filter { it.online }.forEach { b -> command(b.no, "TESTMODE 1", force = true) }
    }

    fun endTestMode(reason: String = "ended") {
        if (run != null) abortAll("Test ended")
        else boxes.filter { it.online && (it.token != null || it.board.live) }.forEach { disarm(it.no) }
        testMode = false
        boxes.filter { it.online }.forEach { b -> scope.launch { send(b.no, "TESTMODE 0") } }
        log("🧪 No-match test mode off ($reason)")
    }

    /** A box is still in test mode but the app isn't (e.g. after an app restart): take it out. */
    fun clearBoxTestMode(no: Int) = command(no, "TESTMODE 0", force = true)

    /** A box saw continuity during the test: something may be connected. Stop everything. */
    private fun matchDetected(no: Int, mask: Long) {
        val chs = (1..16).filter { (mask shr (it - 1)) and 1L == 1L }
        say("⚠ Box $no shows continuity" + (if (chs.isNotEmpty()) " on ch ${chs.joinToString(", ")}" else "") +
            " — a match may be connected. No-match test stopped.")
        if (run != null) abortAll("Box $no: possible match connected")
        if (testMode) endTestMode("continuity detected on Box $no")
        safetyOn = true
    }

    // ---------------------------------------------------------------- the show
    /**
     * Starts the countdown on the PyroLink's master clock and on every box, then plays
     * [music] so its position lands on the planned show time, and keeps the master clock
     * locked to what the speakers play for the rest of the show.
     */
    fun startShow(plan: Plan, title: String, countdownS: Int, music: MusicTrack?, musicOffsetS: Double, latencyMs: Int) {
        startBlocker(plan)?.let { say(it); return }
        val t = transport ?: return
        val cdMs = countdownS.coerceIn(5, 600) * 1000L
        val r = Run(plan.boxesUsed.toSet(), cdMs, title, music != null)
        run = r
        runPlan = plan
        boxesOnLora.filter { it.no in r.boxes }.takeIf { it.isNotEmpty() }?.let { l ->
            log("⚠ ${l.joinToString { it.label }} on LoRa backup: timing checks are slower but cues still fire on each box's own clock")
        }
        cueHits = emptyList()
        lastResult = null
        ctx = SyncCtx(music, musicOffsetS, plan.offsetS, latencyMs)
        musicStopRequested = false
        log("▶ $title: ${r.boxes.size} box(es), ${cdMs / 1000} s countdown" + if (music != null) ", music ${music.file.name}" else ", no music")

        // 1) master clock first, so beacons are running when the boxes enter their countdown
        clockMs = -cdMs; clockRunning = true
        t.write("CLK ${-cdMs}")
        clockJob?.cancel()
        clockJob = scope.launch(Dispatchers.Default) { clockLoop(r, ctx!!) }
        // 2) every box, with whatever countdown is left
        scope.launch {
            for (no in plan.boxesUsed) {
                val b = box(no)
                val left = cdMs - (System.nanoTime() - r.startedNs) / 1_000_000
                if (run !== r) return@launch
                if (b?.token == null || left < 3000 || !send(no, "SHOW START ${b.token} $left")) {
                    abortAll("Couldn't start Box $no"); return@launch
                }
            }
        }
    }

    private suspend fun clockLoop(r: Run, c: SyncCtx) {
        val music = c.music
        var baseMs = -r.countdownMs.toDouble()
        var baseNs = r.startedNs
        var musicOn = false
        var musicEnded = false
        var settleUntil = 0L
        var lastSent = 0L
        music?.prepare()
        while (true) {
            val now = System.nanoTime()
            var m = baseMs + (now - baseNs) / 1e6
            if (music != null && !musicEnded && !musicStopRequested) {
                if (!musicOn) {
                    val song = ShowSync.songPosFromBoard(m, c.musicOffsetS, c.planOffsetS)
                    if (song >= 0 && song < music.durationS) {
                        // start a little ahead by the output delay, so what you hear is on time
                        musicOn = music.play(song + c.latencyMs / 1000.0)
                        if (!musicOn) musicEnded = true      // no audio device: run on the clock alone
                        settleUntil = now + 300_000_000L
                        musicPlaying = musicOn
                    } else if (song >= music.durationS) musicEnded = true
                } else {
                    val pos = music.positionS
                    if (pos == null) { musicOn = false; musicEnded = true; musicPlaying = false }
                    else if (now > settleUntil) {
                        // Follow the music: smooth small differences, snap big ones.
                        val a = ShowSync.boardMsFromSong(pos, c.musicOffsetS, c.planOffsetS, c.latencyMs)
                        val err = a - m
                        syncErrMs = err.toLong()
                        baseMs = if (abs(err) > 500) a else m + err * 0.1
                        baseNs = now
                        m = baseMs
                    }
                }
            }
            clockMs = m.toLong()
            if (run !== r) break
            if (now - lastSent >= 50_000_000L) { transport?.write("CLK ${m.toLong()}"); lastSent = now }
            delay(5)
        }
        clockRunning = false
        transport?.write("CLK STOP")
        if (musicStopRequested) { music?.stop(); musicPlaying = false }
    }

    /** Stops every box in the run (and every box at all, via the PyroLink). Always allowed. */
    fun abortAll(reason: String = "ABORT pressed") {
        cancelFire()
        transport?.write("ABORT")                 // PyroLink: SHOW ABORT + DISARM to every box, right now
        val targets = (run?.boxes.orEmpty() + boxes.filter { it.token != null || it.board.showActive }.map { it.no }).toSet()
        targets.forEach { no -> scope.launch { send(no, "SHOW ABORT"); send(no, "DISARM") } }
        if (run != null) endRun("✋ ABORT: $reason", aborted = true, notifyBoxes = false) else log("✋ ABORT: $reason")
        safetyOn = true
        say("Stopped: $reason")
    }

    private fun endRun(msg: String, aborted: Boolean, notifyBoxes: Boolean) {
        val r = run ?: return
        run = null
        if (aborted) { musicStopRequested = true; ctx?.music?.stop(); musicPlaying = false }
        safetyOn = true                           // like the phone: safety back on after every run
        lastResult = msg
        log(msg)
        if (notifyBoxes) r.boxes.forEach { no -> scope.launch { send(no, "SHOW ABORT") } }
    }

    /** Dry run only: pretend a box walked out of ESP-NOW range, to rehearse the LoRa failover. */
    var simOutOfRange by mutableStateOf<Set<Int>>(emptySet()); private set
    fun dryRunOutOfRange(no: Int, out: Boolean) {
        val t = (transport as? Recorded)?.inner as? SimLink ?: return
        t.setOutOfRange(no, out)
        simOutOfRange = if (out) simOutOfRange + no else simOutOfRange - no
    }

    /** Dry run only: connect/disconnect the pretend e-matches on a box. */
    var simNoMatches by mutableStateOf<Set<Int>>(emptySet()); private set
    fun dryRunMatches(no: Int, connected: Boolean) {
        val t = (transport as? Recorded)?.inner as? SimLink ?: return
        t.setMatches(no, connected)
        simNoMatches = if (connected) simNoMatches - no else simNoMatches + no
    }

    /** Dry run only: fired matches on a box keep continuity (to rehearse the post-fire rule). */
    var simStayClosed by mutableStateOf<Set<Int>>(emptySet()); private set
    fun dryRunStayClosed(no: Int, on: Boolean) {
        val t = (transport as? Recorded)?.inner as? SimLink ?: return
        t.setStayClosed(no, on)
        simStayClosed = if (on) simStayClosed + no else simStayClosed - no
    }

    fun stopMusic() { musicStopRequested = true; ctx?.music?.stop(); musicPlaying = false }

    /** Window closing: make everything safe first. */
    fun shutdown() {
        if (anyLive) abortAll("App closing")
        transport?.close(); transport = null
        voice.release()
    }

    // ---------------------------------------------------------------- helpers
    fun say(msg: String) { log(msg); toast = msg }

    /**
     * Newest first. A line equal to the newest one stacks onto it. A keyed line (periodic
     * continuity) stacks onto the newest entry with the same key if the text is unchanged,
     * even when other lines came in between (that entry moves back to the top), so polling
     * never floods the log: one line per box, with a ×N count.
     */
    private fun log(msg: String, key: String? = null) {
        val now = LocalTime.now().format(time)
        val l = log
        val idx = when {
            l.isNotEmpty() && l[0].text == msg -> 0
            key != null -> l.take(STACK_LOOKBACK).indexOfFirst { it.key == key }.takeIf { it >= 0 && l[it].text == msg } ?: -1
            else -> -1
        }
        log = if (idx >= 0) listOf(l[idx].copy(time = now, count = l[idx].count + 1)) + l.filterIndexed { i, _ -> i != idx }   // stack + move to top
              else (listOf(LogEntry(now, msg, key = key)) + l).take(300)
    }
    private val STACK_LOOKBACK = 25
}
