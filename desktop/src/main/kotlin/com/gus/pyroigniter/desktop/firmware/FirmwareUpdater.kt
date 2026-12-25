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
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Firmware updates from inside the app.
 *  - Watches the USB ports. A newly plugged-in ESP32 is identified (box or PyroLink, board,
 *    release) by listening to it, never while anything is armed.
 *  - Raises an alert when the app carries newer firmware than a plugged-in board, the
 *    connected PyroLink, or a box heard over the radio (that one has to be plugged in to update).
 *  - New firmware can come from GitHub without an app update ([FirmwareFeed]). It's downloaded only
 *    when the user asks, and flashed only through the same confirmations.
 *  - Update = compile the bundled (or downloaded) sketch with this app's settings (PyroConfig.h) using
 *    arduino-cli, then upload it over USB, then listen again to confirm the new release.
 * Safeties: nothing may be armed or running; a box must have its arm key OUT; the
 * PyroLink this app is using is disconnected first; the user confirms every update.
 */
class FirmwareUpdater(private val fire: FireState, private val tools: Toolchain = Toolchain(), val feed: FirmwareFeed = FirmwareFeed()) {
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

    companion object {
        /** First releases that can do radio updates. Boxes 4.7.0 and 4.8.0 have a timer bug that can stop one part-way: USB once. */
        const val RADIO_BOX = "4.8.1"
        const val RADIO_LINK = "1.5.0"
    }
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
        scope.launch {
            val p = withContext(Dispatchers.IO) { feed.load() }
            if (p != null && switchBlocker() == null) Bundle.downloaded = p
            checkTools()
        }
        scope.launch {
            var tick = 0
            while (isActive) {
                scanPorts()
                if (tick++ % 5 == 0) radioAlerts()
                delay(2000)
            }
        }
    }

    /** Is the compiler there, with the versions the current firmware needs? */
    private fun checkTools() {
        val p = Bundle.current
        toolchainReady = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { tools.ready() }
            if (p === Bundle.current && busy == null) toolchainReady = r      // else a newer check, or the install itself, sets it
        }
    }

    // ---------------------------------------------------------------- new firmware without an app update
    var downloading by mutableStateOf(false); private set
    var feedMessage by mutableStateOf<String?>(null); private set
    private var announcedFeed: String? = null

    /** Why the firmware can't be switched right now, or null. */
    fun switchBlocker(): String? = when {
        busy != null -> "$busy…"
        fire.run != null -> "A show is running"
        fire.anyLive -> "Disarm everything first"
        else -> null
    }

    /** Looks for newer firmware online and says so once per version. */
    suspend fun checkFeed() {
        if (feed.checking || downloading) return
        val f = withContext(Dispatchers.IO) { feed.check() } ?: return
        if (f.label != announcedFeed) {
            announcedFeed = f.label
            fire.say("⬆ New firmware (${f.label}) is available · Settings → Firmware updates")
        }
    }
    fun checkFeedNow() { scope.launch { checkFeed() } }

    /** Downloads the firmware [feed] found and makes it the one this app flashes. No board is touched. */
    fun getOnline() {
        val f = feed.online ?: return
        if (downloading) return
        switchBlocker()?.let { feedMessage = "✗ $it"; return }
        downloading = true; feedMessage = null
        scope.launch {
            try {
                val (p, zip) = withContext(Dispatchers.IO) { feed.download(f) }
                // Something may have been armed or started while it downloaded.
                switchBlocker()?.let { throw BadFirmware("$it, then download it again") }
                feed.save(zip)
                feed.taken()
                use(p)
                feedMessage = "✓ Firmware ready: ${f.label}. Update your boards below."
            } catch (e: BadFirmware) { feedMessage = "✗ Firmware not changed: ${e.message}" }
            catch (e: Exception) { feedMessage = "✗ Firmware not changed: couldn't download or save it (${e.message ?: e.javaClass.simpleName})" }
            finally { downloading = false }
        }
    }

    /** Back to the firmware built into the app. Boards keep what they run until they are flashed. */
    fun useBuiltIn() {
        if (downloading) return
        switchBlocker()?.let { feedMessage = "✗ $it"; return }
        try { feed.forget() } catch (e: java.io.IOException) { feedMessage = "✗ Couldn't remove the downloaded firmware: ${e.message}"; return }
        use(null)
        feedMessage = "Using the built-in firmware: box ${Bundle.box} · PyroLink ${Bundle.link}. To put it back on a board, plug it in by USB and use Flash…"
    }

    private fun use(p: FirmwarePackage?) {
        val before = Bundle.current
        Bundle.downloaded = p
        if (!Bundle.current.sameTools(before)) checkTools()
        devices.filter { it.checked }.forEach(::alertFor)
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
        val key = "${d.path}:${d.kind}:${d.release}:${Bundle.releaseFor(d.kind)}"
        if (!alerted.add(key)) return
        fire.say("⬆ New firmware ${Bundle.releaseFor(d.kind)} for ${d.name} on ${d.path} (has ${d.release ?: "older"}) · Settings → Firmware updates")
    }

    private fun radioAlerts() {
        for (b in radioBoxesNeedingUpdate) {
            if (alerted.add("radio:${b.no}:${b.release}:${Bundle.box}"))
                fire.say("⬆ ${b.label} runs firmware ${b.release ?: "older than 4.2"}; ${Bundle.box} is available — " +
                    (if (radioBlocker(b.no) == null) "update it over the radio in Fire panel → Firmware" else "plug it in by USB to update"))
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
        kind == DevKind.LINK && board.boxOnly -> "${board.label} is a box board, not a PyroLink"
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
    fun update(d: UsbDevice, kind: DevKind, board: Board, cfgIn: BuildConfig) {
        val cfg = if (kind == DevKind.BOX) cfgIn.forBoard(board) else cfgIn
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
                !ok -> "✗ $what update failed. See the output."
                confirmed?.release == want -> "✓ $what updated to $want"
                else -> "⚠ Uploaded, but $what reports ${confirmed?.release ?: "nothing"}. Unplug it and plug it back in."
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

    // ---------------------------------------------------------------- over the radio (box 4.8.1+, PyroLink 1.5+)
    /** Why box [no] can't be updated over the radio right now, or null. */
    fun radioBlocker(no: Int): String? {
        val b = fire.box(no) ?: return "Box $no isn't linked"
        return when {
            busy != null -> "$busy…"
            fire.simulated -> "Not in a dry run"
            !fire.connected -> "Connect the PyroLink first"
            Release.older(fire.linkRelease, RADIO_LINK) -> "Update the PyroLink to ${Bundle.link} first (USB)"
            !b.online -> "${b.label} isn't linked"
            b.via != com.gus.pyroigniter.desktop.fire.Via.ESPNOW -> "${b.label} is on LoRa; radio updates need ESP-NOW"
            Release.older(b.release, RADIO_BOX) || b.ota == null -> "${b.label} needs one USB update first (to ${Bundle.box})"
            b.ota == false -> "${b.label} has the old flash layout: update it by USB once"
            Board.of(b.hw) == null -> "${b.label} didn't say which board it is"
            fire.run != null -> "A show is running"
            fire.anyLive -> "Disarm everything first"
            b.board.state != "SAFE" -> "${b.label} is ${b.board.state} — make it safe first"
            b.board.keyIn -> "Take the arm key out of ${b.label} first"
            toolchainReady != true -> "Install the compiler first"
            else -> null
        }
    }

    /** Settings used to build box [no]'s firmware (the ones it was last flashed with here). */
    fun radioConfig(no: Int): BuildConfig {
        val b = fire.box(no)
        return BuildConfig(netKeyHex = netKeyHex, wifiChannel = wifiChannel, boxNo = no,
            passkey = boxPasskeys[no] ?: 482913, channels = b?.board?.channels?.takeIf { it == 8 || it == 16 } ?: boxChannels[no] ?: 8)
    }

    /**
     * Builds box [no]'s firmware and sends it over ESP-NOW through the PyroLink. The box
     * checks the whole image before it switches, then restarts and must link back (or it
     * returns to its old firmware by itself). The caller has shown the confirmation dialog.
     */
    fun updateOverRadio(no: Int, cfg: BuildConfig = radioConfig(no)) {
        radioBlocker(no)?.let { fire.say(it); return }
        cfg.problems(DevKind.BOX).firstOrNull()?.let { fire.say(it); return }
        val board = Board.of(fire.box(no)?.hw) ?: return
        val cfg = cfg.forBoard(board)                 // a box only ever gets the build for the board it reports
        boxPasskeys = boxPasskeys + (no to cfg.passkey)
        boxChannels = boxChannels + (no to cfg.channels)
        val what = "Box $no"
        begin("Updating $what over the radio")
        scope.launch {
            val ota = RadioOta { line -> fire.writeLink(line) }
            fire.otaListener = ota::onReply
            var ok = false
            try {
                val image = withContext(Dispatchers.IO) { buildImage(board, cfg) } ?: throw RadioOta.Failed("compile failed (the lines above show why)")
                out("Sending ${image.size / 1024} KB to $what through the PyroLink… (keep it SAFE, key out)")
                var lastLog = 0L
                withContext(Dispatchers.IO) {
                    ota.send(no, image) { got, total ->
                        prog(0.55f + 0.37f * frac(got, total), "Step 2/3 · Sending over the radio", "%d / %d KB".format(got / 1024, total / 1024))
                        if (got - lastLog >= 128 * 1024 || got == total) { lastLog = got; out("  ${got / 1024} / ${total / 1024} KB") }
                        if (fire.box(no)?.let { it.board.keyIn || it.board.state != "SAFE" } == true) throw RadioOta.Failed("$what was armed or its key went in")
                    }
                }
                out("✓ $what checked the firmware and is restarting")
                prog(0.93f, "Step 3/3 · Waiting for $what to link back", "up to 90 s")
                val back = withTimeoutOrNull(90_000) {
                    while (fire.box(no)?.let { it.online && it.release == Bundle.box } != true) delay(500)
                    true
                } ?: false
                ok = back
                lastResult = if (back) "✓ $what updated to ${Bundle.box} over the radio"
                             else "⚠ $what hasn't linked back yet. Without a link it returns to its old firmware after 2 minutes."
            } catch (e: RadioOta.Failed) {
                out("✗ ${e.message}")
                lastResult = "✗ $what radio update failed: ${e.message}. It keeps its old firmware."
            } catch (e: Throwable) {
                out("✗ ${e.javaClass.simpleName}: ${e.message ?: ""}")
                lastResult = "✗ $what radio update failed. It keeps its old firmware."
            } finally {
                fire.otaListener = null
            }
            busy = null
            if (ok) prog(1f, "Done", "")
            fire.say(lastResult!!)
            saveLog()
        }
    }

    /** Compiles box firmware for [board] with [cfg] and returns the app image (.bin). */
    private fun buildImage(board: Board, cfg: BuildConfig): ByteArray? {
        val tmp = Toolchain.tempDir()
        try {
            val sketch = Bundle.extract(DevKind.BOX, tmp)
            File(sketch, "PyroConfig.h").writeText(cfg.header(DevKind.BOX))
            val outDir = File(tmp, "build").apply { mkdirs() }
            out("Compiling ${sketch.name} ${Bundle.box} for ${board.label} as Box ${cfg.boxNo}, ${cfg.channels} channels…")
            if (!tools.compile(sketch, board.fqbn(DevKind.BOX), outDir, ::out) { f, ph, d -> prog(f?.let { 0.02f + it * 0.53f }, "Step 1/3 · $ph", d) }) return null
            val bin = File(outDir, "${sketch.name}.ino.bin")
            if (!bin.isFile) { out("✗ The compiler made no ${bin.name}"); return null }
            return bin.readBytes()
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
