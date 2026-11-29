package com.gus.pyroigniter.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.BleManager
import com.gus.pyroigniter.BoxState
import com.gus.pyroigniter.IgniterViewModel
import com.gus.pyroigniter.UiState

private const val CHANNEL_HOLD_MS = 1500

private enum class FireMode(val label: String) { SINGLE("Single channel"), GRID("All channels"), COUNTDOWN("Countdown fire") }
private const val COUNTDOWN_HOLD_MS = 2000

@Composable
fun FireTab(ui: UiState, vm: IgniterViewModel, onScan: () -> Unit) {
    var modeName by rememberSaveable { mutableStateOf(FireMode.SINGLE.name) }
    val mode = FireMode.valueOf(modeName)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ConnectPanel(ui, vm, onScan)

        if (ui.boxes.isNotEmpty()) {
            if (ui.duplicateNumbers.isNotEmpty()) Panel {
                Text("⚠ Two boxes are set to Box ${ui.duplicateNumbers.joinToString()}. Tap ••• on one to renumber it.",
                     color = Amber, fontSize = 14.sp)
            }
            SafetySwitch(ui.safetyOn, enabled = true, onChange = vm::setSafety)
            if (ui.anyLive) {
                Button(onClick = vm::disarmAll, modifier = Modifier.fillMaxWidth().height(56.dp),
                       colors = ButtonDefaults.buttonColors(containerColor = Green)) {
                    Text("DISARM ALL", fontSize = 20.sp, fontWeight = FontWeight.Black)
                }
            }

            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FireMode.entries.forEach { m ->
                    Chip(m.label, mode == m, enabled = !ui.anyShowActive) {
                        if (m != FireMode.COUNTDOWN) vm.clearCountdownSelection()
                        modeName = m.name
                    }
                }
            }
            if (mode == FireMode.COUNTDOWN) CountdownFirePanel(ui, vm)

            ui.boxes.forEach { b -> BoxCard(ui, b, vm, mode) }
        }
        EventLog(ui.log)
    }
}

// --------------------------------------------------------------- connect
@Composable
private fun ConnectPanel(ui: UiState, vm: IgniterViewModel, onScan: () -> Unit) {
    if (ui.dryRun) {
        Panel {
            SectionTitle("Dry run")
            Text("These boxes are simulated: key in, every channel connected, nothing real fires. " +
                 "Turn Dry run off from the ⋮ menu to scan for real boxes.", color = DryRunLight, fontSize = 13.sp)
        }
        return
    }
    var open by remember { mutableStateOf(false) }
    val expanded = ui.boxes.isEmpty() || open || ui.scanning
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                SectionTitle(if (ui.boxes.isEmpty()) "Connect firing boxes" else "Add another box")
                if (!expanded) Text("${ui.connectedBoxes.size} connected", color = Muted, fontSize = 12.sp)
            }
            if (ui.scanning) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 3.dp)
            HSpace(8.dp)
            Button(onClick = { open = true; if (ui.scanning) vm.stopScan() else onScan() }, enabled = !ui.anyShowActive) {
                Text(if (ui.scanning) "Stop" else "Scan")
            }
        }
        if (expanded) {
            if (ui.devices.isEmpty() && ui.scanning) Text("Power the boxes on and keep them close.", color = Muted, fontSize = 13.sp)
            ui.devices.forEach { d ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Bg)
                        .clickable { vm.connect(d) }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BoxBadge(BleManager.boxNumberFromName(d.name) ?: 0)
                    HSpace(10.dp)
                    Column(Modifier.weight(1f)) {
                        Text(d.name, color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text("${d.type.label} · ${d.rssi} dBm", color = Muted, fontSize = 12.sp)
                    }
                    Text("Connect", color = Accent, fontWeight = FontWeight.SemiBold)
                }
            }
            Text("Name each box with its number at the end (PyroIgniter-1, PyroIgniter-2 …) and the app numbers " +
                 "them for you. First connection to a box asks for its PIN — the BLE_PASSKEY in its firmware.",
                 color = Muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun SafetySwitch(safetyOn: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (safetyOn) "SAFETY ON" else "SAFETY OFF", color = if (safetyOn) Green else Red,
                     fontSize = 20.sp, fontWeight = FontWeight.Black)
                Text(if (safetyOn) "Arm & fire locked on every box" else "Turning safety back on disarms every box",
                     color = Muted, fontSize = 12.sp)
            }
            Switch(checked = !safetyOn, enabled = enabled, onCheckedChange = { onChange(!it) },
                   colors = SwitchDefaults.colors(checkedTrackColor = Red, uncheckedTrackColor = Green,
                                                  uncheckedThumbColor = Color.White))
        }
    }
}

// ------------------------------------------------------------ box card
@Composable
private fun BoxCard(ui: UiState, b: BoxState, vm: IgniterViewModel, mode: FireMode) {
    var menu by remember { mutableStateOf(false) }
    var renumber by remember { mutableStateOf(false) }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BoxBadge(b.boxNo, 36.dp)
            HSpace(10.dp)
            Column(Modifier.weight(1f)) {
                Text(b.label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text("${b.name} · ${b.type?.label ?: "…"}", color = Muted, fontSize = 12.sp)
            }
            when {
                b.link == BleManager.Link.CONNECTING -> StatePill("CONNECTING")
                b.link == BleManager.Link.PAIRING -> StatePill("ENTER PIN")
                !b.statusFresh -> StatePill("NO STATUS")
                b.armed -> StatePill("ARMED", "${(b.board.armLeftMs + 999) / 1000}s")
                else -> StatePill(b.board.state)
            }
            Box {
                AppIconButton(AppIcons.More, "Box menu", tint = Muted) { menu = true }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Change box number") }, enabled = !ui.anyShowActive,
                                     onClick = { renumber = true; menu = false })
                    DropdownMenuItem(text = { Text("Disconnect") }, onClick = { vm.disconnect(b.address); menu = false })
                }
            }
        }
        if (renumber) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Box #", color = Muted)
            (1..6).forEach { n -> Chip("$n", b.boxNo == n) { vm.setBoxNumber(b.address, n); renumber = false } }
        }
        if (!b.connected) return@Panel

        RawNumbers(b)
        if (b.board.fw < 3) Text("Old firmware on this box — flash v3 for countdown and the fuse guard.", color = Amber, fontSize = 12.sp)
        if (b.board.batteryLow) Text("⚠ Battery low (${b.board.batPct}%) — charge or swap the firing battery", color = Red, fontSize = 12.sp)
        if (b.board.queued > 0) Text("Fuse guard: ${b.board.queued} channel(s) waiting for a free slot", color = Amber, fontSize = 12.sp)

        if (!b.board.live) {
            val failing = b.armChecks(ui.safetyOn).filterNot { it.second }
            if (failing.isNotEmpty()) failing.forEach { (l, _) -> CheckRow(l, false) }
        }
        if (b.board.live) {
            Button(onClick = { vm.disarm(b.address) }, modifier = Modifier.fillMaxWidth().height(52.dp),
                   colors = ButtonDefaults.buttonColors(containerColor = Green)) {
                Text("DISARM ${b.label.uppercase()}", fontSize = 18.sp, fontWeight = FontWeight.Black)
            }
        } else {
            Button(onClick = { vm.arm(b.address) }, enabled = b.canArm(ui.safetyOn, ui.uploading),
                   modifier = Modifier.fillMaxWidth().height(52.dp),
                   colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color.Black)) {
                Text("ARM ${b.label.uppercase()}", fontSize = 18.sp, fontWeight = FontWeight.Black)
            }
        }
        if (mode == FireMode.SINGLE) SingleChannel(ui, b, vm)
        else ChannelGrid(ui, b, vm, mode == FireMode.COUNTDOWN)
    }
}

/** Pick one channel, then a big red hold-to-fire button. */
@Composable
private fun SingleChannel(ui: UiState, b: BoxState, vm: IgniterViewModel) {
    val sel = ui.singleChannel[b.address]
    val n = b.board.channels.coerceAtLeast(1)
    Text("Pick a channel, then hold FIRE for ${CHANNEL_HOLD_MS / 1000.0} s.", color = Muted, fontSize = 12.sp)
    (1..n).chunked(8).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            row.forEach { ch ->
                val picked = ch == sel
                val cont = b.board.cont(ch)
                Box(
                    Modifier.weight(1f).aspectRatio(0.85f).clip(RoundedCornerShape(10.dp))
                        .background(if (picked) Red else Color(0xFF2A2E33))
                        .border(2.dp, if (picked) Color.White else Color(0xFF3A3F45), RoundedCornerShape(10.dp))
                        .clickable(enabled = !ui.anyShowActive) { vm.selectSingleChannel(b.address, ch) },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("$ch", color = Color.White, fontWeight = FontWeight.Black, fontSize = 18.sp)
                        Dot(cont)
                    }
                }
            }
            repeat(8 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    val ready = sel != null && b.canFire(sel, ui.safetyOn) && !ui.anyShowActive
    val hint = when {
        sel == null -> "Pick a channel"
        ui.safetyOn -> "Safety is on"
        !b.armed -> "Arm ${b.label} first"
        !b.board.cont(sel) -> "No continuity on channel $sel"
        sel in b.fired -> "Channel $sel already fired"
        else -> "Hold to fire channel $sel"
    }
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        HoldButton(
            enabled = ready, holdMs = CHANNEL_HOLD_MS,
            modifier = Modifier.size(210.dp), shape = CircleShape,
            activeColor = Color(0xFFD50000),
            onComplete = { sel?.let { vm.fireChannel(b.address, it) } },
            onPressedChange = vm::fireButtonHeld,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("FIRE", fontSize = 48.sp, fontWeight = FontWeight.Black,
                     color = if (ready) Color.White else Color(0xFF6A7178))
                Text(sel?.let { "CH $it" } ?: "—", fontSize = 18.sp, fontWeight = FontWeight.Bold,
                     color = if (ready) Color.White else Color(0xFF6A7178))
            }
        }
    }
    Text(hint, color = if (ready) Amber else Muted, fontSize = 13.sp,
         modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
}

@Composable
private fun ChannelGrid(ui: UiState, b: BoxState, vm: IgniterViewModel, countdownMode: Boolean) {
    val n = b.board.channels.coerceAtLeast(1)
    Text(when {
        countdownMode -> "Tap channels to add them to the countdown."
        b.armed -> "Hold a channel ${CHANNEL_HOLD_MS / 1000.0} s to fire it. Release to cancel."
        else -> "Arm the box to unlock its channels."
    }, color = Muted, fontSize = 12.sp)
    (1..n).chunked(4).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { ch ->
                val cont = b.board.cont(ch)
                val fired = ch in b.fired
                val tileMod = Modifier.weight(1f).aspectRatio(1.15f)
                if (countdownMode) {
                    val sel = com.gus.pyroigniter.BoxCh(b.boxNo, ch) in ui.cdSelection
                    Box(
                        tileMod.clip(RoundedCornerShape(12.dp))
                            .background(if (sel) Amber else Color(0xFF2A2E33))
                            .border(2.dp, if (sel) Color.White else Color(0xFF3A3F45), RoundedCornerShape(12.dp))
                            .clickable(enabled = !ui.anyShowActive) { vm.toggleCountdownChannel(b.boxNo, ch) },
                        contentAlignment = Alignment.Center,
                    ) { ChannelFace(ch, cont, fired, if (sel) Color.Black else Color.White) }
                } else {
                    HoldButton(
                        enabled = b.canFire(ch, ui.safetyOn) && !ui.anyShowActive,
                        holdMs = CHANNEL_HOLD_MS, modifier = tileMod, shape = RoundedCornerShape(12.dp),
                        activeColor = Red, onComplete = { vm.fireChannel(b.address, ch) },
                        onPressedChange = vm::fireButtonHeld,
                    ) { ChannelFace(ch, cont, fired, Color.White) }
                }
            }
            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun ChannelFace(ch: Int, cont: Boolean, fired: Boolean, fg: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$ch", fontSize = 22.sp, fontWeight = FontWeight.Black, color = fg)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Dot(cont)
            HSpace(4.dp)
            Text(if (fired) "FIRED" else if (cont) "OK" else "OPEN", fontSize = 10.sp,
                 color = if (fired) Amber else fg.copy(alpha = 0.7f))
        }
    }
}

// -------------------------------------------------------- countdown fire
@Composable
private fun CountdownFirePanel(ui: UiState, vm: IgniterViewModel) {
    CountdownPicker(ui.countdownS, enabled = !ui.anyShowActive, onChange = vm::setCountdown)
    val blocker = vm.countdownFireBlocker(ui)
    val sel = ui.cdSelection.sortedWith(compareBy({ it.box }, { it.ch }))
    Panel {
        SectionTitle("Countdown fire")
        Text(if (sel.isEmpty()) "Nothing selected yet — tap channels on any box below."
             else "Fires " + sel.groupBy { it.box }.entries.joinToString("  ·  ") { (box, l) ->
                 "Box $box: ch ${l.joinToString(", ") { "${it.ch}" }}" } + " together at T=0",
             color = Color.White, fontSize = 14.sp)
        if (sel.size > 4) Text("More than 4 on one box: the fuse guard staggers the extras by 0.5 s.", color = Muted, fontSize = 12.sp)
        HoldButton(
            enabled = blocker == null && !ui.anyShowActive, holdMs = COUNTDOWN_HOLD_MS,
            modifier = Modifier.fillMaxWidth().height(96.dp), shape = RoundedCornerShape(18.dp),
            activeColor = Red, onComplete = vm::startCountdownFire,
            onPressedChange = vm::fireButtonHeld,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("START ${fmtCountdown(ui.countdownS).uppercase()} COUNTDOWN", fontSize = 22.sp, fontWeight = FontWeight.Black,
                     color = if (blocker == null) Color.White else Color(0xFF6A7178))
                Text(blocker ?: "hold ${COUNTDOWN_HOLD_MS / 1000} s", fontSize = 12.sp,
                     color = if (blocker == null) Color.White else Color(0xFF6A7178))
            }
        }
        if (sel.isNotEmpty()) OutlinedButton(onClick = vm::clearCountdownSelection) { Text("Clear selection") }
    }
}

/** Every number the box reports, monospace, like the desktop's Fire tab. */
@Composable
private fun RawNumbers(b: BoxState) {
    val bs = b.board
    val now = android.os.SystemClock.elapsedRealtime()
    val ch = bs.channels.takeIf { it > 0 } ?: 8
    val contList = (1..ch).filter { bs.cont(it) }
    @Composable fun row(k: String, v: String, c: Color = Color.White) = Row {
        Text(k.padEnd(7), color = Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        Text(v, color = c, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Bg).padding(10.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        row("link", "Bluetooth" + (b.type?.let { " · ${it.label}" } ?: ""))
        row("status", if (b.statusAt == 0L) "none yet" else "${now - b.statusAt} ms ago", if (b.statusFresh) Color.White else Amber)
        row("key", (if (bs.keyIn) "IN" else "out") + " · %.2f V".format(bs.batteryV), if (bs.keyIn) Color.White else Muted)
        row("pack", (if (bs.packV >= 0) "%.2f V".format(bs.packV) else "--") + (if (bs.batPct >= 0) " · ${bs.batPct} %" else "") + (b.batType?.let { " · $it" } ?: ""),
            when { bs.batPct in 0 until 20 -> Red; bs.batPct in 20..50 -> Amber; else -> Color.White })
        row("cont", "0x%X".format(bs.contMask) + " · " + (if (contList.isEmpty()) "none" else contList.joinToString(" ")) + " / $ch")
        row("owner", when (bs.owner) { 1 -> "phone"; 2 -> "desktop"; else -> "none" } + " · queue ${bs.queued}")
        if (bs.showActive || bs.syncErrMs != 0L) row("sync", "${bs.syncErrMs} ms")
        row("show", if (bs.showLoaded) "${bs.showCount} cues · ${bs.showDurMs} ms" + (if (bs.showActive) " · t ${bs.showMs}" else "") else "none loaded")
        row("fw", (b.release ?: "fw${bs.fw}") + " · " + when (b.hw) { "heltec_v3" -> "heltec_v3"; "devkit" -> "devkit"; else -> "?" })
    }
}

@Composable
fun EventLog(lines: List<String>) {
    if (lines.isEmpty()) return
    var open by rememberSaveable { mutableStateOf(false) }
    Panel(Modifier.animateContentSize()) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("Event log")
            Spacer(Modifier.weight(1f))
            Text(if (open) "Hide" else "Show (${lines.size})", color = Accent, fontSize = 13.sp)
        }
        @Composable fun line(l: String, max: Int = Int.MAX_VALUE) = Text(l, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = max, color = when {
            "✗" in l || "refused" in l.lowercase() -> Red
            "⚠" in l || "✋" in l -> Amber
            "✓" in l -> Green
            else -> Color(0xFFC9D1D9)
        })
        if (!open) line(lines.first(), 1) else lines.take(80).forEach { line(it) }
    }
}
