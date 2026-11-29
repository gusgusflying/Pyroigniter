package com.gus.pyroigniter

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gus.pyroigniter.show.Effect
import com.gus.pyroigniter.show.Plan
import com.gus.pyroigniter.show.Planner
import com.gus.pyroigniter.show.RigSettings
import com.gus.pyroigniter.show.Show
import com.gus.pyroigniter.show.ShowRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What one box last told us. */
data class BoardStatus(
    val state: String = "UNKNOWN",   // SAFE | ARMED | COUNTDOWN | SHOW
    val keyIn: Boolean = false,
    val batteryV: Float = 0f,
    val channels: Int = 0,
    val contMask: Long = 0,
    val showLoaded: Boolean = false,
    val showCount: Int = 0,
    val showDurMs: Long = 0,
    val showMs: Long = 0,            // negative during countdown
    val nextCue: Int = 0,
    val armLeftMs: Long = 0,
    val queued: Int = 0,             // channels waiting on the fuse guard
    val fw: Int = 2,
    val packV: Float = -1f,          // firing battery from box firmware 4.3+ ("bat"); -1 = can't tell
    val batPct: Int = -1,            // its charge % (from the box's info line, "bp")
    val owner: Int = 0,              // 0 none, 1 phone, 2 desktop ("own")
    val syncErrMs: Long = 0,         // last clock-sync error ("sy")
) {
    /** Battery volts: the box's own reading (4.3+), else the key-side voltage while the key is in. */
    val battery: Float? get() = packV.takeIf { it >= 0 } ?: batteryV.takeIf { keyIn && it > 0 }
    val batteryLow get() = batPct in 0 until 20
    fun cont(ch: Int) = ch in 1..channels && (contMask shr (ch - 1)) and 1L == 1L
    val anyContinuity get() = contMask != 0L
    val live get() = state == "ARMED" || state == "COUNTDOWN" || state == "SHOW"
    val showActive get() = state == "COUNTDOWN" || state == "SHOW"
}

data class CueHit(val box: Int, val channel: Int, val plannedMs: Long, val actualMs: Long, val queued: Boolean)

/** One connected firing box. */
data class BoxState(
    val address: String,
    val name: String,
    val type: BoardType?,
    val link: BleManager.Link,
    val boxNo: Int,
    val board: BoardStatus = BoardStatus(),
    val statusFresh: Boolean = false,
    val statusAt: Long = 0,
    val token: String? = null,
    val busy: Boolean = false,
    val fired: Set<Int> = emptySet(),
    val signature: String? = null,     // signature of the show part this box has verified
    val release: String? = null,       // box firmware release from its info line (4.2+)
    val hw: String? = null,            // "heltec_v3" | "devkit" (info line)
    val batType: String? = null,       // "sla" | "lifepo4" | "lipo3s" (info line)
) {
    val connected get() = link == BleManager.Link.READY
    val armed get() = board.state == "ARMED"
    val label get() = "Box $boxNo"

    fun armChecks(safetyOn: Boolean): List<Pair<String, Boolean>> = listOf(
        "Connected & paired" to connected,
        "Status link live" to statusFresh,
        "Arm key IN" to board.keyIn,
        "At least one channel has continuity" to board.anyContinuity,
        "Box state SAFE" to (board.state == "SAFE"),
        "App safety OFF" to !safetyOn,
    )
    fun canArm(safetyOn: Boolean, uploading: Boolean) = armChecks(safetyOn).all { it.second } && !busy && !uploading
    fun canFire(ch: Int, safetyOn: Boolean) = connected && statusFresh && armed && token != null &&
            board.keyIn && board.cont(ch) && !safetyOn && !busy
}

data class BoxCh(val box: Int, val ch: Int)

/** A show the desktop app left in a box (box firmware 4.4+), waiting to be imported. */
data class StashOffer(val address: String, val boxLabel: String, val name: String, val len: Int, val crc: Long)

/** A downloaded show whose name matches one already on the phone: replace it, or keep both? */
data class StashConflict(val offer: StashOffer, val show: Show, val existingId: String)

/** Advanced mode: the music picked for a show (phone only). */
data class MusicChoice(val uri: String, val name: String, val offsetS: Double = 0.0)

enum class RunKind { SHOW, COUNTDOWN_FIRE }
/** A synchronised countdown running on one or more boxes. */
data class Run(
    val kind: RunKind,
    val addresses: Set<String>,
    val countdownMs: Long,
    val done: Set<String> = emptySet(),
    val title: String,
    val startedAt: Long = SystemClock.elapsedRealtime(),
) {
    /** Show clock in ms: negative during the countdown. */
    fun clockMs(now: Long = SystemClock.elapsedRealtime()) = now - startedAt - countdownMs
}

data class UiState(
    val scanning: Boolean = false,
    val devices: List<BleManager.Found> = emptyList(),
    val boxes: List<BoxState> = emptyList(),
    val safetyOn: Boolean = true,
    val log: List<String> = emptyList(),
    // shows
    val shows: List<Show> = emptyList(),
    val vault: List<com.gus.pyroigniter.show.VaultItem> = emptyList(),
    val selectedShowId: String? = null,
    val uploading: Boolean = false,
    val cueHits: List<CueHit> = emptyList(),
    // countdown
    val countdownS: Int = 10,
    val cdSelection: Set<BoxCh> = emptySet(),
    val run: Run? = null,
    // dry run: simulated boxes only, no Bluetooth
    val dryRun: Boolean = false,
    val dryRunBoxes: Int = 2,
    // single-channel mode: chosen channel per box address
    val singleChannel: Map<String, Int> = emptyMap(),
    val sounds: Boolean = true,
    val snap: Boolean = true,
    // show waiting in a box, sent from the desktop app
    val stashOffer: StashOffer? = null,
    val stashProgress: Float? = null,       // non-null while downloading
    val stashConflict: StashConflict? = null,
    // advanced mode: music + Bluetooth clock sync (box firmware 4.5+)
    val advanced: Boolean = false,
    val speakerDelayMs: Int = 0,
    val music: Map<String, MusicChoice> = emptyMap(),
) {
    val connectedBoxes get() = boxes.filter { it.connected }
    val anyConnected get() = boxes.any { it.connected }
    val anyLive get() = boxes.any { it.board.live || it.token != null }
    val anyShowActive get() = run != null || boxes.any { it.board.showActive }
    val selectedShow get() = shows.firstOrNull { it.id == selectedShowId }
    fun box(no: Int) = boxes.firstOrNull { it.boxNo == no && it.connected }
    val duplicateNumbers get() = connectedBoxes.groupBy { it.boxNo }.filter { it.value.size > 1 }.keys
    val runBoxes get() = run?.let { r -> boxes.filter { it.address in r.addresses } }.orEmpty()
}

class IgniterViewModel(app: Application) : AndroidViewModel(app) {

    companion object {
        const val COUNTDOWN_MIN_S = 5
        const val COUNTDOWN_MAX_S = 600
        private const val LOG_MAX = 80
    }

    val ble = BleManager(app, viewModelScope)
    private val sim = Simulator(viewModelScope)
    private val voice = Announcer(app)
    private val repo = ShowRepository(app)
    private val vaultRepo = com.gus.pyroigniter.show.VaultRepository(app)
    private val prefs = app.getSharedPreferences("pyroigniter", android.content.Context.MODE_PRIVATE)

    private val _ui = MutableStateFlow(UiState(countdownS = prefs.getInt("countdown_s", 10),
                                               sounds = prefs.getBoolean("sounds", true),
                                               snap = prefs.getBoolean("snap", true)))
    val ui: StateFlow<UiState> = _ui
    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toasts: SharedFlow<String> = _toasts
    private val _armedEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val armedEvents: SharedFlow<Unit> = _armedEvents

    private val lastStatusAt = mutableMapOf<String, Long>()
    private val pendingLoad = mutableMapOf<String, CompletableDeferred<JSONObject>>()
    // show mailbox: boxes already asked this connection, offers the user put off, pending chunk reads
    private val stashAsked = mutableSetOf<String>()
    private val stashLater = mutableSetOf<Pair<String, Long>>()
    private val stashChunk = mutableMapOf<String, CompletableDeferred<JSONObject>>()
    private var stashJob: kotlinx.coroutines.Job? = null
    private val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    // advanced mode
    private val musicPlayer = MusicPlayer(app)
    val conductor = Conductor(viewModelScope, musicPlayer,
        sendTimed = { a, c, on -> if (sim.has(a)) { on(System.nanoTime()); sim.send(a, c) } else ble.sendTimed(a, c, on) },
        send = { a, c -> send(a, c) }, log = { log(it) })

    init {
        _ui.update { it.copy(advanced = prefs.getBoolean("advanced", false), speakerDelayMs = prefs.getInt("speaker_delay_ms", 0),
                             music = loadMusicChoices()) }
        ble.highPriority = _ui.value.advanced
        viewModelScope.launch { ble.scanning.collect { s -> _ui.update { it.copy(scanning = s) } } }
        viewModelScope.launch { ble.devices.collect { d -> _ui.update { it.copy(devices = d) } } }
        viewModelScope.launch { ble.errors.collect { e -> log("⚠ $e"); _toasts.tryEmit(e) } }
        viewModelScope.launch { combine(ble.links, sim.links) { real, fake -> real + fake }.collect(::onLinks) }
        viewModelScope.launch { merge(ble.incoming, sim.incoming).collect { onMessage(it.address, it.text, it.atNanos) } }
        viewModelScope.launch {
            while (true) {
                val now = SystemClock.elapsedRealtime()
                val s = _ui.value
                if (s.boxes.any { b -> b.statusFresh != isFresh(b, now) }) {
                    _ui.update { st -> st.copy(boxes = st.boxes.map { it.copy(statusFresh = isFresh(it, now)) }) }
                }
                serviceConductor()
                serviceSelection()
                delay(250)
            }
        }
        voice.enabled = _ui.value.sounds
        // While any box sits ARMED (not during a countdown/show): siren + "Channels armed" every ~4.5 s.
        viewModelScope.launch {
            while (true) {
                delay(4500)
                val s = _ui.value
                if (s.run == null && s.boxes.any { it.connected && it.armed }) {
                    voice.siren()
                    delay(1000)
                    if (_ui.value.run == null && _ui.value.boxes.any { it.connected && it.armed })
                        voice.say("Channels armed", interrupt = false)
                }
            }
        }
        viewModelScope.launch {
            val shows = withContext(Dispatchers.IO) { repo.loadAll() }
            var vault = withContext(Dispatchers.IO) { vaultRepo.load() }
            // Older shows: put the products they use into the vault.
            val missing = com.gus.pyroigniter.show.missingVaultItems(vault, shows)
            if (missing.isNotEmpty()) {
                vault = vault + missing
                withContext(Dispatchers.IO) { vaultRepo.save(vault) }
            }
            _ui.update { it.copy(shows = shows, vault = vault.sortedBy { v -> v.name.lowercase() },
                                 selectedShowId = shows.firstOrNull()?.id) }
        }
    }

    private fun isFresh(b: BoxState, now: Long) =
        b.connected && now - (lastStatusAt[b.address] ?: 0L) < (b.type ?: BoardType.ESP32).staleMs

    private fun updateBox(address: String, f: (BoxState) -> BoxState) =
        _ui.update { st -> st.copy(boxes = st.boxes.map { if (it.address == address) f(it) else it }) }

    private fun boxOf(address: String) = _ui.value.boxes.firstOrNull { it.address == address }

    // ------------------------------------------------------------- links
    private fun onLinks(links: Map<String, BleManager.LinkInfo>) {
        val before = _ui.value.boxes
        val gone = before.filter { it.address !in links }
        gone.forEach { b ->
            log("${b.label} disconnected")
            lastStatusAt.remove(b.address)
            pendingLoad.remove(b.address)?.cancel()
            stashAsked.remove(b.address)
            stashChunk.remove(b.address)?.cancel()
            if (_ui.value.stashOffer?.address == b.address && _ui.value.stashProgress == null) _ui.update { it.copy(stashOffer = null) }
            if (_ui.value.run?.addresses?.contains(b.address) == true) abortRun("${b.label} lost its connection")
        }
        _ui.update { st ->
            val kept = st.boxes.filter { it.address in links }.map { b ->
                val l = links.getValue(b.address)
                val wasReady = b.connected
                val nb = b.copy(link = l.link, type = l.type ?: b.type)
                if (l.link == BleManager.Link.READY) nb
                else if (wasReady) nb.copy(board = BoardStatus(), statusFresh = false, token = null, busy = false,
                                           signature = null, fired = emptySet())
                else nb
            }
            val used = kept.map { it.boxNo }.toMutableSet()
            val added = links.values.filter { l -> kept.none { it.address == l.address } }.map { l ->
                val no = prefs.getInt("box_${l.address}", 0).takeIf { it > 0 }
                    ?: BleManager.boxNumberFromName(l.name)?.takeIf { it !in used }
                    ?: (1..99).first { it !in used }
                used += no
                BoxState(l.address, l.name, l.type, l.link, no)
            }
            st.copy(boxes = (kept + added).sortedBy { it.boxNo },
                    safetyOn = if (gone.isNotEmpty()) true else st.safetyOn)
        }
        links.values.filter { l -> l.link == BleManager.Link.READY && before.none { it.address == l.address && it.connected } }
            .forEach { l -> boxOf(l.address)?.let { log("${it.label} connected (${it.name})") } }
    }

    // ------------------------------------------------------------- incoming
    private fun onMessage(address: String, raw: String, atNanos: Long = System.nanoTime()) {
        val j = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val box = boxOf(address) ?: return
        val tag = box.label
        when (j.optString("t")) {
            "pk" -> conductor.onProbeReply(address, j, atNanos)
            "info" -> {             // box firmware 4.2+: board, release, battery charge
                if (j.has("bp")) updateBox(address) { it.copy(board = it.board.copy(batPct = j.optInt("bp", -1))) }
                updateBox(address) { it.copy(hw = j.optString("hw").ifEmpty { it.hw }, batType = j.optString("bt").ifEmpty { it.batType }) }
                j.optString("ver").takeIf { it.isNotEmpty() && it != box.release }?.let { v -> updateBox(address) { it.copy(release = v) } }
                // 4.4+: the box may be holding a show from the desktop app. Ask once per connection.
                if (releaseAtLeast(j.optString("ver"), "4.4.0") && address !in stashAsked && !sim.has(address)) {
                    stashAsked += address
                    viewModelScope.launch { send(address, "STASH INFO") }
                }
            }
            "status" -> {
                val now = SystemClock.elapsedRealtime()
                lastStatusAt[address] = now
                val b = BoardStatus(
                    state = j.optString("state", "UNKNOWN"),
                    keyIn = j.optInt("key") == 1,
                    batteryV = j.optDouble("vbat", 0.0).toFloat(),
                    channels = j.optInt("ch", 0),
                    contMask = j.optLong("cont", 0),
                    showLoaded = j.optInt("loaded") == 1,
                    showCount = j.optInt("showN"),
                    showDurMs = j.optLong("showDur"),
                    showMs = j.optLong("showMs"),
                    nextCue = j.optInt("next"),
                    armLeftMs = j.optLong("armLeftMs", 0),
                    queued = j.optInt("q", 0),
                    fw = j.optInt("fw", 2),
                    packV = if (j.has("bat")) j.optDouble("bat", -1.0).toFloat() else -1f,
                    batPct = boxOf(address)?.board?.batPct ?: -1,
                    owner = j.optInt("own", 0),
                    syncErrMs = j.optLong("sy", 0),
                )
                updateBox(address) {
                    it.copy(board = b, statusFresh = true, statusAt = now,
                            token = if (b.live) it.token else null,
                            signature = if (b.showLoaded) it.signature else null)
                }
            }
            "evt" -> when (val evt = j.optString("evt")) {
                "armed" -> {
                    updateBox(address) { it.copy(token = j.optString("token").ifEmpty { null },
                                                 board = it.board.copy(state = "ARMED"), fired = emptySet()) }
                    _armedEvents.tryEmit(Unit)
                    log("$tag ARMED")
                    val ch = _ui.value.singleChannel[address]
                    voice.say(if (ch != null) "$tag armed. Channel $ch armed." else "$tag armed.", interrupt = false)
                    voice.siren()
                }
                "fired" -> {
                    val ch = j.optInt("ch")
                    updateBox(address) { it.copy(fired = it.fired + ch) }
                    log("🔥 $tag fired ch $ch" + if (j.optInt("q") == 1) " (fuse guard waited ${j.optLong("waitMs")} ms)" else "")
                }
                "show_cleared" -> {}
                "show_loaded" -> pendingLoad[address]?.complete(j)
                "countdown" -> log("$tag countdown ${j.optLong("cdMs", 5000) / 1000} s")
                "show_started" -> log("$tag T=0")
                "cue" -> {
                    val hit = CueHit(box.boxNo, j.optInt("ch"), j.optLong("ms"), j.optLong("at"), j.optInt("q") == 1)
                    _ui.update { it.copy(cueHits = it.cueHits + hit) }
                    updateBox(address) { it.copy(fired = it.fired + hit.channel) }
                    log("🔥 $tag ch ${hit.channel} @ %.2f s (%+d ms)%s".format(
                        hit.actualMs / 1000.0, hit.actualMs - hit.plannedMs, if (hit.queued) " fuse guard" else ""))
                }
                "show_complete" -> {
                    log("✓ $tag finished")
                    val r = _ui.value.run
                    if (r != null && address in r.addresses) {
                        val done = r.done + address
                        if (done.containsAll(r.addresses)) {
                            _ui.update { it.copy(run = null, safetyOn = true) }
                            log("✓ ${r.title} complete")
                        } else _ui.update { it.copy(run = r.copy(done = done)) }
                    }
                }
                "show_aborted" -> {
                    val reason = j.optString("reason")
                    log("✋ $tag stopped: $reason")
                    if (inRun(address)) abortRun("$tag stopped ($reason)")
                }
                "disarmed" -> {
                    val reason = j.optString("reason")
                    updateBox(address) { it.copy(token = null) }
                    if (reason != "show_complete") { log("$tag disarmed: $reason"); voice.say("$tag disarmed.", interrupt = false) }
                    if (reason != "show_complete" && inRun(address)) abortRun("$tag disarmed ($reason)")
                }
                "rejected" -> {
                    val missing = j.optString("missing")
                    val msg = if (missing.isNotEmpty()) {
                        val m = missing.toLongOrNull() ?: 0
                        "$tag: no continuity on ch ${(1..32).filter { (m shr (it - 1)) and 1L == 1L }.joinToString(", ")}"
                    } else "$tag refused: ${j.optString("reason")}"
                    log(msg); _toasts.tryEmit(msg)
                    pendingLoad[address]?.completeExceptionally(IllegalStateException(msg))
                    if (inRun(address)) abortRun(msg)
                }
                "boot" -> log("$tag rebooted")
                "stash" -> onStashInfo(address, tag, j)
                "stash_data" -> stashChunk.remove(address)?.complete(j)
                else -> log("$tag event: $evt")
            }
        }
    }

    private fun inRun(address: String): Boolean {
        val r = _ui.value.run ?: return false
        return address in r.addresses && address !in r.done
    }

    /** Every command goes through here: simulated boxes never touch Bluetooth. */
    private suspend fun send(address: String, cmd: String): Boolean =
        if (sim.has(address)) sim.send(address, cmd) else ble.send(address, cmd)

    // ------------------------------------------------------------ dry run
    /**
     * Dry run swaps every real box for simulated ones. Turning it on first disarms and
     * disconnects every real box and stops scanning; while it's on, scanning and
     * connecting to real boxes are refused. Can't be switched during a countdown/show.
     */
    fun setDryRun(on: Boolean, boxes: Int = _ui.value.dryRunBoxes) {
        val s = _ui.value
        if (s.anyShowActive) {
            // Leaving a dry run always works: stop the pretend show. A real show still has to be stopped first.
            if (!on && s.dryRun) abortRun("Dry run ended") else { _toasts.tryEmit("Stop the show first"); return }
        }
        val n = boxes.coerceIn(1, 4)
        _ui.update { it.copy(safetyOn = true, run = null, cdSelection = emptySet(), dryRunBoxes = n, log = emptyList()) }   // fresh log both ways
        if (on) {
            ble.stopScan()
            val real = s.boxes.filterNot { sim.has(it.address) }
            viewModelScope.launch {
                real.filter { it.board.live || it.token != null }.forEach { send(it.address, "DISARM") }
                delay(150)
                ble.disconnectAll()
                sim.start(n)
            }
            _ui.update { it.copy(dryRun = true) }
            log("🧪 DRY RUN on — $n simulated box(es), nothing real is connected")
        } else {
            sim.stop()
            _ui.update { it.copy(dryRun = false) }
            log("Dry run off")
        }
    }

    // ------------------------------------------------------ connect / safety
    fun scan() {
        if (_ui.value.dryRun) { _toasts.tryEmit("Turn off Dry run to connect real boxes"); return }
        ble.startScan()
    }
    fun stopScan() = ble.stopScan()
    fun connect(f: BleManager.Found) {
        if (_ui.value.dryRun) { _toasts.tryEmit("Turn off Dry run to connect real boxes"); return }
        ble.connect(f)
    }

    fun disconnect(address: String) {
        val b = boxOf(address) ?: return
        viewModelScope.launch {
            if (b.board.showActive) send(address, "SHOW ABORT")
            if (b.board.live || b.token != null) send(address, "DISARM")
            delay(150)
            if (sim.has(address)) sim.remove(address) else ble.disconnect(address)
        }
    }

    fun setBoxNumber(address: String, no: Int) {
        if (_ui.value.anyShowActive) return
        prefs.edit().putInt("box_$address", no).apply()
        updateBox(address) { it.copy(boxNo = no, signature = null) }
        _ui.update { st -> st.copy(boxes = st.boxes.sortedBy { it.boxNo }, cdSelection = emptySet()) }
    }

    fun setSafety(on: Boolean) {
        val was = _ui.value.safetyOn
        _ui.update { it.copy(safetyOn = on) }
        if (on != was) voice.say(if (on) "Safety on." else "Safety off.")
        if (on) disarmAll()
    }

    // ---------------------------------------------------------- sounds / single
    fun setSounds(on: Boolean) {
        prefs.edit().putBoolean("sounds", on).apply()
        voice.enabled = on
        _ui.update { it.copy(sounds = on) }
        if (on) voice.say("Voice on.")
    }

    fun setSnap(on: Boolean) {
        prefs.edit().putBoolean("snap", on).apply()
        _ui.update { it.copy(snap = on) }
    }

    /** Hold-to-fire buttons call this on press (true) and release (false): loud buzzer while held. */
    fun fireButtonHeld(pressed: Boolean) = voice.buzzer(pressed)

    fun selectSingleChannel(address: String, ch: Int) {
        val b = boxOf(address) ?: return
        if (_ui.value.singleChannel[address] == ch) return
        _ui.update { it.copy(singleChannel = it.singleChannel + (address to ch)) }
        voice.say(if (b.armed) "${b.label}, channel $ch armed." else "Channel $ch selected.")
    }

    fun arm(address: String) {
        val s = _ui.value
        val b = boxOf(address) ?: return
        if (b.canArm(s.safetyOn, s.uploading)) command(address, "ARM")
    }

    fun disarm(address: String) {
        val b = boxOf(address) ?: return
        if (b.board.showActive) command(address, "SHOW ABORT", force = true)
        command(address, "DISARM", force = true)
    }

    fun disarmAll() {
        val s = _ui.value
        _ui.update { it.copy(run = null) }
        s.boxes.filter { it.connected && (it.board.live || it.token != null) }.forEach { disarm(it.address) }
    }

    fun fireChannel(address: String, ch: Int) {
        val b = boxOf(address) ?: return
        if (!b.canFire(ch, _ui.value.safetyOn)) { _toasts.tryEmit("${b.label} ch $ch not ready"); return }
        command(address, "FIRE ${b.token} $ch")
    }

    /** Leaving the foreground always disarms every box (and so stops any show). */
    fun onBackground() {
        voice.buzzer(false)
        conductor.stopRun()
        _ui.update { it.copy(safetyOn = true) }
        disarmAll()
    }

    // ------------------------------------------------------------ countdown
    fun setCountdown(s: Int) {
        val v = s.coerceIn(COUNTDOWN_MIN_S, COUNTDOWN_MAX_S)
        prefs.edit().putInt("countdown_s", v).apply()
        _ui.update { it.copy(countdownS = v) }
    }

    fun toggleCountdownChannel(box: Int, ch: Int) {
        if (_ui.value.anyShowActive) return
        _ui.update { st ->
            val k = BoxCh(box, ch)
            st.copy(cdSelection = if (k in st.cdSelection) st.cdSelection - k else st.cdSelection + k)
        }
    }

    fun clearCountdownSelection() = _ui.update { it.copy(cdSelection = emptySet()) }

    /** Why the countdown-fire selection can't start yet, or null if it can. */
    fun countdownFireBlocker(s: UiState): String? {
        if (s.cdSelection.isEmpty()) return "Tap channels to add them"
        if (s.safetyOn) return "Safety is on"
        s.cdSelection.groupBy { it.box }.forEach { (no, sel) ->
            val b = s.box(no) ?: return "Box $no not connected"
            if (!b.statusFresh) return "${b.label} status is stale"
            if (!b.armed || b.token == null) return "Arm ${b.label}"
            val open = sel.map { it.ch }.filterNot { b.board.cont(it) }
            if (open.isNotEmpty()) return "${b.label}: no continuity on ch ${open.joinToString(", ")}"
        }
        if (s.duplicateNumbers.isNotEmpty()) return "Two boxes share a number"
        return null
    }

    fun startCountdownFire() {
        val s = _ui.value
        countdownFireBlocker(s)?.let { _toasts.tryEmit(it); return }
        val targets = s.cdSelection.groupBy { it.box }.toSortedMap().map { (no, sel) ->
            val b = s.box(no)!!
            val mask = sel.fold(0L) { m, k -> m or (1L shl (k.ch - 1)) }
            b to { cd: Long -> "CD ${b.token} $cd $mask" }
        }
        // CD replaces whatever show the box had loaded.
        targets.forEach { (b, _) -> updateBox(b.address) { it.copy(signature = null) } }
        syncStart(RunKind.COUNTDOWN_FIRE, "Countdown fire", targets)
        _ui.update { it.copy(cdSelection = emptySet()) }
    }

    /**
     * Starts a countdown on several boxes so they all reach T=0 together.
     * Commands go out one after another; each box gets the countdown that remains,
     * so the wait for earlier boxes' Bluetooth writes is taken off later boxes.
     */
    private fun syncStart(kind: RunKind, title: String, targets: List<Pair<BoxState, (Long) -> String>>, music: MusicPlan? = null) {
        val total = _ui.value.countdownS * 1000L
        val startNs = System.nanoTime()
        _ui.update { it.copy(run = Run(kind, targets.map { t -> t.first.address }.toSet(), total, title = title),
                             cueHits = emptyList()) }
        if (_ui.value.advanced) conductor.startRun(startNs, total, music)
        log("$title: starting ${targets.size} box(es), ${total / 1000} s countdown")
        viewModelScope.launch {
            val t0 = SystemClock.elapsedRealtime()
            for ((b, mk) in targets) {
                val cd = total - (SystemClock.elapsedRealtime() - t0)
                if (_ui.value.run == null) return@launch
                if (cd < 3000 || !send(b.address, mk(cd))) {
                    abortRun("Couldn't start ${b.label}"); return@launch
                }
            }
        }
    }

    /** Stops every box in the current run. Used for ABORT and whenever any box drops out. */
    fun abortRun(reason: String) {
        conductor.stopRun()
        val r = _ui.value.run
        _ui.update { it.copy(run = null, safetyOn = true) }
        val targets = r?.addresses ?: _ui.value.boxes.filter { it.board.showActive }.map { it.address }.toSet()
        targets.forEach { a ->
            viewModelScope.launch { send(a, "SHOW ABORT"); send(a, "DISARM") }
        }
        log("✋ ABORT: $reason")
        _toasts.tryEmit("Stopped: $reason")
    }

    fun abortAll() = abortRun("ABORT pressed")

    // ---------------------------------------------------------------- shows
    fun selectShow(id: String) = _ui.update { it.copy(selectedShowId = id) }

    fun newShow(): Show {
        val connected = _ui.value.connectedBoxes
        val s = Show(rig = RigSettings(
            boardChannels = connected.firstOrNull()?.board?.channels?.takeIf { it > 0 } ?: 8,
            boxes = connected.size.coerceAtLeast(1)))
        saveShow(s); selectShow(s.id); return s
    }

    fun saveShow(show: Show) {
        // Automatic channels: re-assign boxes/channels on every change.
        val assigned = if (show.rig.autoChannels) com.gus.pyroigniter.show.ChannelAssigner.assign(show) else show
        val s = assigned.copy(updatedAt = System.currentTimeMillis())
        _ui.update { st -> st.copy(shows = (st.shows.filterNot { it.id == s.id } + s).sortedByDescending { it.updatedAt }) }
        val missing = com.gus.pyroigniter.show.missingVaultItems(_ui.value.vault, listOf(s))
        if (missing.isNotEmpty()) {
            _ui.update { st -> st.copy(vault = (st.vault + missing).sortedBy { it.name.lowercase() }) }
            persistVault()
        }
        viewModelScope.launch(Dispatchers.IO) { repo.save(s) }
    }

    fun duplicateShow(id: String) {
        val src = _ui.value.shows.firstOrNull { it.id == id } ?: return
        val copy = src.copy(id = java.util.UUID.randomUUID().toString(), name = "${src.name} (copy)")
        saveShow(copy); selectShow(copy.id)
    }

    fun deleteShow(id: String) {
        _ui.update { st ->
            val list = st.shows.filterNot { it.id == id }
            st.copy(shows = list, selectedShowId = if (st.selectedShowId == id) list.firstOrNull()?.id else st.selectedShowId)
        }
        viewModelScope.launch(Dispatchers.IO) { repo.delete(id) }
    }

    fun exportShow(id: String): String? = _ui.value.shows.firstOrNull { it.id == id }?.let(repo::exportText)

    fun importShow(text: String) {
        runCatching { repo.importText(text) }
            .onSuccess { saveShow(it); selectShow(it.id); _toasts.tryEmit("Imported “${it.name}”") }
            .onFailure { _toasts.tryEmit("That doesn't look like a show file") }
    }

    // ---------------------------------------------------------------- show from the desktop (via a box)
    private fun onStashInfo(address: String, tag: String, j: JSONObject) {
        val cur = _ui.value.stashOffer
        if (j.optInt("has") != 1) {
            if (cur?.address == address && _ui.value.stashProgress == null) _ui.update { it.copy(stashOffer = null) }
            return
        }
        val o = StashOffer(address, tag, j.optString("name", "Show"), j.optInt("len"), j.optLong("crc"))
        if ((address to o.crc) in stashLater || _ui.value.stashProgress != null) return
        log("$tag is holding a show from the desktop: “${o.name}”")
        voice.say("$tag has a show from the desktop.", interrupt = false)
        _ui.update { it.copy(stashOffer = o) }
    }

    /** "Not now": ask again next time this box connects (or when a different show arrives). */
    fun stashLater() {
        val o = _ui.value.stashOffer ?: return
        stashLater += o.address to o.crc
        _ui.update { it.copy(stashOffer = null) }
    }

    /** "Discard": empty the box's mailbox without importing. */
    fun stashDiscard() {
        val o = _ui.value.stashOffer ?: return
        _ui.update { it.copy(stashOffer = null) }
        viewModelScope.launch { send(o.address, "STASH CLEAR") }
        log("${o.boxLabel}: show from the desktop discarded")
    }

    fun stashImport() {
        val o = _ui.value.stashOffer ?: return
        if (stashJob?.isActive == true) return
        if (_ui.value.anyLive) { _toasts.tryEmit("Disarm first: the box only hands over a show while it's SAFE"); return }
        _ui.update { it.copy(stashProgress = 0f) }
        stashJob = viewModelScope.launch {
            val r = runCatching {
                val out = java.io.ByteArrayOutputStream()
                while (out.size() < o.len) {
                    var chunk: JSONObject? = null
                    for (attempt in 1..4) {
                        val d = CompletableDeferred<JSONObject>()
                        stashChunk[o.address] = d
                        if (!send(o.address, "STASH GET ${out.size()}")) { kotlinx.coroutines.delay(300); continue }
                        val j = kotlinx.coroutines.withTimeoutOrNull(2500) { d.await() }
                        chunk = j?.let { com.gus.pyroigniter.show.ShowMailbox.chunk(it, out.size()) }?.let { j }
                        if (chunk != null) break
                    }
                    val c = chunk ?: error("${o.boxLabel} stopped answering")
                    out.write(com.gus.pyroigniter.show.ShowMailbox.chunk(c, out.size())!!)
                    _ui.update { it.copy(stashProgress = out.size().toFloat() / o.len) }
                }
                val text = com.gus.pyroigniter.show.ShowMailbox.unpack(out.toByteArray(), o.len, o.crc)
                repo.importText(text)
            }
            stashChunk.remove(o.address)
            _ui.update { it.copy(stashProgress = null) }
            r.onSuccess { show ->
                val same = _ui.value.shows.firstOrNull { it.name.trim().equals(show.name.trim(), ignoreCase = true) }
                if (same != null) _ui.update { it.copy(stashOffer = null, stashConflict = StashConflict(o, show, same.id)) }
                else finishStash(o, show)
            }.onFailure { e ->
                log("⚠ ${o.boxLabel}: couldn't get the show (${e.message})")
                _toasts.tryEmit("Couldn't get the show from ${o.boxLabel}: ${e.message}. It's still in the box; try again.")
            }
        }
    }

    /** Name clash: [replace] = overwrite the phone's show with that name, else keep both. Null = cancel. */
    fun stashResolve(replace: Boolean?) {
        val c = _ui.value.stashConflict ?: return
        _ui.update { it.copy(stashConflict = null) }
        when (replace) {
            null -> { stashLater += c.offer.address to c.offer.crc; log("Import of “${c.show.name}” cancelled; it's still in ${c.offer.boxLabel}") }
            true -> finishStash(c.offer, c.show.copy(id = c.existingId))
            false -> finishStash(c.offer, c.show.copy(name = uniqueShowName(c.show.name)))
        }
    }

    private fun uniqueShowName(base: String): String {
        val names = _ui.value.shows.map { it.name }.toSet()
        var i = 2
        while ("$base ($i)" in names) i++
        return "$base ($i)"
    }

    private fun finishStash(o: StashOffer, show: Show) {
        saveShow(show); selectShow(show.id)
        _ui.update { it.copy(stashOffer = null) }
        viewModelScope.launch { send(o.address, "STASH CLEAR") }
        log("✓ Imported “${show.name}” from ${o.boxLabel}")
        _toasts.tryEmit("Imported “${show.name}” from ${o.boxLabel}")
    }

    // ---------------------------------------------------------------- vault
    /** Add or edit a vault item. Every placement of it, in every show, takes the new settings. */
    fun saveVaultItem(item: com.gus.pyroigniter.show.VaultItem) {
        val v = item.copy(name = item.name.trim().ifEmpty { "Effect" }, updatedAt = System.currentTimeMillis())
        _ui.update { st -> st.copy(vault = (st.vault.filterNot { it.id == v.id } + v).sortedBy { it.name.lowercase() }) }
        persistVault()
        _ui.value.shows.filter { s -> s.effects.any { it.itemId == v.id } }.forEach { s ->
            saveShow(s.copy(effects = s.effects.map { if (it.itemId == v.id) v.applyTo(it) else it }))
        }
    }

    /** Removes the item from the vault. Placements already in shows stay, with their current settings. */
    fun deleteVaultItem(id: String) {
        _ui.update { st -> st.copy(vault = st.vault.filterNot { it.id == id }) }
        persistVault()
    }

    fun usesOf(itemId: String): Int = _ui.value.shows.sumOf { s -> s.effects.count { it.itemId == itemId } }

    private fun persistVault() {
        val v = _ui.value.vault
        viewModelScope.launch(Dispatchers.IO) { vaultRepo.save(v) }
    }

    // ------------------------------------------------------ upload / playback
    /** Problems that stop [plan] from being uploaded to the connected boxes. */
    fun uploadBlocker(s: UiState, plan: Plan): String? {
        if (plan.hasErrors || plan.cues.isEmpty()) return "Fix plan errors first"
        if (s.duplicateNumbers.isNotEmpty()) return "Two boxes share a number"
        for (no in plan.boxesUsed) {
            val b = s.box(no) ?: return "Box $no not connected"
            if (b.board.state != "SAFE") return "${b.label} must be SAFE to upload"
            if (plan.cuesFor(no).any { it.channel > b.board.channels }) return "${b.label} has only ${b.board.channels} channels"
        }
        return null
    }

    fun uploadShow(plan: Plan) {
        val s = _ui.value
        uploadBlocker(s, plan)?.let { _toasts.tryEmit(it); return }
        _ui.update { it.copy(uploading = true) }
        viewModelScope.launch {
            var allOk = true
            for (no in plan.boxesUsed) {
                val b = _ui.value.box(no)
                if (b == null) { allOk = false; break }
                updateBox(b.address) { it.copy(signature = null) }
                val wait = CompletableDeferred<JSONObject>().also { pendingLoad[b.address] = it }
                var ok = true
                for (line in plan.uploadScript(no)) if (!send(b.address, line)) { ok = false; break }
                val loaded = if (ok) withTimeoutOrNull(5000) { runCatching { wait.await() }.getOrNull() } else null
                pendingLoad.remove(b.address)
                val cues = plan.cuesFor(no)
                if (loaded?.optInt("n") == cues.size && loaded.optLong("durMs") == cues.maxOf { it.boardMs }) {
                    updateBox(b.address) { it.copy(signature = plan.signature(no)) }
                    log("${b.label}: ${cues.size} cues uploaded & verified")
                } else {
                    allOk = false
                    log("⚠ ${b.label}: upload failed")
                    break
                }
            }
            _ui.update { it.copy(uploading = false) }
            _toasts.tryEmit(if (allOk) "Show loaded on ${plan.boxesUsed.size} box(es) ✓" else "Upload failed — try again")
        }
    }

    fun armShowBoxes(plan: Plan) {
        val s = _ui.value
        plan.boxesUsed.mapNotNull { s.box(it) }.filter { it.board.state == "SAFE" }.forEach { b ->
            if (b.canArm(s.safetyOn, s.uploading)) command(b.address, "ARM")
            else _toasts.tryEmit("${b.label} isn't ready to arm")
        }
    }

    /** Why the show can't start yet, or null if every box is ready. */
    fun startBlocker(s: UiState, plan: Plan): String? {
        if (s.safetyOn) return "Safety is on"
        if (plan.cues.isEmpty()) return "Nothing to fire"
        for (no in plan.boxesUsed) {
            val b = s.box(no) ?: return "Box $no not connected"
            if (b.signature != plan.signature(no)) return "Upload the show to ${b.label}"
            if (!b.statusFresh) return "${b.label} status is stale"
            if (!b.armed || b.token == null) return "Arm ${b.label}"
            val open = plan.cuesFor(no).map { it.channel }.filterNot { b.board.cont(it) }
            if (open.isNotEmpty()) return "${b.label}: no continuity on ch ${open.joinToString(", ")}"
        }
        return null
    }

    fun startShow(plan: Plan) {
        val s = _ui.value
        startBlocker(s, plan)?.let { _toasts.tryEmit(it); return }
        val targets = plan.boxesUsed.map { no ->
            val b = s.box(no)!!
            b to { cd: Long -> "SHOW START ${b.token} $cd" }
        }
        syncStart(RunKind.SHOW, s.selectedShow?.name ?: "Show", targets, musicPlanFor(s.selectedShow, plan))
    }

    // ---------------------------------------------------------------- advanced mode
    fun setAdvanced(on: Boolean) {
        prefs.edit().putBoolean("advanced", on).apply()
        _ui.update { it.copy(advanced = on) }
        ble.highPriority = on
        if (!on) conductor.setTargets(emptyMap(), emptySet())
        log(if (on) "Advanced mode on: music + Bluetooth timing sync" else "Advanced mode off")
    }

    fun setSpeakerDelay(ms: Int) {
        val v = ms.coerceIn(0, 1000)
        prefs.edit().putInt("speaker_delay_ms", v).apply()
        _ui.update { it.copy(speakerDelayMs = v) }
    }

    fun setMusic(showId: String, choice: MusicChoice?) {
        val m = if (choice == null) _ui.value.music - showId else _ui.value.music + (showId to choice)
        _ui.update { it.copy(music = m) }
        prefs.edit().putString("music_choices", JSONObject().apply {
            m.forEach { (id, c) -> put(id, JSONObject().put("uri", c.uri).put("name", c.name).put("offsetS", c.offsetS)) }
        }.toString()).apply()
    }

    private fun loadMusicChoices(): Map<String, MusicChoice> = runCatching {
        val j = JSONObject(prefs.getString("music_choices", "{}")!!)
        j.keys().asSequence().associateWith { k -> j.getJSONObject(k).let { MusicChoice(it.getString("uri"), it.optString("name"), it.optDouble("offsetS", 0.0)) } }
    }.getOrDefault(emptyMap())

    private fun musicPlanFor(show: Show?, plan: Plan): MusicPlan? {
        val c = show?.let { _ui.value.music[it.id] } ?: return null
        if (!_ui.value.advanced) return null
        return MusicPlan(c.uri, c.name, c.offsetS, plan.offsetS, _ui.value.speakerDelayMs)
    }

    /** Boxes that can do Bluetooth timing (firmware 4.5+). */
    fun timingCapable(b: BoxState) = sim.has(b.address) || releaseAtLeast(b.release, "4.5.0")

    /** Every 250 ms: tell the conductor which boxes to time, and end the music once a run is over. */
    private fun serviceConductor() {
        val s = _ui.value
        if (!s.advanced) return
        val boxes = s.connectedBoxes.filter { timingCapable(it) }.associate { it.address to it.label }
        conductor.setTargets(boxes, s.run?.addresses.orEmpty())
        val c = conductor.ui.value
        if (c.running && s.run == null && c.music != MusicState.PLAYING) conductor.stopRun()
    }

    // ---------------------------------------------------------------- box screens (firmware 4.6+)
    private val selSent = mutableMapOf<String, Pair<Long, Long>>()     // address -> (mask, sent at)

    /** Shows the channels picked here (single channel, countdown fire) on each box's screen. */
    private fun serviceSelection() {
        val s = _ui.value
        val now = SystemClock.elapsedRealtime()
        selSent.keys.retainAll(s.connectedBoxes.map { it.address }.toSet())
        for (b in s.connectedBoxes) {
            if (!(sim.has(b.address) || releaseAtLeast(b.release, "4.6.0"))) continue
            var mask = 0L
            s.singleChannel[b.address]?.let { mask = mask or (1L shl (it - 1)) }
            s.cdSelection.filter { it.box == b.boxNo }.forEach { mask = mask or (1L shl (it.ch - 1)) }
            val last = selSent[b.address]
            if (last?.first == mask && (mask == 0L || now - last.second < 60_000)) continue
            if (last == null && mask == 0L) { selSent[b.address] = 0L to now; continue }
            selSent[b.address] = mask to now
            viewModelScope.launch { send(b.address, "SEL $mask") }
        }
    }

    /** Stop button for music still playing after the last cue. */
    fun stopMusic() { if (_ui.value.run == null) conductor.stopRun() }

    // --------------------------------------------------------------- helpers
    private fun command(address: String, cmd: String, force: Boolean = false) {
        val b = boxOf(address) ?: return
        if (b.busy && !force) return
        updateBox(address) { it.copy(busy = true) }
        viewModelScope.launch {
            val ok = send(address, cmd)
            updateBox(address) { it.copy(busy = false) }
            if (!ok) { log("⚠ ${b.label}: '${cmd.substringBefore(' ')}' not delivered"); _toasts.tryEmit("${b.label}: command not delivered") }
        }
    }

    private fun log(msg: String) {
        val line = "${time.format(Date())}  $msg"
        _ui.update { it.copy(log = (listOf(line) + it.log).take(LOG_MAX)) }
    }

    override fun onCleared() { conductor.shutdown(); voice.release(); sim.stop(); ble.disconnectAll() }
}

/** "4.4.0" >= "4.4.0"; blank or unparseable = no. */
internal fun releaseAtLeast(v: String?, min: String): Boolean {
    val a = v?.split('.', '-')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.isNotEmpty() } ?: return false
    val b = min.split('.').mapNotNull { it.toIntOrNull() }
    for (i in 0 until maxOf(a.size, b.size)) {
        val d = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
        if (d != 0) return d > 0
    }
    return true
}
