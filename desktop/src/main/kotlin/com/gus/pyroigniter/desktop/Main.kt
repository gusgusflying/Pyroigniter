package com.gus.pyroigniter.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.KeyShortcut
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.MenuBar
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.gus.pyroigniter.desktop.fire.LinkStatus
import com.gus.pyroigniter.desktop.ui.App
import com.gus.pyroigniter.desktop.ui.exportShow
import com.gus.pyroigniter.desktop.ui.importShows
import com.gus.pyroigniter.desktop.ui.openInBrowser
import com.gus.pyroigniter.desktop.ui.printCueSheet
import java.awt.Desktop
import java.io.File

fun main() = application {
    // Splash first (it appears at once); the main window opens when it's done.
    var splash by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(System.getProperty("pyro.noSplash") == null) }
    if (splash) {
        Window(
            onCloseRequest = { splash = false },
            title = "PyroIgniter",
            state = androidx.compose.ui.window.rememberWindowState(
                size = DpSize(380.dp, 360.dp), position = androidx.compose.ui.window.WindowPosition(androidx.compose.ui.Alignment.Center)),
            undecorated = true, transparent = true, resizable = false, alwaysOnTop = true,
        ) {
            com.gus.pyroigniter.desktop.ui.SplashScreen { splash = false }
        }
        return@application
    }
    val state = androidx.compose.runtime.remember { AppState() }
    val win = rememberWindowState(size = DpSize(1440.dp, 900.dp))
    // Closing the window (or quitting) always makes every box safe first.
    fun quit() { state.fire.shutdown(); state.stopPlayback(); state.flush(); exitApplication() }
    Window(
        onCloseRequest = ::quit,
        title = "PyroIgniter" + (state.openShow?.let { " · ${it.name}" } ?: "") + if (state.fire.run != null) " · SHOW RUNNING" else "",
        state = win,
        onPreviewKeyEvent = { handleKey(state, it) },
    ) {
        FileDialogs.owner = window
        val open = state.openShow != null
        val f = state.fire
        MenuBar {
            Menu("File") {
                Item("New show", shortcut = KeyShortcut(Key.N, ctrl = true)) { state.open(state.newShow().id) }
                Item("Import show…", shortcut = KeyShortcut(Key.O, ctrl = true)) { importShows(state) }
                Item("Send show to phone (through a USB box)…", enabled = open) { state.phone.dialogOpen = true }
                Item("Export show for the phone…", enabled = open) { state.openShow?.let { exportShow(state, it) } }
                Separator()
                Item("Printable cue sheet…", enabled = open, shortcut = KeyShortcut(Key.P, ctrl = true)) { printCueSheet(state) }
                Item("Export cue sheet (CSV)…", enabled = open) {
                    val s = state.openShow; val p = state.plan
                    if (s != null && p != null) FileDialogs.save("Export cue sheet (CSV)", FileDialogs.safeFileName(s.name) + " cue sheet.csv", "csv")
                        ?.let { it.writeText(Exports.cueSheetCsv(s, p)); state.message = "Saved ${it.name}" }
                }
                Separator()
                Item("Open library folder") { runCatching { Desktop.getDesktop().open(state.storage.root) } }
                Item("Close show", enabled = open && f.run == null) { state.closeShow() }
                Item("Quit", shortcut = KeyShortcut(Key.Q, ctrl = true)) { quit() }
            }
            Menu("Edit", enabled = open) {
                Item("Undo   Ctrl+Z", enabled = state.canUndo) { state.undo() }
                Item("Redo   Ctrl+Y", enabled = state.canRedo) { state.redo() }
                Separator()
                Item("Copy   Ctrl+C", enabled = state.selection.isNotEmpty()) { state.copySelected() }
                Item("Paste at cursor   Ctrl+V") { state.paste() }
                Item("Duplicate after   Ctrl+D", enabled = state.selection.isNotEmpty()) { state.duplicateSelected() }
                Item("Delete   Del", enabled = state.selection.isNotEmpty()) { state.deleteSelected() }
                Item("Select all   Ctrl+A") { state.selectAll() }
                Item("Line up starts", enabled = state.selection.size > 1) { state.alignSelectedStarts() }
            }
            Menu("View", enabled = open) {
                EditorTab.entries.forEachIndexed { i, t -> Item("${t.label}   Ctrl+${i + 1}") { state.tab = t } }
                Separator()
                CheckboxItem("Snap to effects", state.snapOn) { state.snapOn = it; state.saveSettings() }
                CheckboxItem("Rows by channel", state.rowMode == RowMode.CHANNEL) {
                    state.rowMode = if (it) RowMode.CHANNEL else RowMode.PACKED; state.saveSettings()
                }
                CheckboxItem("Sky preview", state.showSky) { state.showSky = it; state.saveSettings() }
            }
            Menu("Show", enabled = open) {
                Item("Show and rig settings") { state.selection = emptySet(); state.tab = EditorTab.TIMELINE }
                CheckboxItem("Pick channels manually", state.openShow?.rig?.autoChannels == false) { state.setManualChannels(it) }
                Item("Auto-assign channels once", enabled = state.openShow?.rig?.autoChannels == false) { state.autoAssignOnce() }
                Separator()
                Item("Auto-place site layout") { state.edit { it.copy(layout = it.layout.autoPlace(it)) } }
            }
            Menu("Firing") {
                Item("Fire panel", shortcut = KeyShortcut(Key.F, ctrl = true, shift = true)) {
                    if (f.panelOpen && f.panelTab != com.gus.pyroigniter.desktop.fire.PanelTab.SETTINGS) f.panelOpen = false
                    else f.openPanel(if (f.connected) com.gus.pyroigniter.desktop.fire.PanelTab.FIRE else com.gus.pyroigniter.desktop.fire.PanelTab.CONNECT)
                }
                Item("Settings", shortcut = KeyShortcut(Key.Comma, ctrl = true)) { f.openPanel(com.gus.pyroigniter.desktop.fire.PanelTab.SETTINGS) }
                Item("Player", enabled = open) { f.panelOpen = false; state.tab = EditorTab.PLAYER }
                Separator()
                if (f.link == LinkStatus.OFF) Item("Connect PyroLink (${f.portPath ?: "pick a port"})", enabled = f.portPath != null) { f.connect(); state.saveSettings() }
                else Item("Disconnect PyroLink", enabled = f.run == null) { f.disconnect() }
                Separator()
                CheckboxItem("Safety ON", f.safetyOn) { f.setSafety(it) }
                Item("ABORT ALL   Esc") { f.abortAll() }
            }
            Menu("Help") {
                Item("How the planner and firing work") {
                    val file = File.createTempFile("pyroigniter-help", ".html")
                    file.writeText(HELP_HTML); openInBrowser(state, file)
                }
            }
        }
        App(state)
    }
}

/** Window-wide shortcuts. They step aside while you type in a field or a dialog is open — except ABORT. */
private fun handleKey(state: AppState, e: KeyEvent): Boolean {
    if (e.type != KeyEventType.KeyDown) return false
    // Esc stops everything whenever anything is live, wherever the focus is.
    if (e.key == Key.Escape && state.fire.anyLive) { state.fire.abortAll("Esc pressed"); return true }
    val ctrl = e.isCtrlPressed || e.isMetaPressed
    if (ctrl) when (e.key) {      // tab switching works everywhere in the editor
        Key.One -> { if (state.openShow != null) state.tab = EditorTab.TIMELINE; return true }
        Key.Two -> { if (state.openShow != null) state.tab = EditorTab.PLAN; return true }
        Key.Three -> { if (state.openShow != null) state.tab = EditorTab.SITE; return true }
        Key.Four -> { if (state.openShow != null) state.tab = EditorTab.PLAYER; return true }
        else -> {}
    }
    if (state.shortcutsBlocked || state.openShow == null || state.fire.panelOpen) return false
    val onTimeline = state.tab == EditorTab.TIMELINE
    return when {
        ctrl && e.key == Key.Z && !e.isShiftPressed -> { state.undo(); true }
        ctrl && (e.key == Key.Y || (e.key == Key.Z && e.isShiftPressed)) -> { state.redo(); true }
        !onTimeline -> false
        ctrl && e.key == Key.A -> { state.selectAll(); true }
        ctrl && e.key == Key.C -> { state.copySelected(); true }
        ctrl && e.key == Key.V -> { state.paste(); true }
        ctrl && e.key == Key.D -> { state.duplicateSelected(); true }
        ctrl -> false
        e.key == Key.Spacebar -> { state.togglePlayback(); true }
        e.key == Key.Delete || e.key == Key.Backspace -> { state.deleteSelected(); true }
        e.key == Key.DirectionLeft -> { if (state.selection.isNotEmpty()) state.nudgeSelected(if (e.isShiftPressed) -1.0 else -0.1)
                                        else state.cursorS = (state.cursorS - if (e.isShiftPressed) 1.0 else 0.1).coerceAtLeast(0.0); true }
        e.key == Key.DirectionRight -> { if (state.selection.isNotEmpty()) state.nudgeSelected(if (e.isShiftPressed) 1.0 else 0.1)
                                         else state.cursorS += if (e.isShiftPressed) 1.0 else 0.1; true }
        e.key == Key.P || e.key == Key.Enter -> { state.placeSelectedVaultItemAtCursor(); true }
        e.key == Key.Home -> { state.cursorS = 0.0; state.scrollS = -0.5; true }
        e.key == Key.MoveEnd -> { state.cursorS = state.showEndS(); true }
        e.key == Key.Escape -> { state.selection = emptySet(); state.vaultSelection = null; true }
        else -> false
    }
}

private val HELP_HTML = """<!DOCTYPE html><html><head><meta charset="utf-8"><title>PyroIgniter help</title>
<style>body{font:14px/1.5 system-ui,Segoe UI,Arial;max-width:760px;margin:30px auto;padding:0 16px}code{background:#eee;padding:1px 4px}</style></head><body>
<h1>PyroIgniter (desktop)</h1>
<p>Plan shows, fire single channels, and run shows in time with their music. The desktop reaches the boxes through a
<b>PyroLink</b>: an ESP32 plugged in over USB that talks to every v4 box over 2.4 GHz. The phone app still works with
the same boxes over Bluetooth; whichever one arms a box controls it until it is safe again.</p>
<h2>Running a show with music</h2>
<ol><li>Plug in the PyroLink, open <b>Firing → Fire panel</b>, pick its serial port and Connect. Your boxes appear within a second or two.</li>
<li>Open the show and go to the <b>Player</b> tab (<code>Ctrl+4</code>). Check the music track and "Music starts at show time" (set on the Timeline).</li>
<li><b>Upload</b> → turn <b>Safety off</b> → <b>Arm</b> → <b>Start show</b> and confirm the area is clear.</li>
<li>The countdown runs on every box. The music starts at the planned point, and from then on the PyroLink's clock follows the music:
every box gets the clock 20 times a second and reports back how far off it was (the timing check).</li></ol>
<p><b>Esc</b>, the red <b>ABORT</b> button, or the PyroLink's own PRG/BOOT button stop every box at once. If this program
closes, hangs or the USB cable comes out, the PyroLink tells every box within 3 s and they disarm.</p>
<h2>Speaker delay</h2><p>Bluetooth speakers play 150–250 ms late. Set the Player's speaker delay so the cues match what you hear. Wired speakers: 0.</p>
<h2>How the planner thinks</h2>
<ul><li><b>Effect starts at</b>: when you want it to go off (show clock).</li>
<li><b>Built-in fuse time</b>: the item's own fuse, from lighting to effect. Time a spare of the same product.</li>
<li><b>Fire time</b> of a channel = the earliest (effect time − built-in fuse) among its effects.</li>
<li>Later effects on the same channel are chained with delay fuse: cut length = (light time − fire time) ÷ burn rate + splice allowance.</li>
<li>If the opener must be lit before show time 0, the board clock is shifted so T=0 is the first cue.</li>
<li>Each box fires no more than 4 channels at once (fuse guard); extra cues fire up to 0.5 s late and are flagged.</li></ul>
<p>Set the burn rate from a test burn of your own roll. Every timing in the plan depends on it.</p>
<h2>Timeline</h2>
<ul><li>Drag a product from Effects onto the timeline, double-click it, or pick it and press <code>P</code> (also works while the music plays, to place on the beat).</li>
<li><code>Space</code> play/stop · <code>←/→</code> nudge 0.1 s (<code>Shift</code> 1 s) · <code>Del</code> delete · <code>Ctrl+D</code> duplicate · <code>Ctrl+C/V</code> copy/paste at cursor · <code>Ctrl+Z/Y</code> undo/redo · <code>Ctrl+scroll</code> zoom.</li></ul>
</body></html>"""
