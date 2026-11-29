package com.gus.pyroigniter.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.desktop.AppState
import com.gus.pyroigniter.desktop.SettingsSection
import com.gus.pyroigniter.desktop.fire.BoxState
import com.gus.pyroigniter.desktop.fire.FireCheck
import com.gus.pyroigniter.desktop.fire.FireState
import com.gus.pyroigniter.desktop.fire.LinkStatus
import com.gus.pyroigniter.desktop.fire.LoraMode
import com.gus.pyroigniter.desktop.fire.PanelTab
import androidx.compose.foundation.clickable
import com.gus.pyroigniter.desktop.fire.Via
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.material3.OutlinedTextField
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ===================================================================== firing bar
/** Thin strip above every screen: link, boxes, safety, and ABORT whenever anything is live. */
@Composable
fun FireBar(state: AppState) {
    val f = state.fire
    Row(
        Modifier.fillMaxWidth().height(38.dp).background(when { f.testMode -> TestPurple.copy(alpha = 0.35f); f.anyLive -> Color(0xFF3A1414); else -> Color(0xFF0B0D0F) }).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val (dot, text) = when (f.link) {
            LinkStatus.OFF -> Muted to "PyroLink not connected"
            LinkStatus.CONNECTING -> Amber to "PyroLink connecting…"
            LinkStatus.SILENT -> Red to "PyroLink not answering"
            LinkStatus.ONLINE -> Green to "PyroLink online · Wi-Fi ch ${f.wifiChannel} · ${f.boxes.count { it.online }} box(es)"
        }
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(50)).background(dot))
        Text(text, color = Color.White, fontSize = 13.sp)
        if (f.simulated) Badge("DRY RUN", Amber)
        if (f.testMode) Badge("🧪 NO-MATCH TEST", TestPurple)
        if (f.loraUsable && f.loraMode != LoraMode.OFF) Badge(if (f.loraMode == LoraMode.AUTO) "LoRa BACKUP" else "LoRa ONLY", Accent)
        f.boxesOnLora.takeIf { it.isNotEmpty() && f.loraMode == LoraMode.AUTO }?.let { l ->
            Badge("⚠ ${l.joinToString(", ") { "Box ${it.no}" }} ON LoRa", Amber)
        }
        Badge(if (f.safetyOn) "SAFETY ON" else "SAFETY OFF", if (f.safetyOn) Green else Red)
        f.run?.let { Badge("SHOW RUNNING", Red) }
        state.firmware.updateCount.takeIf { it > 0 && f.run == null }?.let {
            Box(Modifier.clickable { f.openPanel(PanelTab.SETTINGS); state.settingsSection = SettingsSection.FIRMWARE }) { Badge("⬆ FIRMWARE UPDATE", Amber) }
        }
        (state.appUpdates.available?.version ?: state.appUpdates.online?.version)?.takeIf { f.run == null }?.let { v ->
            Box(Modifier.clickable { f.openPanel(PanelTab.SETTINGS); state.settingsSection = SettingsSection.APP }) { Badge("⬆ APP UPDATE $v", Accent) }
        }
        Spacer(Modifier.weight(1f))
        OutlinedButton(onClick = { if (f.panelOpen && f.panelTab != PanelTab.SETTINGS) f.panelOpen = false else f.openPanel(if (f.connected) PanelTab.FIRE else PanelTab.CONNECT) },
                       modifier = Modifier.height(30.dp), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)) {
            Text(if (f.panelOpen && f.panelTab != PanelTab.SETTINGS) "Close fire panel" else "Fire panel", fontSize = 12.sp)
        }
        OutlinedButton(onClick = { if (f.panelOpen && f.panelTab == PanelTab.SETTINGS) f.panelOpen = false else f.openPanel(PanelTab.SETTINGS) },
                       modifier = Modifier.height(30.dp), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)) {
            Text("⚙ Settings", fontSize = 12.sp)
        }
        if (f.anyLive) AbortButton(f, small = true)
    }
}

/** Battery icon (fill = charge), volts, %, coloured: green > 50 %, amber 20–50 %, red below 20 % (LOW). */
@Composable
fun BatteryLine(b: BoxState, compact: Boolean = false) {
    val v = b.batteryV
    val pct = b.batPct
    val col = when { v == null -> Muted; pct < 0 -> Color.White; pct < BoxState.LOW_BAT_PCT -> Red; pct <= 50 -> Amber; else -> Green }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(width = 24.dp, height = 12.dp).border(1.5.dp, col, RoundedCornerShape(2.dp)).padding(2.dp)) {
            if (pct > 0) Box(Modifier.fillMaxHeight().fillMaxWidth(pct / 100f).background(col))
        }
        Text(when {
            v == null -> if (compact) "bat --" else "Battery: put the key in to read it" + if (b.batSense == false) " (no sense divider fitted)" else ""
            pct >= 0 -> "%.1f V · %d %%".format(v, pct) + if (pct < BoxState.LOW_BAT_PCT) " LOW" else ""
            else -> "%.1f V".format(v)
        }, color = col, fontSize = if (compact) 12.sp else 13.sp, fontWeight = if (pct in 0 until BoxState.LOW_BAT_PCT) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
fun Badge(text: String, color: Color) {
    Box(Modifier.clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = 0.2f)).border(1.dp, color, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp)) {
        Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

val TestPurple = Color(0xFFB388FF)

/**
 * No-match test mode: run the whole arm → fire / show sequence, with real voltage on the
 * outputs, with nothing connected. Getting in takes the checklist + typed confirmation;
 * the boxes themselves refuse unless every channel reads open, and re-check before every pulse.
 */
@Composable
internal fun TestModePanel(state: AppState) {
    val f = state.fire
    var dialog by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (f.testMode) TestPurple.copy(alpha = 0.18f) else CardBg)
            .border(if (f.testMode) 2.dp else 0.dp, if (f.testMode) TestPurple else Color.Transparent, RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("🧪 No-match test mode", color = if (f.testMode) TestPurple else Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                 modifier = Modifier.weight(1f))
            if (f.testMode) Button(onClick = { f.endTestMode() }, colors = ButtonDefaults.buttonColors(containerColor = TestPurple, contentColor = Color.Black)) { Text("End test") }
            else OutlinedButton(onClick = { dialog = true }, enabled = f.testModeBlocker() == null) { Text("Start no-match test…") }
        }
        if (f.testMode) {
            Text("ACTIVE: arming, single channels and shows will put real firing voltage on the outputs with NOTHING connected. " +
                 "Every box re-checks that all its channels are open before every pulse and stops everything if one isn't.",
                 color = TestPurple, fontSize = 13.sp)
        } else {
            Text("Runs the full sequence (arm, hold-to-fire, show countdown and cues) with voltage on the outputs and no matches connected, " +
                 "to check wiring with a meter or LED. The continuity requirement is reversed: every channel on every box must read OPEN.",
                 color = Muted, fontSize = 12.sp)
            f.testModeBlocker()?.let { Text(it, color = Amber, fontSize = 12.sp) }
        }
    }
    if (dialog) TestModeDialog(state) { dialog = false }
}

@Composable
private fun TestModeDialog(state: AppState, onClose: () -> Unit) {
    val f = state.fire
    var c1 by remember { mutableStateOf(false) }
    var c2 by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    DisposableEffect(Unit) { state.dialogsOpen++; onDispose { state.dialogsOpen = (state.dialogsOpen - 1).coerceAtLeast(0) } }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Start no-match test?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.width(460.dp)) {
                Text("Firing voltage will be put on the outputs of ${f.boxes.count { it.online }} box(es). Nothing may be connected to any of them.")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(c1, onCheckedChange = { c1 = it })
                    Text("I have physically disconnected every e-match from every box.")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(c2, onCheckedChange = { c2 = it })
                    Text("No firing leads or clips are touching each other, a person, or anything that could ignite.")
                }
                OutlinedTextField(typed, { typed = it }, singleLine = true, label = { Text("Type NO MATCHES to confirm") })
                Text("Each box will also refuse unless every one of its channels reads open with the key in.", color = Muted, fontSize = 12.sp)
            }
        },
        confirmButton = {
            Button(onClick = { f.startTestMode(); onClose() }, enabled = c1 && c2 && typed.trim() == "NO MATCHES",
                   colors = ButtonDefaults.buttonColors(containerColor = TestPurple, contentColor = Color.Black)) { Text("Start test mode") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable
fun AbortButton(f: FireState, small: Boolean = false, modifier: Modifier = Modifier) {
    Button(
        onClick = { f.abortAll() },
        colors = ButtonDefaults.buttonColors(containerColor = Red, contentColor = Color.White),
        modifier = modifier.height(if (small) 30.dp else 64.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
    ) { Text(if (small) "ABORT  (Esc)" else "ABORT ALL  (Esc)", fontWeight = FontWeight.Bold, fontSize = if (small) 12.sp else 20.sp) }
}

// ===================================================================== fire panel
/** The panel: Connect · Fire · Settings tabs. Fire stays clean: safety, test mode, boxes, log. */
@Composable
fun FireScreen(state: AppState) {
    val f = state.fire
    Column(Modifier.fillMaxSize().background(Bg).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PanelTab.entries.forEach { t ->
                val on = f.panelTab == t
                Box(Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) (if (t == PanelTab.FIRE) Red else Accent).copy(alpha = 0.25f) else CardBg)
                        .border(1.dp, if (on) (if (t == PanelTab.FIRE) Red else Accent) else Line, RoundedCornerShape(8.dp))
                        .clickable { f.panelTab = t }.padding(horizontal = 18.dp, vertical = 8.dp)) {
                    Text(t.label + when (t) {
                        PanelTab.SETTINGS -> state.firmware.updateCount.takeIf { it > 0 }?.let { "  ⬆$it" } ?: ""
                        PanelTab.CONNECT -> if (f.connected) "  ●" else ""
                        else -> ""
                    }, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { f.panelOpen = false }) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
        }
        Box(Modifier.weight(1f)) {
            when (f.panelTab) {
                PanelTab.CONNECT -> ConnectTab(state)
                PanelTab.FIRE -> FireTab(state)
                PanelTab.SETTINGS -> SettingsTab(state)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FireTab(state: AppState) {
    val f = state.fire
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!f.connected) Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(if (f.link == LinkStatus.OFF) "Not connected to a PyroLink." else "PyroLink: ${f.link.name.lowercase()}…",
                         color = Amber, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Button(onClick = { f.panelTab = PanelTab.CONNECT }) { Text("Connect…") }
                }
            }
            SafetyPanel(f)
            TestModePanel(state)
            if (f.boxes.isEmpty() && f.connected) Panel {
                Text("No boxes heard yet. Power them on (firmware v4, same network key and Wi-Fi channel as the PyroLink).", color = Muted, fontSize = 13.sp)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                f.boxes.forEach { BoxCard(f, it) }
            }
        }
        LogPanel(f, Modifier.width(380.dp).fillMaxHeight())
    }
}

@Composable
internal fun ConnectionPanel(state: AppState) {
    val f = state.fire
    var menu by remember { mutableStateOf(false) }
    Panel {
        SectionTitle("PyroLink USB radio")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box {
                OutlinedButton(onClick = { f.refreshPorts(); menu = true }, enabled = f.run == null) {
                    Text(f.portPath ?: "Pick serial port", fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                }
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    if (f.ports.isEmpty()) DropdownMenuItem(text = { Text("No serial ports found — plug the PyroLink in") }, onClick = { menu = false })
                    f.ports.forEach { p ->
                        DropdownMenuItem(text = { Text(p.label + if (p.looksLikeEsp32) "  ★" else "") }, onClick = { f.portPath = p.path; menu = false; state.saveSettings() })
                    }
                }
            }
            IconButton(onClick = { f.refreshPorts() }) { Icon(Icons.Filled.Refresh, "Refresh ports", tint = Color.White) }
            if (f.link == LinkStatus.OFF)
                Button(onClick = { f.connect(); state.saveSettings() }, enabled = f.portPath != null) { Text("Connect") }
            else
                OutlinedButton(onClick = { f.disconnect() }, enabled = f.run == null) { Text("Disconnect") }
            Spacer(Modifier.width(16.dp))
            OutlinedButton(onClick = { f.connectSimulator(2) }, enabled = f.run == null) { Text("Dry run (2 simulated boxes)") }
        }
        Text("Plug the PyroLink ESP32 into this computer. It reaches every v4 box over 2.4 GHz. " +
             "Its PRG/BOOT button is a hardware ABORT for every box.", color = Muted, fontSize = 12.sp)
    }
}

/** ESP-NOW only / Auto LoRa backup / LoRa only. Turning LoRa on asks about the antennas first. */
@Composable
internal fun RadioPanel(state: AppState) {
    val f = state.fire
    var confirm by remember { mutableStateOf<LoraMode?>(null) }
    Panel {
        SectionTitle("LoRa backup (915 MHz)")
        when {
            !f.connected -> Text("Connect the PyroLink to see the LoRa options. LoRa needs a Heltec V3 PyroLink and Heltec V3 boxes; " +
                                 "ESP32 DevKit boards have no LoRa radio.", color = Muted, fontSize = 12.sp)
            !f.loraAvailable -> Text("This PyroLink has no LoRa radio (ESP32 DevKit, or its LoRa radio didn't start), so every box uses " +
                                     "ESP-NOW only. Use a Heltec V3 as the PyroLink for the LoRa backup.", color = Muted, fontSize = 12.sp)
            else -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    LoraMode.entries.forEach { m ->
                        Pill(m.label, selected = f.loraMode == m, enabled = !f.anyLive) {
                            if (m == f.loraMode) return@Pill
                            if (m == LoraMode.OFF) { if (f.setLoraMode(m)) state.saveSettings() } else confirm = m
                        }
                    }
                }
                Text(when (f.loraMode) {
                    LoraMode.OFF -> "Boxes use ESP-NOW only."
                    LoraMode.AUTO -> "Boxes use ESP-NOW while it's strong. If a box's ESP-NOW drops or gets weak, that box moves to LoRa " +
                                     "automatically (you get a warning) and moves back when ESP-NOW recovers. Everything works on LoRa: " +
                                     "arming, single channels, shows and abort; it's just slower (~0.1–0.2 s per command)."
                    LoraMode.ON -> "Every LoRa box is controlled over LoRa (range testing, or a site too big for ESP-NOW)."
                }, color = Muted, fontSize = 12.sp)
                val online = f.boxes.filter { it.online }
                val withLora = online.filter { it.hasLora }
                val without = online.filter { it.noLora }
                if (online.isNotEmpty()) Text(
                    (if (withLora.isEmpty()) "None of the linked boxes has LoRa, so the backup covers nothing."
                     else "Covers: " + withLora.joinToString { it.label }) +
                    (if (without.isNotEmpty()) " · ESP-NOW only (no LoRa radio): " + without.joinToString { it.label } else ""),
                    color = if (without.isNotEmpty() && f.loraMode != LoraMode.OFF) Amber else Muted, fontSize = 12.sp)
                Text("Only boxes that report a working LoRa radio (Heltec V3) ever move to LoRa. Can't be changed while anything is armed.",
                     color = Muted, fontSize = 11.sp)
            }
        }
    }
    confirm?.let { m ->
        var ok by remember { mutableStateOf(false) }
        DisposableEffect(Unit) { state.dialogsOpen++; onDispose { state.dialogsOpen = (state.dialogsOpen - 1).coerceAtLeast(0) } }
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Turn on LoRa (${m.label})?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("The PyroLink and the boxes will transmit on 915 MHz. A LoRa radio that transmits without its antenna can be damaged.")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(ok, onCheckedChange = { ok = it })
                        Text("Every board (PyroLink and every box) has its 915 MHz antenna attached.")
                    }
                }
            },
            confirmButton = { Button(onClick = { if (f.setLoraMode(m)) state.saveSettings(); confirm = null }, enabled = ok) { Text("Turn on") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}

/** Post-fire continuity rule. Off = report only; on = a fired channel that keeps continuity is a FAIL. */
@Composable
internal fun FireCheckPanel(state: AppState) {
    val f = state.fire
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(checked = f.strictFireCheck, onCheckedChange = { f.strictFireCheck = it; state.saveSettings() }, enabled = f.run == null)
            Column(Modifier.weight(1f)) {
                Text(if (f.strictFireCheck) "Post-fire check: STRICT — continuity after firing = FAIL" else "Post-fire check: report only",
                     color = if (f.strictFireCheck) Amber else Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text("After every real pulse the box watches that channel for ~1.5 s. Continuity lost = ✓ confirmed. " +
                     "MJG matches are made to fire in series and often stay closed after a good ignition, so by default a " +
                     "closed channel is only a warning. Strict: it's a FAIL, and during a show that box is aborted " +
                     "(the other boxes carry on). Can't be changed during a show.", color = Muted, fontSize = 12.sp)
            }
        }
    }
}

@Composable
internal fun SafetyPanel(f: FireState) {
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(
                checked = !f.safetyOn, onCheckedChange = { f.setSafety(!it) },
                colors = SwitchDefaults.colors(checkedTrackColor = Red, uncheckedTrackColor = Green.copy(alpha = 0.5f)),
            )
            Column(Modifier.weight(1f)) {
                Text(if (f.safetyOn) "SAFETY ON — nothing can be armed" else "SAFETY OFF — boxes can be armed and fired",
                     color = if (f.safetyOn) Green else Red, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text("Turning safety back on disarms every box this app armed. Any problem turns it on by itself.", color = Muted, fontSize = 12.sp)
            }
            if (f.anyLive) AbortButton(f, small = true)
        }
    }
}

@Composable
private fun BoxCard(f: FireState, b: BoxState) {
    val board = b.board
    Column(
        Modifier.width(360.dp).clip(RoundedCornerShape(12.dp)).background(CardBg)
            .border(2.dp, when { b.armed -> Red; board.showActive -> Red; !b.fresh() -> Line; else -> Color.Transparent }, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(b.label, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Badge(if (!b.online) "OFFLINE" else if (!b.fresh()) "STALE" else board.state,
                  when { !b.online || !b.fresh() -> Muted; board.state == "SAFE" -> Green; else -> Red })
            if (board.live && board.phoneOwns) Badge("PHONE", Amber)
            if (board.testMode) Badge("TEST", TestPurple)
            if (board.checking) Badge("KEY CHECK", Accent)
            if (b.online && b.via == Via.LORA) Badge("LoRa", Amber)
            Spacer(Modifier.weight(1f))
            Text(if (b.via == Via.LORA) "LoRa ${b.loraRssi} dBm · SNR ${b.loraSnr}" else "${b.rssi} dBm", color = Muted, fontSize = 12.sp)
        }
        if (b.online && b.via == Via.LORA && f.loraMode == LoraMode.AUTO)
            Text("ESP-NOW lost or weak: on LoRa backup. Commands take ~0.1–0.2 s.", color = Amber, fontSize = 12.sp)
        if (b.online && b.noLora && f.loraUsable && f.loraMode != LoraMode.OFF)
            Text("No LoRa radio on this box: ESP-NOW only, no backup if it drops.", color = Amber, fontSize = 12.sp)
        if (board.testMode && !f.testMode && !board.live)
            OutlinedButton(onClick = { f.clearBoxTestMode(b.no) }) { Text("Take this box out of test mode") }
        if ((f.testMode || board.testMode) && board.contMask != 0L) {
            val chs = (1..16).filter { (board.contMask shr (it - 1)) and 1L == 1L }
            Text("⚠ Continuity on ch ${chs.joinToString(", ")}: something is connected. Disconnect it — the box won't test-fire.", color = Red, fontSize = 12.sp)
        }
        if (f.simulated) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(b.no in f.simOutOfRange, onCheckedChange = { f.dryRunOutOfRange(b.no, it) })
                Text("Dry run: out of ESP-NOW range", color = Muted, fontSize = 12.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(b.no !in f.simNoMatches, onCheckedChange = { f.dryRunMatches(b.no, it) })
                Text("Dry run: matches connected", color = Muted, fontSize = 12.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(b.no in f.simStayClosed, onCheckedChange = { f.dryRunStayClosed(b.no, it) })
                Text("Dry run: fired matches stay closed", color = Muted, fontSize = 12.sp)
            }
        }
        BatteryLine(b)
        Text("Key ${if (board.keyIn) "IN" else "OUT"} · %s · %s%s".format(
             b.release?.let { "fw $it" } ?: "fw ${board.fw}",
             when (b.hw) { "heltec_v3" -> "Heltec V3"; "devkit" -> "DevKit"; else -> "board ?" } +
                 when (b.loraCap) { 1 -> " · LoRa ✓"; 0 -> " · no LoRa"; else -> "" },
             if (board.state == "ARMED" && board.armLeftMs > 0) " · auto-disarm in ${board.armLeftMs / 1000} s" else ""),
             color = if (board.keyIn) Color.White else Muted, fontSize = 13.sp)
        // channels: hold to fire
        val n = board.channels.takeIf { it > 0 } ?: 8
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (1..n).take(8).forEach { ch -> ChannelButton(f, b, ch) }
        }
        if (n > 8) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { (9..n).forEach { ch -> ChannelButton(f, b, ch) } }
        if (b.checks.isNotEmpty()) FireResults(f, b)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (b.token == null)
                Button(onClick = { f.arm(b.no) }, enabled = b.canArm(f.safetyOn, f.uploading, f.testMode),
                       colors = ButtonDefaults.buttonColors(containerColor = Red)) { Text("ARM") }
            else
                Button(onClick = { f.disarm(b.no) }, colors = ButtonDefaults.buttonColors(containerColor = Green)) { Text("DISARM") }
            Text(when { b.token != null && f.testMode -> "TEST: hold a channel to energize it (nothing connected)"
                        b.token != null -> "Hold a channel to fire it"
                        else -> "Filled = continuity" }, color = if (f.testMode) TestPurple else Muted, fontSize = 12.sp)
        }
        if (b.token == null) {
            val failing = b.armChecks(f.safetyOn, f.testMode).filter { !it.second }
            if (failing.isNotEmpty()) Text("To arm: " + failing.joinToString(" · ") { it.first }, color = Amber, fontSize = 12.sp)
        }
    }
}

/** One line per box: how each fired channel's post-fire check came out. */
@Composable
private fun FireResults(f: FireState, b: BoxState) {
    val parts = b.checks.toSortedMap().map { (ch, c) ->
        when (c) {
            FireCheck.PENDING -> "ch $ch checking…"
            FireCheck.CONFIRMED -> "ch $ch ✓ fired"
            FireCheck.CLOSED -> if (f.strictFireCheck) "ch $ch ✗ FAIL (still closed)" else "ch $ch ⚠ still closed"
            FireCheck.UNKNOWN -> "ch $ch ? no check"
        }
    }
    val bad = b.checks.values.any { it == FireCheck.CLOSED && f.strictFireCheck }
    Text(parts.joinToString(" · "), color = if (bad) Red else if (b.checks.values.all { it == FireCheck.CONFIRMED }) Green else Amber, fontSize = 12.sp)
}

@Composable
private fun ChannelButton(f: FireState, b: BoxState, ch: Int) {
    val cont = b.board.cont(ch)
    val fired = ch in b.fired
    val can = b.canFire(ch, f.safetyOn, f.testMode)
    val check = b.checks[ch]
    HoldButton(
        label = when (check) { FireCheck.CONFIRMED -> "$ch✓"; FireCheck.CLOSED -> if (f.strictFireCheck) "$ch✗" else "$ch?"; FireCheck.UNKNOWN -> "$ch?"; else -> "$ch" },
        enabled = can, holdMs = 700,
        fill = when { check == FireCheck.CLOSED && f.strictFireCheck -> Red; fired -> Amber; cont && f.testMode -> Red; cont -> Green; f.testMode && can -> TestPurple; else -> CardBg2 },
        onFire = { f.fire(b.no, ch) },
    )
}

/** Press and HOLD to fire; letting go early cancels. Fires once per hold. */
@Composable
fun HoldButton(label: String, enabled: Boolean, fill: Color, holdMs: Long = 700, size: Int = 36, onFire: () -> Unit) {
    var progress by remember { mutableStateOf(0f) }
    val scope = rememberCoroutineScope()
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape(8.dp)).background(fill.copy(alpha = if (enabled) 0.9f else 0.35f))
            .border(2.dp, if (enabled) Red else Line, RoundedCornerShape(8.dp))
            .pointerInput(enabled) {
                awaitEachGesture {
                    awaitFirstDown()
                    if (!enabled) return@awaitEachGesture
                    var job: Job? = null
                    job = scope.launch {
                        val t0 = System.nanoTime()
                        while (true) {
                            progress = ((System.nanoTime() - t0) / 1e6f / holdMs).coerceAtMost(1f)
                            if (progress >= 1f) { onFire(); break }
                            delay(16)
                        }
                    }
                    waitForUpOrCancellation()
                    job.cancel(); progress = 0f
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (progress > 0f) Box(Modifier.fillMaxWidth().fillMaxHeight(progress).align(Alignment.BottomCenter).background(Red))
        Text(label, color = if (enabled || fill != CardBg2) Color.Black else Muted, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
}

@Composable
fun LogPanel(f: FireState, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(CardBg).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionTitle("Log")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(f.log) { e ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${e.time}  ${e.text}", color = when { "✗" in e.text -> Red; e.warn -> Amber; e.text.startsWith("✓") -> Green; else -> Color.White },
                         fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f, fill = false))
                    if (e.count > 1) Badge("×${e.count}", Accent)
                }
            }
        }
    }
}
