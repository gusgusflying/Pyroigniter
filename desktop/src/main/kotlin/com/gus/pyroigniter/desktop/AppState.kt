package com.gus.pyroigniter.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.gus.pyroigniter.desktop.fire.FireState
import com.gus.pyroigniter.show.ChannelAssigner
import com.gus.pyroigniter.show.Effect
import com.gus.pyroigniter.show.EffectType
import com.gus.pyroigniter.show.Plan
import com.gus.pyroigniter.show.Planner
import com.gus.pyroigniter.show.Show
import com.gus.pyroigniter.show.VaultItem
import com.gus.pyroigniter.show.missingVaultItems
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

enum class EditorTab(val label: String) { TIMELINE("Timeline"), PLAN("Plan"), SITE("Site layout"), PLAYER("Player") }
enum class RowMode(val label: String) { PACKED("Packed"), CHANNEL("By channel") }
/** Sections of the Settings tab. */
enum class ShowsPage { LIBRARY, PRODUCTS }

enum class SettingsSection(val label: String) {
    FIRMWARE("Firmware updates"), APP("App updates"), RADIO("Radio / LoRa"), FIRING("Firing rules"), SOUNDS("Sounds & voice"),
    TESTING("Testing / dry run"), PLAYER("Player")
}

/** Everything the window shows. All edits go through here so undo, auto-channels and saving stay consistent. */
class AppState(val storage: Storage = Storage()) {

    var shows by mutableStateOf<List<Show>>(emptyList()); private set
    var extras by mutableStateOf<Map<String, DesktopExtras>>(emptyMap()); private set
    var vault by mutableStateOf<List<VaultItem>>(emptyList()); private set

    var openId by mutableStateOf<String?>(null); private set
    var tab by mutableStateOf(EditorTab.TIMELINE)

    // --- timeline editor
    var selection by mutableStateOf<Set<String>>(emptySet())
    var vaultSelection by mutableStateOf<String?>(null)
    var cursorS by mutableStateOf(0.0)
    var pxPerS by mutableStateOf(24f)
    var scrollS by mutableStateOf(0.0)
    var snapOn by mutableStateOf(true)
    var rowMode by mutableStateOf(RowMode.PACKED)
    var showSky by mutableStateOf(true)
    var timelineWidthPx = 900f
    var playing by mutableStateOf(false)
    var textEditing by mutableStateOf(false)
    var dialogsOpen by mutableStateOf(0)     // keyboard shortcuts pause while a dialog is up
    val shortcutsBlocked get() = textEditing || dialogsOpen > 0

    // --- site layout
    var layoutSelection by mutableStateOf<String?>(null)   // "op", "box:2", or an effect id

    // --- firing (PyroLink USB radio) and the Player
    val fire = FireState()
    val firmware = com.gus.pyroigniter.desktop.firmware.FirmwareUpdater(fire)
    val phone = PhoneSender(firmware, fire)
    val appUpdates = com.gus.pyroigniter.desktop.update.AppUpdates()
    var settingsSection by mutableStateOf(SettingsSection.FIRMWARE)
    private var announcedOnline: String? = null
    /** True while start-up looks for a PyroLink on the USB ports. */
    var autoConnecting by mutableStateOf(false)

    /**
     * Start-up: open the panel. If a PyroLink answers on a USB port (the saved one first), connect
     * and show the Fire tab; otherwise show the Connect tab. Then start watching USB for firmware.
     */
    suspend fun startup() {
        autoConnecting = true                     // the app opens on the Shows tab; the header shows the search
        try {
            val ports = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.gus.pyroigniter.desktop.fire.LinkPort.list() }
                .filter { it.looksLikeEsp32 || it.path == fire.portPath }
                .sortedBy { if (it.path == fire.portPath) 0 else 1 }
            for (p in ports) {
                if (fire.link != com.gus.pyroigniter.desktop.fire.LinkStatus.OFF) break        // the user connected by hand meanwhile
                val isLink = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.gus.pyroigniter.desktop.firmware.Probe.isLink(p.path) }
                if (isLink && fire.link == com.gus.pyroigniter.desktop.fire.LinkStatus.OFF) {
                    fire.refreshPorts(); fire.portPath = p.path; fire.connect(p.path); saveSettings()
                    break
                }
            }
        } finally { autoConnecting = false }
        firmware.start()
        if (firmware.netKeyHex == com.gus.pyroigniter.desktop.firmware.BuildConfig.DEFAULT_KEY)
            fire.say("⚠ Security: your boards use the default network key, which is public on GitHub — Settings → Firmware updates → Network settings")
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { appUpdates.scanDownloads() }
        appUpdates.available?.let { fire.say("⬆ App update ${it.version} found in ${it.file.parent} — Settings → App updates to install it") }
        // Online: on every start, then every 6 hours while the app stays open.
        while (true) {
            val u = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { appUpdates.checkOnline() }
            if (u != null && appUpdates.available == null && u.version != announcedOnline) {
                announcedOnline = u.version
                fire.say("⬆ PyroIgniter ${u.version} is available — Settings → App updates → Download & install")
            }
            appUpdates.onlineNeedsInstaller?.let { n ->
                if (n.version != announcedOnline) { announcedOnline = n.version; fire.say("⬆ PyroIgniter ${n.version} is out — it needs the full installer: ${com.gus.pyroigniter.desktop.update.AppUpdates.REPO_PAGE}") }
            }
            kotlinx.coroutines.delay(6 * 3600_000L)
        }
    }
    var countdownS by mutableStateOf(10)
    var audioLatencyMs by mutableStateOf(0)       // how far the speakers lag what Java reports

    var message by mutableStateOf<String?>(null)
    var music by mutableStateOf<MusicTrack?>(null); private set

    private val undo = HashMap<String, ArrayDeque<Show>>()
    private val redo = HashMap<String, ArrayDeque<Show>>()
    private val dirty = LinkedHashSet<String>()
    private var vaultDirty = false
    private var clipboard: List<Effect> = emptyList()
    var undoVersion by mutableStateOf(0); private set   // bumps so undo/redo buttons recompose

    init { reload() }

    fun reload() {
        val loaded = storage.loadShows()
        shows = loaded.map { it.first }
        extras = loaded.associate { it.first.id to it.second }
        var v = storage.loadVault()
        val missing = missingVaultItems(v, shows)
        if (missing.isNotEmpty()) { v = v + missing; storage.saveVault(v) }
        vault = v
        val p = storage.loadSettings()
        snapOn = p.getProperty("snap", "true").toBoolean()
        rowMode = runCatching { RowMode.valueOf(p.getProperty("rows", "PACKED")) }.getOrDefault(RowMode.PACKED)
        showSky = p.getProperty("sky", "true").toBoolean()
        countdownS = p.getProperty("countdown", "10").toIntOrNull()?.coerceIn(5, 600) ?: 10
        audioLatencyMs = p.getProperty("audioLatencyMs", "0").toIntOrNull()?.coerceIn(0, 1000) ?: 0
        p.getProperty("linkPort")?.let { saved -> if (fire.ports.any { it.path == saved }) fire.portPath = saved }
        runCatching { com.gus.pyroigniter.desktop.fire.LoraMode.valueOf(p.getProperty("loraMode", "OFF")) }.getOrNull()
            ?.let { fire.setLoraMode(it, initial = true) }
        fire.strictFireCheck = p.getProperty("strictFireCheck", "false").toBoolean()
        fire.setSounds(p.getProperty("sounds", "true").toBoolean(), announce = false)
        p.getProperty("fw.netKey")?.takeIf { Regex("[0-9a-f]{64}").matches(it) }?.let { firmware.netKeyHex = it }
        p.getProperty("fw.wifiCh")?.toIntOrNull()?.takeIf { it in 1..13 }?.let { firmware.wifiChannel = it }
        firmware.boxPasskeys = p.stringPropertyNames().filter { it.startsWith("fw.box.") && it.endsWith(".passkey") }
            .mapNotNull { k -> k.removePrefix("fw.box.").removeSuffix(".passkey").toIntOrNull()?.let { n -> p.getProperty(k).toIntOrNull()?.let { n to it } } }.toMap()
        firmware.boxChannels = p.stringPropertyNames().filter { it.startsWith("fw.box.") && it.endsWith(".channels") }
            .mapNotNull { k -> k.removePrefix("fw.box.").removeSuffix(".channels").toIntOrNull()?.let { n -> p.getProperty(k).toIntOrNull()?.let { n to it } } }.toMap()
    }

    fun saveSettings() = storage.saveSettings(java.util.Properties().apply {
        setProperty("snap", snapOn.toString()); setProperty("rows", rowMode.name); setProperty("sky", showSky.toString())
        setProperty("countdown", countdownS.toString()); setProperty("audioLatencyMs", audioLatencyMs.toString())
        fire.portPath?.let { setProperty("linkPort", it) }
        setProperty("loraMode", fire.loraMode.name)
        setProperty("strictFireCheck", fire.strictFireCheck.toString())
        setProperty("sounds", fire.soundsOn.toString())
        setProperty("fw.netKey", firmware.netKeyHex); setProperty("fw.wifiCh", firmware.wifiChannel.toString())
        firmware.boxPasskeys.forEach { (n, k) -> setProperty("fw.box.$n.passkey", k.toString()) }
        firmware.boxChannels.forEach { (n, c) -> setProperty("fw.box.$n.channels", c.toString()) }
    })

    // ================================================================ show access
    val openShow: Show? get() = openId?.let { id -> shows.find { it.id == id } }
    val openExtras: DesktopExtras get() = openId?.let { extras[it] } ?: DesktopExtras()

    private var planCacheKey: Show? = null
    private var planCache: Plan? = null
    /** The plan for the open show (cached per show value). */
    val plan: Plan? get() {
        val s = openShow ?: return null
        if (s !== planCacheKey) { planCache = Planner.plan(s); planCacheKey = s }
        return planCache
    }

    fun open(id: String) {
        if (fire.run != null) { message = "A show is running. Stop it first."; return }
        stopPlayback()
        openId = id; tab = EditorTab.TIMELINE
        selection = emptySet(); cursorS = 0.0; scrollS = 0.0; layoutSelection = null
        loadMusicFor(id)
    }

    fun closeShow() {
        if (fire.run != null) { message = "A show is running. Stop it first."; return }
        stopPlayback(); flush(); music?.close(); music = null; openId = null; selection = emptySet()
    }

    // ================================================================ edits
    /** Applies [f] to the open show. Auto channels and layout clean-up run on every change, like the phone. */
    fun edit(recordUndo: Boolean = true, f: (Show) -> Show) {
        val cur = openShow ?: return
        val next = normalise(f(cur))
        if (next == cur) return
        if (recordUndo) pushUndo(cur)
        replace(next)
    }

    /** Call once at the start of a drag; then [edit] with recordUndo = false for every move. */
    fun beginGesture() { openShow?.let(::pushUndo) }

    private fun pushUndo(s: Show) {
        val u = undo.getOrPut(s.id) { ArrayDeque() }
        u.addLast(s); while (u.size > 300) u.removeFirst()
        redo[s.id]?.clear()
        undoVersion++
    }

    private fun normalise(s: Show): Show {
        var n = s.copy(rig = s.rig.copy(boxes = s.rig.boxes.coerceIn(1, 8), boardChannels = s.rig.boardChannels.coerceIn(1, 64)))
        if (n.rig.autoChannels) n = ChannelAssigner.assign(n)
        return n.copy(layout = n.layout.cleaned(n), updatedAt = System.currentTimeMillis())
    }

    private fun replace(s: Show) {
        shows = shows.map { if (it.id == s.id) s else it }
        dirty += s.id
        selection = selection.filter { id -> s.effects.any { it.id == id } }.toSet()
    }

    val canUndo get() = undoVersion >= 0 && openId?.let { undo[it]?.isNotEmpty() } == true
    val canRedo get() = undoVersion >= 0 && openId?.let { redo[it]?.isNotEmpty() } == true

    fun undo() {
        val cur = openShow ?: return
        val prev = undo[cur.id]?.removeLastOrNull() ?: return
        redo.getOrPut(cur.id) { ArrayDeque() }.addLast(cur)
        replace(prev); undoVersion++
    }

    fun redo() {
        val cur = openShow ?: return
        val next = redo[cur.id]?.removeLastOrNull() ?: return
        undo.getOrPut(cur.id) { ArrayDeque() }.addLast(cur)
        replace(next); undoVersion++
    }

    /** Writes changed shows and the vault to disk. Called on a timer and on exit. */
    fun flush() {
        val ids = dirty.toList(); dirty.clear()
        ids.forEach { id -> shows.find { it.id == id }?.let { storage.saveShow(it, extras[id] ?: DesktopExtras()) } }
        if (vaultDirty) { vaultDirty = false; storage.saveVault(vault) }
    }

    // ================================================================ library
    fun newShow(name: String = "New show"): Show {
        val s = Show(name = uniqueName(name))
        shows = listOf(s) + shows; dirty += s.id; flush()
        return s
    }

    fun duplicateShow(id: String) {
        val src = shows.find { it.id == id } ?: return
        val idMap = src.effects.associate { it.id to UUID.randomUUID().toString() }
        val copy = src.copy(
            id = UUID.randomUUID().toString(), name = uniqueName(src.name + " copy"), updatedAt = System.currentTimeMillis(),
            effects = src.effects.map { it.copy(id = idMap.getValue(it.id)) },
            layout = src.layout.copy(effects = src.layout.effects.mapKeys { (k, _) -> idMap[k] ?: k }),
        )
        shows = listOf(copy) + shows
        extras = extras + (copy.id to (extras[id] ?: DesktopExtras()))
        dirty += copy.id; flush()
    }

    fun deleteShow(id: String) {
        if (openId == id) closeShow()
        if (openId == id) return
        shows = shows.filterNot { it.id == id }; extras = extras - id
        undo.remove(id); redo.remove(id); dirty.remove(id)
        storage.deleteShow(id)
    }

    fun importShows(files: List<File>): Int {
        var n = 0
        files.forEach { f ->
            runCatching { storage.importText(f.readText()) }.onSuccess { s ->
                val named = s.copy(name = uniqueName(s.name))
                shows = listOf(named) + shows; dirty += named.id; n++
            }.onFailure { message = "Couldn't read ${f.name}: ${it.message}" }
        }
        val missing = missingVaultItems(vault, shows)
        if (missing.isNotEmpty()) { vault = vault + missing; vaultDirty = true }
        flush()
        return n
    }

    /** Leaves the open show in a USB box for the phone to pick up over Bluetooth. */
    fun sendShowToPhone(d: com.gus.pyroigniter.desktop.firmware.UsbDevice) {
        val s = openShow ?: return
        phone.send(d, s, storage.exportText(s))
    }

    fun exportShow(id: String, file: File) {
        val s = shows.find { it.id == id } ?: return
        file.writeText(storage.exportText(s)); message = "Exported “${s.name}” to ${file.name}"
    }

    private fun uniqueName(base: String): String {
        val names = shows.map { it.name }.toSet()
        if (base !in names) return base
        var i = 2
        while ("$base ($i)" in names) i++
        return "$base ($i)"
    }

    // ================================================================ product catalog
    /** Shows tab: the library, or Products and rigging. */
    var showsPage by mutableStateOf(ShowsPage.LIBRARY)
    var catalog by mutableStateOf<List<com.gus.pyroigniter.desktop.catalog.CatalogItem>>(emptyList()); private set
    private var catalogLoaded = false
    fun loadCatalogOnce() { if (!catalogLoaded) { catalogLoaded = true; catalog = storage.loadCatalog() } }
    private fun saveCatalog() = runCatching { storage.saveCatalog(catalog) }

    /** Imports a supplier / your own product list. Items from the same file name replace the old ones. */
    fun importCatalog(file: java.io.File): com.gus.pyroigniter.desktop.catalog.CatalogImport.Result {
        loadCatalogOnce()
        val r = com.gus.pyroigniter.desktop.catalog.CatalogImport.parse(file.readText(Charsets.UTF_8).let { t ->
            if (t.count { it == '\u0000' } > t.length / 4) file.readText(Charsets.UTF_16) else t }, file.nameWithoutExtension)
        if (r.items.isNotEmpty()) {
            val mine = catalog.filter { it.timedByYou }.associateBy { it.name.lowercase() + "|" + it.partNo }
            catalog = catalog.filterNot { it.source == file.nameWithoutExtension && !it.timedByYou } +
                      r.items.filter { (it.name.lowercase() + "|" + it.partNo) !in mine }
            saveCatalog()
        }
        return r
    }

    fun deleteCatalogSource(source: String) { catalog = catalog.filterNot { it.source == source }; saveCatalog() }

    /** You timed a spare: store your numbers (they win over the list's from now on). */
    fun timeCatalogItem(id: String, delayS: Double, durationS: Double?) {
        catalog = catalog.map { if (it.id == id) it.copy(fuseDelayS = delayS, durationS = durationS ?: it.durationS, timedByYou = true) else it }
        saveCatalog()
    }

    /** Adds the product to your Effects (once); with a show open, also places it at the cursor. */
    fun addFromCatalog(c: com.gus.pyroigniter.desktop.catalog.CatalogItem) {
        val existing = vault.firstOrNull { it.name.equals(c.name, ignoreCase = true) }
        val item = existing ?: c.toVault().also { addVaultItem(it) }
        vaultSelection = item.id
        if (openShow != null) { place(item, cursorS); message = "Added ${c.name} at ${"%.1f".format(cursorS)} s" }
        else message = "${c.name} is in your Effects"
    }

    // ================================================================ vault
    fun usage(itemId: String): Pair<Int, Int> {
        val inShows = shows.filter { s -> s.effects.any { it.itemId == itemId } }
        return inShows.sumOf { s -> s.effects.count { it.itemId == itemId } } to inShows.size
    }

    fun addVaultItem(item: VaultItem) { vault = vault + item; vaultDirty = true; flush(); vaultSelection = item.id }

    /** Updates the product and every placement of it in every show (undo covers the open show). */
    fun updateVaultItem(item: VaultItem) {
        val it2 = item.copy(name = item.name.ifBlank { "Effect" }, updatedAt = System.currentTimeMillis())
        vault = vault.map { if (it.id == it2.id) it2 else it }; vaultDirty = true
        val open = openShow
        shows.filter { s -> s.id != open?.id && s.effects.any { it.itemId == it2.id } }.forEach { s ->
            val n = normalise(s.copy(effects = s.effects.map { e -> if (e.itemId == it2.id) it2.applyTo(e) else e }))
            shows = shows.map { if (it.id == n.id) n else it }; dirty += n.id
        }
        edit { s -> s.copy(effects = s.effects.map { e -> if (e.itemId == it2.id) it2.applyTo(e) else e }) }
        flush()
    }

    fun deleteVaultItem(id: String): Boolean {
        val (n, _) = usage(id)
        if (n > 0) { message = "That product is placed $n× — remove its placements first."; return false }
        vault = vault.filterNot { it.id == id }; vaultDirty = true; flush()
        if (vaultSelection == id) vaultSelection = null
        return true
    }

    // ================================================================ placements
    private fun freeManualSlot(s: Show): Pair<Int, Int> {
        val used = s.effects.map { it.box to it.channel }.toSet()
        for (b in 1..s.rig.boxes) for (c in 1..s.rig.boardChannels) if ((b to c) !in used) return b to c
        return 1 to 1
    }

    /** Places [item] at [atS]; the cursor then jumps to the end of what was placed (like the phone). */
    fun place(item: VaultItem, atS: Double) {
        val s = openShow ?: return
        val (b, c) = freeManualSlot(s)
        val e = item.place(round3(max(0.0, atS)), b, c)
        edit { it.copy(effects = it.effects + e) }
        selection = setOf(e.id)
        if (!playing) cursorS = e.effectTimeS + e.durationS
    }

    fun placeSelectedVaultItemAtCursor() {
        val item = vault.find { it.id == vaultSelection }
        if (item == null) { message = "Pick a product in the Effects list first."; return }
        place(item, cursorS)
    }

    fun deleteSelected() {
        if (selection.isEmpty()) return
        val sel = selection
        edit { s -> s.copy(effects = s.effects.filterNot { it.id in sel }) }
        selection = emptySet()
    }

    /** Moves the selection by [deltaS], keeping every start ≥ 0. */
    fun nudgeSelected(deltaS: Double, recordUndo: Boolean = true) {
        val s = openShow ?: return
        val sel = s.effects.filter { it.id in selection }
        if (sel.isEmpty()) return
        val d = max(deltaS, -sel.minOf { it.effectTimeS })
        edit(recordUndo) { sh -> sh.copy(effects = sh.effects.map { if (it.id in selection) it.copy(effectTimeS = round3(it.effectTimeS + d)) else it }) }
    }

    fun setStart(id: String, t: Double) = edit { s ->
        s.copy(effects = s.effects.map { if (it.id == id) it.copy(effectTimeS = round3(max(0.0, t))) else it })
    }

    /** The effect that starts just before [e] (ties: earlier in the list). */
    fun previousOf(s: Show, e: Effect): Effect? {
        val idx = s.effects.indexOf(e)
        return s.effects.withIndex()
            .filter { (i, o) -> o.id != e.id && (o.effectTimeS < e.effectTimeS || (o.effectTimeS == e.effectTimeS && i < idx)) }
            .maxWithOrNull(compareBy({ it.value.effectTimeS }, { it.index }))?.value
    }

    fun withPrevious(id: String) {
        val s = openShow ?: return; val e = s.effects.find { it.id == id } ?: return
        val p = previousOf(s, e) ?: run { message = "Nothing starts before it."; return }
        setStart(id, p.effectTimeS)
    }

    fun afterPreviousEnds(id: String) {
        val s = openShow ?: return; val e = s.effects.find { it.id == id } ?: return
        val p = previousOf(s, e) ?: run { message = "Nothing starts before it."; return }
        setStart(id, p.effectTimeS + p.durationS)
    }

    /** Copies of the selection, each placed straight after the last selected one ends. */
    fun duplicateSelected() {
        val s = openShow ?: return
        val sel = s.effects.filter { it.id in selection }.sortedBy { it.effectTimeS }
        if (sel.isEmpty()) return
        val start = sel.first().effectTimeS
        val end = sel.maxOf { it.effectTimeS + it.durationS }
        insertCopies(sel, end - start)
    }

    fun copySelected() {
        val s = openShow ?: return
        clipboard = s.effects.filter { it.id in selection }.sortedBy { it.effectTimeS }
        if (clipboard.isNotEmpty()) message = "Copied ${clipboard.size} effect${if (clipboard.size == 1) "" else "s"}"
    }

    fun paste() {
        if (clipboard.isEmpty() || openShow == null) return
        insertCopies(clipboard, cursorS - clipboard.first().effectTimeS)
    }

    private fun insertCopies(src: List<Effect>, shiftS: Double) {
        val s = openShow ?: return
        var (b, c) = freeManualSlot(s)
        val copies = src.map { e ->
            val v = vault.find { it.id == e.itemId }
            val base = v?.applyTo(e) ?: e
            base.copy(id = UUID.randomUUID().toString(), effectTimeS = round3(max(0.0, e.effectTimeS + shiftS)),
                      box = if (s.rig.autoChannels) e.box else b, channel = if (s.rig.autoChannels) e.channel else c)
        }
        edit { it.copy(effects = it.effects + copies) }
        selection = copies.map { it.id }.toSet()
    }

    fun selectAll() { selection = openShow?.effects?.map { it.id }?.toSet() ?: emptySet() }

    fun alignSelectedStarts() {
        val s = openShow ?: return
        val sel = s.effects.filter { it.id in selection }
        if (sel.size < 2) return
        val t = sel.minOf { it.effectTimeS }
        edit { sh -> sh.copy(effects = sh.effects.map { if (it.id in selection) it.copy(effectTimeS = t) else it }) }
    }

    fun setBoxChannel(id: String, box: Int, channel: Int) = edit { s ->
        s.copy(effects = s.effects.map { if (it.id == id) it.copy(box = box, channel = channel) else it })
    }

    fun setManualChannels(manual: Boolean) = edit { it.copy(rig = it.rig.copy(autoChannels = !manual)) }

    fun autoAssignOnce() = edit { ChannelAssigner.assign(it) }

    // ================================================================ music + playback
    private fun loadMusicFor(id: String) {
        music?.close(); music = null
        val path = extras[id]?.musicPath ?: return
        val f = File(path)
        if (!f.exists()) { message = "Music file not found: $path"; return }
        runCatching { music = MusicTrack.load(f) }.onFailure { message = "Couldn't load music: ${it.message}" }
    }

    fun setMusic(file: File?) {
        val id = openId ?: return
        if (fire.run != null) { message = "A show is running. Stop it first."; return }
        stopPlayback()
        music?.close(); music = null
        if (file != null) {
            runCatching { MusicTrack.load(file) }
                .onSuccess { music = it }
                .onFailure { message = "Couldn't load ${file.name}: ${it.message ?: "unsupported format"}"; return }
        }
        extras = extras + (id to (extras[id] ?: DesktopExtras()).copy(musicPath = file?.absolutePath))
        dirty += id; flush()
    }

    fun setMusicOffset(s: Double) {
        val id = openId ?: return
        if (fire.run != null) return
        extras = extras + (id to (extras[id] ?: DesktopExtras()).copy(musicOffsetS = s))
        dirty += id
    }

    /** Last moment worth showing on the timeline / playing to. */
    fun showEndS(): Double {
        val s = openShow ?: return 60.0
        val fx = s.effects.maxOfOrNull { it.effectTimeS + it.durationS } ?: 0.0
        val m = music?.let { it.durationS + openExtras.musicOffsetS } ?: 0.0
        return max(fx, m)
    }

    fun togglePlayback() { if (fire.run != null) return; if (playing) stopPlayback() else playing = true }
    fun stopPlayback() { playing = false; if (fire.run == null && !fire.musicPlaying) music?.stop() }

    // ================================================================ live show (Player tab)
    /** Starts the open show on the boxes together with its music. All checks live in [FireState.startShow]. */
    fun startLiveShow() {
        val s = openShow ?: return; val p = plan ?: return
        stopPlayback()
        fire.startShow(p, s.name, countdownS, music, openExtras.musicOffsetS, audioLatencyMs)
    }

    companion object {
        fun round3(d: Double) = (d * 1000).roundToInt() / 1000.0
        val typeOrder = EffectType.entries
    }
}
