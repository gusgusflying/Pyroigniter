package com.gus.pyroigniter.desktop.firmware

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.gus.pyroigniter.desktop.fire.FireState
import com.gus.pyroigniter.desktop.fire.LinkPort
import com.gus.pyroigniter.desktop.fire.LinkStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Firmware updates from inside the app.
 *  - Watches the USB ports. A newly plugged-in ESP32 is identified (box or PyroLink, board,
 *    release) by listening to it, never while anything is armed.
 *  - Raises an alert when the app carries newer firmware than a plugged-in board, the
 *    connected PyroLink, or a box heard over the radio (that one has to be plugged in to update).
 *  - Update = compile the bundled sketch with this app's settings (PyroConfig.h) using
 *    arduino-cli, then upload it over USB, then listen again to confirm the new release.
 * Safeties: nothing may be armed or running; a box must have its arm key OUT; the
 * PyroLink this app is using is disconnected first; the user confirms every update.
 */
class FirmwareUpdater(private val fire: FireState, private val tools: Toolchain = Toolchain()) {
    private val scope = CoroutineScope(SupervisorJob() + FireState.Ui)

    var devices by mutableStateOf<List<UsbDevice>>(emptyList()); private set
    var toolchainReady by mutableStateOf<Boolean?>(null); private set     // null = not checked yet
    /** What's running right now ("Installing compiler", "Updating Box 3"…), null = idle. */
    var busy by mutableStateOf<String?>(null); private set
    /** Set while a show is being written into a box (the port must not be probed meanwhile). */
    @Volatile var portHeld: String? = null
    var output by mutableStateOf<List<String>>(emptyList()); private set
    var lastResult by mutableStateOf<String?>(null); private set
    /** Progress of the running job: fraction (null = can't tell), what it's doing, and a detail line. */
    var progress by mutableStateOf<Float?>(null); private set
    var phase by mutableStateOf(""); private set
    var detail by mutableStateOf(""); private set
    var startedAt by mutableStateOf(0L); private set
    /** Every line of the current job also goes to this file (whole log, not just what fits on screen). */
    val logFile get() = tools.logFile

    // settings (saved by AppState)
    var netKeyHex by mutableStateOf(BuildConfig.DEFAULT_KEY)
    var wifiChannel by mutableStateOf(6)
    /** Per box number: Bluetooth passkey and channel count used for its builds. */
    var boxPasskeys by mutableStateOf<Map<Int, Int>>(emptyMap())
    var boxChannels by mutableStateOf<Map<Int, Int>>(emptyMap())

    private val alerted = HashSet<String>()
    private var watching = false

    // ---------------------------------------------------------------- what needs updating
    fun needsUpdate(d: UsbDevice) = d.checked && d.kind != DevKind.UNKNOWN && Release.older(d.release, Bundle.releaseFor(d.kind))
    val linkNeedsUpdate get() = fire.connected && !fire.simulated && Release.older(fire.linkRelease, Bundle.link)
    /** Boxes heard over the radio that run older firmware (they must be plugged in by USB to update). */
    val radioBoxesNeedingUpdate get() = if (fire.simulated) emptyList() else {
        val now = System.currentTimeMillis()
        fire.boxes.filter { b ->
            b.online && b.statusAt > 0 && b.board.fw > 0 &&
                // no info line after 10 s = firmware older than 4.2 (it doesn't send one)
                (if (b.release != null) Release.older(b.release, Bundle.box) else now - firstSeen.getOrPut(b.no) { now } > 10_000)
        }
    }
    private val firstSeen = HashMap<Int, Long>()
    val updateCount get() = devices.count { needsUpdate(it) } + (if (linkNeedsUpdate && devices.none { it.inUse }) 1 else 0) +
        radioBoxesNeedingUpdate.count { b -> devices.none { it.kind == DevKind.BOX && it.boxNo == b.no } }

    // ---------------------------------------------------------------- USB watch
    fun start() {
        if (watching) return
        watching = true
        scope.launch(Dispatchers.IO) { val r = tools.ready(); withContext(FireState.Ui) { toolchainReady = r } }
        scope.launch {
            var tick = 0
            while (isActive) {
                scanPorts()
                if (tick++ % 5 == 0) radioAlerts()
                delay(2000)
            }
        }
    }

    private suspend fun scanPorts() {
        val ports = withContext(Dispatchers.IO) { LinkPort.list() }.filter { it.looksLikeEsp32 }
        val inUsePath = fire.portPath.takeIf { fire.link != LinkStatus.OFF && !fire.simulated }
        val known = devices.associateBy { it.path }
        var list = ports.map { p ->
            val old = known[p.path]
            when {
                p.path == inUsePath -> UsbDevice(p.path, p.label, DevKind.LINK, fire.linkRelease, Board.of(fire.linkHw), checked = fire.linkRelease != null || fire.connected, inUse = true)
                old != null && !old.inUse -> old
                else -> UsbDevice(p.path, p.label)
            }
        }
        devices = list
        // Probe new ones, one at a time. Never while anything is live (opening a port can reset a board).
        if (busy != null || portHeld != null || fire.anyLive || fire.run != null) return
        for (d in list.filter { !it.checked && !it.inUse }) {
            if (fire.anyLive || busy != null || portHeld != null) return
            val found = withContext(Dispatchers.IO) { Probe.identify(d.path, d.label) }
            list = devices.map { if (it.path == found.path) found else it }
            devices = list
            alertFor(found)
        }
        if (inUsePath != null) list.firstOrNull { it.inUse }?.let { alertFor(it) }
    }

    private fun alertFor(d: UsbDevice) {
        if (!needsUpdate(d)) return
        val key = "${d.path}:${d.kind}:${d.release}"
        if (!alerted.add(key)) return
        fire.say("⬆ New firmware ${Bundle.releaseFor(d.kind)} for ${d.name} on ${d.path} (it has ${d.release ?: "an older version"}) — open the Fire panel → Firmware to update")
    }

    private fun radioAlerts() {
        for (b in radioBoxesNeedingUpdate) {
            if (alerted.add("radio:${b.no}:${b.release}"))
                fire.say("⬆ ${b.label} runs firmware ${b.release ?: "older than 4.2"}; ${Bundle.box} is available — plug it in by USB to update")
        }
    }

    /** Forget what we know about a port and listen to it again. */
    fun recheck(path: String) { devices = devices.map { if (it.path == path && !it.inUse) it.copy(checked = false) else it } }

    // ---------------------------------------------------------------- settings
    fun configFor(d: UsbDevice, boxNo: Int? = d.boxNo) = BuildConfig(
        netKeyHex = netKeyHex, wifiChannel = wifiChannel, boxNo = boxNo ?: 1,
        passkey = boxPasskeys[boxNo ?: 1] ?: 482913, channels = d.channels ?: boxChannels[boxNo ?: 1] ?: 8)

    /** Why [d] can't be updated right now, or null. */
    fun blocker(d: UsbDevice, kind: DevKind, board: Board?): String? = when {
        busy != null -> "$busy…"
        fire.run != null -> "A show is running"
        fire.anyLive -> "Disarm everything first"
        kind == DevKind.UNKNOWN -> "Pick what this board is (box or PyroLink)"
        board == null -> "Pick the board type"
        kind == DevKind.BOX && d.keyIn == true -> "Take the arm key out of ${d.name} first"
        kind == DevKind.BOX && d.state != null && d.state != "SAFE" -> "${d.name} is ${d.state} — make it safe first"
        toolchainReady != true -> "Install the compiler first"
        else -> null
    }

    // ---------------------------------------------------------------- jobs
    fun installToolchain() {
        if (busy != null) return
        begin("Installing the compiler")
        scope.launch {
            val ok = try { withContext(Dispatchers.IO) { tools.install(::out, ::prog) } }
                     catch (e: Throwable) { out("✗ ${e.javaClass.simpleName}: ${e.message ?: ""}"); false }
            toolchainReady = runCatching { withContext(Dispatchers.IO) { tools.ready() } }.getOrDefault(false)
            busy = null
            lastResult = if (ok && toolchainReady == true) "✓ Compiler installed" else "✗ Compiler install failed — see the output (also saved to ${tools.logFile.path})"
            saveLog()
        }
    }

    /**
     * Compiles and uploads. The caller has shown the confirmation dialog. [kind]/[board] can
     * override what the probe found (old firmware doesn't say which board it is).
     */
    fun update(d: UsbDevice, kind: DevKind, board: Board, cfg: BuildConfig) {
        blocker(d, kind, board)?.let { fire.say(it); return }
        cfg.problems(kind).firstOrNull()?.let { fire.say(it); return }
        if (d.inUse) fire.disconnect()                           // free the port (nothing is live: checked above)
        if (kind == DevKind.BOX) {
            boxPasskeys = boxPasskeys + (cfg.boxNo to cfg.passkey)
            boxChannels = boxChannels + (cfg.boxNo to cfg.channels)
        }
        val what = if (kind == DevKind.BOX) "Box ${cfg.boxNo}" else "PyroLink"
        begin("Updating $what")
        scope.launch {
            val ok = try { withContext(Dispatchers.IO) { build(d.path, kind, board, cfg) } }
                     catch (e: Throwable) { out("✗ ${e.javaClass.simpleName}: ${e.message ?: ""}"); false }
            // confirm by listening to it again
            var confirmed: UsbDevice? = null
            if (ok) {
                out("Checking the new firmware…")
                prog(0.97f, "Step 3/3 · Checking the new firmware", "listening to the board")
                delay(2500)
                confirmed = withContext(Dispatchers.IO) { Probe.identify(d.path, d.label) }
                devices = devices.map { if (it.path == d.path) confirmed.copy(inUse = false) else it }
            }
            busy = null
            if (ok) prog(1f, "Done", "")
            val want = Bundle.releaseFor(kind)
            lastResult = when {
                !ok -> "✗ $what update failed — see the output. The board still has its old firmware (or none: run the update again)."
                confirmed?.release == want -> "✓ $what updated to $want"
                else -> "⚠ Uploaded, but $what didn't report $want yet (reported ${confirmed?.release ?: "nothing"}). Unplug it and plug it back in."
            }
            fire.say(lastResult!!)
            saveLog()
        }
    }

    private fun build(port: String, kind: DevKind, board: Board, cfg: BuildConfig): Boolean {
        val tmp = Toolchain.tempDir()
        try {
            val sketch = Bundle.extract(kind, tmp)
            File(sketch, "PyroConfig.h").writeText(cfg.header(kind))
            val outDir = File(tmp, "build").apply { mkdirs() }
            val fqbn = board.fqbn(kind)
            out("Compiling ${sketch.name} ${Bundle.releaseFor(kind)} for ${board.label}" +
                (if (kind == DevKind.BOX) " as Box ${cfg.boxNo}, ${cfg.channels} channels" else "") + "…")
            if (!tools.compile(sketch, fqbn, outDir, ::out) { f, ph, d -> prog(f?.let { 0.02f + it * 0.58f }, "Step 1/3 · $ph", d) }) {
                out("✗ Compile failed (the lines above show why)"); return false
            }
            out("Uploading to $port… (don't unplug it)")
            if (!tools.upload(port, fqbn, outDir, ::out) { f, ph, d -> prog(f?.let { 0.60f + it * 0.35f }, "Step 2/3 · $ph", d) }) { out("✗ Upload failed. Hold the board's BOOT/PRG button while it says 'Connecting…' if it keeps failing."); return false }
            out("✓ Upload done")
            return true
        } finally { tmp.deleteRecursively() }
    }

    private var logWriter: java.io.Writer? = null

    private fun begin(what: String) {
        busy = what; output = emptyList(); lastResult = null
        progress = 0f; phase = what; detail = ""; startedAt = System.currentTimeMillis()
        runCatching { logWriter?.close() }
        logWriter = runCatching {
            tools.logFile.parentFile.mkdirs()
            java.io.FileWriter(tools.logFile, false).also { it.write("PyroIgniter — $what — ${java.time.LocalDateTime.now()}\n") }
        }.getOrNull()
    }

    /** Closes the log file once the last output line has been written. */
    private fun saveLog() {
        scope.launch { runCatching { logWriter?.flush(); logWriter?.close() }; logWriter = null }
    }

    private fun prog(f: Float?, ph: String, d: String) {
        scope.launch { if (f != null) progress = maxOf(progress ?: 0f, f.coerceIn(0f, 1f)) else progress = null; phase = ph; detail = d }
    }

    private fun out(line: String) {
        val stamped = "%6.1fs  %s".format((System.currentTimeMillis() - startedAt) / 1000.0, line)
        runCatching { logWriter?.write(stamped + "\n") }
        scope.launch { output = (output + stamped).takeLast(3000) }
    }
}
