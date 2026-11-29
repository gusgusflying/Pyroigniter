package com.gus.pyroigniter.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.layout.height
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.desktop.AppState
import com.gus.pyroigniter.desktop.firmware.Board
import com.gus.pyroigniter.desktop.firmware.BuildConfig
import com.gus.pyroigniter.desktop.firmware.Bundle
import com.gus.pyroigniter.desktop.firmware.DevKind
import com.gus.pyroigniter.desktop.firmware.UsbDevice

/** Fire panel section: plugged-in boards, their firmware, and the update button. */
@Composable
fun FirmwarePanel(state: AppState) {
    val u = state.firmware
    val f = state.fire
    var updating by remember { mutableStateOf<UsbDevice?>(null) }
    var radioUpdating by remember { mutableStateOf<Int?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionTitle("Firmware", Modifier.weight(1f))
            if (u.updateCount > 0) Badge("⬆ ${u.updateCount} update${if (u.updateCount > 1) "s" else ""} available", Amber)
            TextButton(onClick = { showSettings = !showSettings }) { Text(if (showSettings) "Hide network settings" else "Network settings") }
        }
        if (u.netKeyHex == BuildConfig.DEFAULT_KEY) DefaultKeyWarning { showSettings = true }
        Text("This app carries box firmware ${Bundle.box} and PyroLink firmware ${Bundle.link}. Plug a box or the PyroLink in by USB " +
             "and it shows up here.", color = Muted, fontSize = 12.sp)
        when (u.toolchainReady) {
            null -> Text("Checking the compiler…", color = Muted, fontSize = 12.sp)
            false -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Updating needs the Arduino compiler + ESP32 package (one-time: ~1.2 GB download, ~4 GB on disk, kept in the app's own folder).",
                     color = Amber, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Button(onClick = { u.installToolchain() }, enabled = u.busy == null) { Text("Install compiler") }
            }
            true -> {}
        }
        if (u.devices.isEmpty()) Text("No ESP32 boards on USB.", color = Muted, fontSize = 13.sp)
        u.devices.forEach { d ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(if (!d.checked) "${d.path} — checking…" else "${d.name} · ${d.board?.label ?: "board ?"}" + if (d.inUse) " (connected)" else "",
                         color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    if (d.checked) Text(
                        "${d.path} · firmware ${d.release ?: if (d.kind == DevKind.UNKNOWN) "not recognised" else "older (no version reported)"}" +
                            (if (d.kind == DevKind.BOX) " · key ${if (d.keyIn == true) "IN" else "out"}" else ""),
                        color = Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
                when {
                    !d.checked -> {}
                    u.needsUpdate(d) -> Badge("${d.release ?: "old"} → ${Bundle.releaseFor(d.kind)}", Amber)
                    d.kind != DevKind.UNKNOWN -> Badge("up to date", Green)
                }
                if (d.checked && !d.inUse) TextButton(onClick = { u.recheck(d.path) }, enabled = u.busy == null) { Text("Re-check") }
                OutlinedButton(onClick = { updating = d }, enabled = d.checked && u.busy == null && f.run == null && !f.anyLive) {
                    Text(if (u.needsUpdate(d)) "Update…" else "Flash…")
                }
            }
        }
        u.radioBoxesNeedingUpdate.filter { b -> u.devices.none { it.kind == DevKind.BOX && it.boxNo == b.no } }.takeIf { it.isNotEmpty() }?.let { l ->
            Text("Over the radio (through the PyroLink, no USB cable):", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            l.forEach { b ->
                val why = u.radioBlocker(b.no)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("${b.label} · ${com.gus.pyroigniter.desktop.firmware.Board.of(b.hw)?.label ?: "board ?"}", color = Color.White, fontSize = 13.sp)
                        Text(why ?: "ready · key out, SAFE", color = if (why == null) Muted else Amber, fontSize = 12.sp)
                    }
                    Badge("${b.release ?: "old"} → ${Bundle.box}", Amber)
                    OutlinedButton(onClick = { radioUpdating = b.no }, enabled = why == null) { Text("Update over radio…") }
                }
            }
        }
        if (f.anyLive) Text("Firmware checks and updates wait until nothing is armed.", color = Muted, fontSize = 12.sp)
        if (showSettings) NetworkSettings(state)
        JobPanel(u)
    }
    updating?.let { d -> UpdateDialog(state, d) { updating = null } }
    radioUpdating?.let { no -> RadioUpdateDialog(state, no) { radioUpdating = null } }
}

/** Confirm a firmware update over the radio for one box. */
@Composable
private fun RadioUpdateDialog(state: AppState, no: Int, onClose: () -> Unit) {
    val u = state.firmware
    val start = remember { u.radioConfig(no) }
    var passkey by remember { mutableStateOf("%06d".format(start.passkey)) }
    var keyOut by remember { mutableStateOf(false) }
    var noMatches by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { state.dialogsOpen++; onDispose { state.dialogsOpen = (state.dialogsOpen - 1).coerceAtLeast(0) } }
    val cfg = start.copy(passkey = passkey.toIntOrNull() ?: -1)
    val b = state.fire.box(no)
    val problems = cfg.problems(DevKind.BOX) + listOfNotNull(u.radioBlocker(no))
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Update Box $no to ${Bundle.box} over the radio") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.width(500.dp)) {
                Text("Now ${b?.release ?: "?"} · ${Board.of(b?.hw)?.label ?: "board ?"} · ${cfg.channels} channels", color = Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                OutlinedTextField(passkey, { passkey = it.filter(Char::isDigit).take(6) }, singleLine = true, label = { Text("Bluetooth passkey") }, modifier = Modifier.width(170.dp))
                Text("The box keeps its passkey only if it's the same one here (it's built into the firmware).", color = Muted, fontSize = 12.sp)
                if (passkey == "482913") Text("⚠ 482913 is the default passkey from the public source code.", color = Red, fontSize = 12.sp)
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(keyOut, onCheckedChange = { keyOut = it }); Text("The arm key is OUT (and stays out).") }
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(noMatches, onCheckedChange = { noMatches = it }); Text("No e-matches are connected to this box.") }
                Text("The app compiles Box $no's firmware, and the PyroLink sends it over ESP-NOW (about 1–3 minutes). The box checks the whole " +
                     "image before switching, then restarts. If it can't link back within 2 minutes it returns to its old firmware by itself. " +
                     "Nothing on this box can be armed while it updates. Keep it in range.", color = Muted, fontSize = 12.sp)
                problems.forEach { Text(it, color = Amber, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(onClick = { u.updateOverRadio(no, cfg); onClose() }, enabled = problems.isEmpty() && keyOut && noMatches) { Text("Compile & send") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

/** Progress bar + phase + elapsed time, the result line, and the detailed log (whole log also in a file). */
@Composable
private fun JobPanel(u: com.gus.pyroigniter.desktop.firmware.FirmwareUpdater) {
    if (u.busy == null && u.lastResult == null && u.output.isEmpty()) return
    var big by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(u.busy) { while (u.busy != null) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(500) } }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (u.busy != null || u.progress != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(u.phase, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                u.progress?.let { Text("${(it * 100).toInt()} %", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                if (u.busy != null) Text("%d:%02d".format((now - u.startedAt) / 60000, (now - u.startedAt) / 1000 % 60), color = Muted, fontSize = 12.sp)
            }
            val p = u.progress
            if (p == null || u.busy != null && p <= 0f) LinearProgressIndicator(Modifier.fillMaxWidth().height(8.dp), color = Accent, trackColor = CardBg2)
            else LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().height(8.dp), color = if (p >= 1f) Green else Accent, trackColor = CardBg2)
            if (u.detail.isNotEmpty()) Text(u.detail, color = Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
        }
        u.lastResult?.let { Text(it, color = if (it.startsWith("✓")) Green else if (it.startsWith("✗")) Red else Amber, fontSize = 13.sp) }
        if (u.output.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Log · ${u.output.size} lines", color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { big = !big }) { Text(if (big) "Smaller" else "Bigger") }
                TextButton(onClick = {
                    java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(
                        runCatching { u.logFile.readText() }.getOrElse { u.output.joinToString("\n") }), null)
                }) { Text("Copy log") }
                TextButton(onClick = { runCatching { ProcessBuilder("xdg-open", u.logFile.path).start() } }) { Text("Open log file") }
            }
            val list = rememberLazyListState()
            LaunchedEffect(u.output.size) { list.scrollToItem((u.output.size - 1).coerceAtLeast(0)) }
            LazyColumn(state = list, modifier = Modifier.fillMaxWidth().heightIn(max = if (big) 520.dp else 220.dp)
                    .clip(RoundedCornerShape(8.dp)).background(Color.Black).padding(8.dp)) {
                items(u.output) { l ->
                    Text(l, color = when { "✗" in l || "rror" in l -> Color(0xFFEF9A9A); "✓" in l -> Color(0xFFA5D6A7); "Step " in l -> Accent; else -> Color(0xFFB0BEC5) },
                         fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
            }
            Text("Whole log: ${u.logFile.path}", color = Muted, fontSize = 11.sp)
        }
    }
}

/** The default network key is in the public source code: anyone could sign commands with it. */
@Composable
internal fun DefaultKeyWarning(onFix: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Red.copy(alpha = 0.15f)).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("⚠ Your network key is the default one, which is published with the source code on GitHub. Anyone with it could " +
             "send commands to your boxes. Make a new random key (Network settings) and update every board (PyroLink and all boxes) with it.",
             color = Red, fontSize = 12.sp, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = onFix) { Text("Network settings") }
    }
}

/** Network key + Wi-Fi channel: baked into every build, must be the same on every board. */
@Composable
internal fun NetworkSettings(state: AppState) {
    val u = state.firmware
    var key by remember { mutableStateOf(u.netKeyHex) }
    var ch by remember { mutableStateOf(u.wifiChannel.toString()) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Every board (PyroLink and every box) must be built with the same network key and Wi-Fi channel, or they won't talk to each " +
             "other. If you flashed boards from the Arduino IDE, use the key from your PyroNet.h. The default is the one PyroNet.h ships with.",
             color = Muted, fontSize = 12.sp)
        OutlinedTextField(key, { key = it.trim().lowercase() }, singleLine = true, label = { Text("Network key (64 hex characters)") },
                          textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                          modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(ch, { ch = it.filter(Char::isDigit).take(2) }, singleLine = true, label = { Text("Wi-Fi channel") }, modifier = Modifier.width(140.dp))
            OutlinedButton(onClick = { key = BuildConfig.randomKey() }) { Text("New random key") }
            OutlinedButton(onClick = { key = BuildConfig.DEFAULT_KEY; ch = "6" }) { Text("Default") }
            val ok = BuildConfig(key, ch.toIntOrNull() ?: 0).problems(DevKind.LINK).isEmpty()
            Button(onClick = { u.netKeyHex = key; u.wifiChannel = ch.toInt(); state.saveSettings() }, enabled = ok &&
                   (key != u.netKeyHex || ch != u.wifiChannel.toString())) { Text("Save") }
        }
        if (key != BuildConfig.DEFAULT_KEY) Text("Custom key: re-flash EVERY board (PyroLink and all boxes) with it.", color = Amber, fontSize = 12.sp)
    }
}

/** Confirm + settings for one update. */
@Composable
private fun UpdateDialog(state: AppState, d: UsbDevice, onClose: () -> Unit) {
    val u = state.firmware
    var kind by remember { mutableStateOf(d.kind) }
    var board by remember { mutableStateOf(d.board) }
    var boxNo by remember { mutableStateOf((d.boxNo ?: 1).toString()) }
    val start = u.configFor(d)
    var passkey by remember { mutableStateOf("%06d".format(start.passkey)) }
    var channels by remember { mutableStateOf(start.channels) }
    var keyOut by remember { mutableStateOf(false) }
    var noMatches by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { state.dialogsOpen++; onDispose { state.dialogsOpen = (state.dialogsOpen - 1).coerceAtLeast(0) } }
    // re-read the saved passkey when the box number changes
    LaunchedEffect(boxNo) { boxNo.toIntOrNull()?.let { n -> u.boxPasskeys[n]?.let { passkey = "%06d".format(it) }; u.boxChannels[n]?.let { channels = it } } }

    val cfg = BuildConfig(u.netKeyHex, u.wifiChannel, boxNo.toIntOrNull() ?: 0, passkey.toIntOrNull() ?: -1, channels)
    val problems = cfg.problems(kind) + listOfNotNull(u.blocker(d, kind, board))
    val needsConfirm = kind == DevKind.BOX
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Update ${d.name} to ${if (kind == DevKind.UNKNOWN) "?" else Bundle.releaseFor(kind)}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.width(500.dp)) {
                Text("${d.path} · now ${d.release ?: "older / unknown"}", color = Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                if (d.kind == DevKind.UNKNOWN || d.release == null) {
                    Text("This board didn't say what it is (firmware too old or not PyroIgniter). Pick:", fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill("Box", selected = kind == DevKind.BOX) { kind = DevKind.BOX }
                        Pill("PyroLink", selected = kind == DevKind.LINK) { kind = DevKind.LINK }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Board.entries.forEach { b -> Pill(b.label, selected = board == b) { board = b } }
                    }
                }
                if (kind == DevKind.BOX) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(boxNo, { boxNo = it.filter(Char::isDigit).take(2) }, singleLine = true, label = { Text("Box number") }, modifier = Modifier.width(120.dp))
                        OutlinedTextField(passkey, { passkey = it.filter(Char::isDigit).take(6) }, singleLine = true, label = { Text("Bluetooth passkey") }, modifier = Modifier.width(170.dp))
                        Pill("8 ch", selected = channels == 8) { channels = 8 }
                        Pill("16 ch", selected = channels == 16, enabled = board != Board.HELTEC) { channels = 16 }
                    }
                    if (passkey == "482913") Text("⚠ 482913 is the default passkey from the public source code: pick your own 6 digits.", color = Red, fontSize = 12.sp)
                    Text("The passkey is what the phone asks for when pairing. A box keeps its number and passkey only if you enter the same ones here.",
                         color = Muted, fontSize = 12.sp)
                    if (d.boxNo != null && boxNo.toIntOrNull() != d.boxNo) Text("⚠ Renumbering Box ${d.boxNo} to Box $boxNo.", color = Amber, fontSize = 12.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(keyOut, onCheckedChange = { keyOut = it }); Text("The arm key is OUT.")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(noMatches, onCheckedChange = { noMatches = it }); Text("No e-matches are connected to this box.")
                    }
                }
                if (kind == DevKind.LINK && d.inUse) Text("The app will disconnect from this PyroLink first.", color = Amber, fontSize = 12.sp)
                Text("Network key ${if (u.netKeyHex == BuildConfig.DEFAULT_KEY) "(default)" else "(custom)"} and Wi-Fi channel ${u.wifiChannel} " +
                     "from Network settings are built in. Takes 1–3 minutes. Don't unplug the board.", color = Muted, fontSize = 12.sp)
                problems.forEach { Text(it, color = Amber, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(onClick = { u.update(d, kind, board!!, cfg); onClose() },
                   enabled = problems.isEmpty() && (!needsConfirm || (keyOut && noMatches))) { Text("Compile & upload") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}
