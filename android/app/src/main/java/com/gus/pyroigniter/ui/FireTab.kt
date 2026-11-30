package com.gus.pyroigniter.ui

import androidx.compose.foundation.layout.systemBarsPadding

import androidx.compose.foundation.layout.width

import androidx.compose.runtime.LaunchedEffect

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

private const val COUNTDOWN_HOLD_MS = 2000

@Composable
fun FireTab(ui: UiState, vm: IgniterViewModel, onScan: () -> Unit) {
    var countdown by rememberSaveable { mutableStateOf(false) }
    var overlayFor by rememberSaveable { mutableStateOf<String?>(null) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ConnectPanel(ui, vm, onScan)

        if (ui.boxes.isNotEmpty()) {
            if (ui.duplicateNumbers.isNotEmpty()) Panel {
                Text("⚠ Two boxes are Box ${ui.duplicateNumbers.joinToString()}. Renumber one (⋮).",
                     color = Amber, fontSize = 14.sp)
            }
            SafetySwitch(ui.safetyOn, enabled = true, onChange = vm::setSafety)
            if (ui.anyLive) {
                Button(onClick = vm::disarmAll, modifier = Modifier.fillMaxWidth().height(56.dp),
                       colors = ButtonDefaults.buttonColors(containerColor = Green)) {
                    Text("DISARM ALL", fontSize = 20.sp, fontWeight = FontWeight.Black)
                }
            }

            Chip("Countdown fire", countdown, enabled = !ui.anyShowActive) {
                if (countdown) vm.clearCountdownSelection()
                countdown = !countdown
            }
            if (countdown) CountdownFirePanel(ui, vm)

            ui.boxes.forEach { b -> BoxCard(ui, b, vm, countdown, onFire = { overlayFor = b.address }) }
        }
        EventLog(ui.log)
    }
    overlayFor?.let { a ->
        val b = ui.boxes.firstOrNull { it.address == a }
        if (b == null || countdown || ui.anyShowActive) LaunchedEffect(a) { overlayFor = null }
        else FireOverlay(ui, b, vm, onClose = { overlayFor = null })
    }
}

// --------------------------------------------------------------- connect
@Composable
private fun ConnectPanel(ui: UiState, vm: IgniterViewModel, onScan: () -> Unit) {
    if (ui.dryRun) {
        Panel {
            SectionTitle("Dry run")
            Text("Simulated boxes. Turn Dry run off in the ⋮ menu to scan.", color = DryRunLight, fontSize = 13.sp)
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
private fun BoxCard(ui: UiState, b: BoxState, vm: IgniterViewModel, countdown: Boolean, onFire: () -> Unit) {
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
        if (b.board.fw < 3) Text("Old firmware: update this box.", color = Amber, fontSize = 12.sp)
        if (b.board.batteryLow) Text("⚠ Battery low (${b.board.batPct}%)", color = Red, fontSize = 12.sp)
        if (b.board.queued > 0) Text("Fuse guard: ${b.board.queued} waiting", color = Amber, fontSize = 12.sp)

        if (!b.board.live) {
            val failing = b.armChecks(ui.safetyOn).filterNot { it.second }
            if (failing.isNotEmpty()) failing.forEach { (l, _) -> CheckRow(l, false) }
        }
        if (b.board.live) {
            if (!countdown && b.armed && b.token != null) Button(onClick = onFire, modifier = Modifier.fillMaxWidth().height(52.dp),
                   colors = ButtonDefaults.buttonColors(containerColor = Red)) {
                Text("FIRE CONTROLS", fontSize = 18.sp, fontWeight = FontWeight.Black)
            }
            Button(onClick = { vm.disarm(b.address) }, modifier = Modifier.fillMaxWidth().height(52.dp),
                   colors = ButtonDefaults.buttonColors(containerColor = Green)) {
                Text("DISARM ${b.label.uppercase()}", fontSize = 18.sp, fontWeight = FontWeight.Black)
            }
        } else {
            Button(onClick = { vm.arm(b.address); if (!countdown) onFire() }, enabled = b.canArm(ui.safetyOn, ui.uploading),
                   modifier = Modifier.fillMaxWidth().height(52.dp),
                   colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color.Black)) {
                Text("ARM ${b.label.uppercase()}", fontSize = 18.sp, fontWeight = FontWeight.Black)
            }
        }
        if (countdown) ChannelGrid(ui, b, vm, true)
    }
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
        if (sel.size > 4) Text("Over 4 on one box: extras fire 0.5 s later.", color = Muted, fontSize = 12.sp)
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


// ------------------------------------------------------------ fire overlay
/**
 * Opens when a box is armed from its card: ◀ channel ▶, then hold FIRE. Closing it (button or
 * back) disarms the box. It closes by itself if arming fails or the box disarms.
 */
@Composable
private fun FireOverlay(ui: UiState, b: BoxState, vm: IgniterViewModel, onClose: () -> Unit) {
    val n = b.board.channels.coerceAtLeast(1)
    val ch = (ui.singleChannel[b.address] ?: ((1..n).firstOrNull { b.board.cont(it) && it !in b.fired } ?: 1)).coerceIn(1, n)
    LaunchedEffect(b.address) { if (ui.singleChannel[b.address] == null) vm.selectSingleChannel(b.address, ch) }
    val close = androidx.compose.runtime.rememberUpdatedState(onClose)
    var wasArmed by remember { mutableStateOf(false) }
    LaunchedEffect(b.armed, b.busy) {
        if (b.armed) { wasArmed = true; return@LaunchedEffect }
        if (wasArmed) { close.value(); return@LaunchedEffect }          // timed out, key out, link lost …
        if (!b.busy) { kotlinx.coroutines.delay(2500); close.value() }   // arming refused or never answered
    }
    fun closeAndDisarm() { if (b.board.live) vm.disarm(b.address); onClose() }
    val ready = b.canFire(ch, ui.safetyOn) && !ui.anyShowActive
    androidx.compose.ui.window.Dialog(onDismissRequest = ::closeAndDisarm,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false,
                                                                 decorFitsSystemWindows = false)) {
        // Solid, edge to edge, kept inside the status and navigation bars.
        Column(Modifier.fillMaxSize().background(Bg).systemBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
               horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text(b.label, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            when {
                b.armed -> Badge("ARMED · ${(b.board.armLeftMs + 999) / 1000} s", Red)
                b.busy -> Badge("ARMING…", Amber)
                else -> Badge(b.board.state, Muted)
            }
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ArrowButton("◀") { vm.selectSingleChannel(b.address, if (ch <= 1) n else ch - 1) }
                Column(Modifier.width(130.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("$ch", color = Color.White, fontSize = 84.sp, fontWeight = FontWeight.Black)
                    Text("Channel $ch of $n", color = Muted, fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    when {
                        ch in b.fired -> Badge("FIRED", Amber)
                        b.board.cont(ch) -> Badge("CONTINUITY", Green)
                        else -> Badge("OPEN", Muted)
                    }
                }
                ArrowButton("▶") { vm.selectSingleChannel(b.address, if (ch >= n) 1 else ch + 1) }
            }
            Spacer(Modifier.weight(1f))
            HoldButton(
                enabled = ready, holdMs = CHANNEL_HOLD_MS,
                modifier = Modifier.size(200.dp), shape = CircleShape,
                activeColor = Color(0xFFD50000),
                onComplete = { vm.fireChannel(b.address, ch) },
                onPressedChange = vm::fireButtonHeld,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("FIRE", fontSize = 50.sp, fontWeight = FontWeight.Black, color = if (ready) Color.White else Color(0xFF6A7178))
                    Text("CH $ch", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = if (ready) Color.White else Color(0xFF6A7178))
                }
            }
            if (b.fired.isNotEmpty()) Text("Fired: " + b.fired.sorted().joinToString(" · "), color = Amber, fontSize = 14.sp)
            Spacer(Modifier.weight(1f))
            Button(onClick = ::closeAndDisarm, modifier = Modifier.fillMaxWidth().height(56.dp),
                   colors = ButtonDefaults.buttonColors(containerColor = Green)) {
                Text("DISARM AND CLOSE", fontSize = 18.sp, fontWeight = FontWeight.Black)
            }
        }
    }
}

@Composable
private fun ArrowButton(label: String, onClick: () -> Unit) {
    Box(Modifier.size(width = 72.dp, height = 110.dp).clip(RoundedCornerShape(16.dp)).background(CardBg2)
            .border(1.dp, Line, RoundedCornerShape(16.dp)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center) {
        Text(label, color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold)
    }
}
