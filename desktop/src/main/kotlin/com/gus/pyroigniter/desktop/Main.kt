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
                Item("Shows tab") { f.panelOpen = false }
                Item("Fire tab", shortcut = KeyShortcut(Key.F, ctrl = true, shift = true)) { f.openPanel(com.gus.pyroigniter.desktop.fire.PanelTab.FIRE) }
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
                    showHelp(state)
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
