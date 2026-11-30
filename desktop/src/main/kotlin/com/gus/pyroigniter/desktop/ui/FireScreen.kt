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
            Switch(checked = f.testMode, onCheckedChange = { on -> if (on) dialog = true else f.endTestMode() },
                   enabled = f.testMode || f.testModeBlocker() == null,
                   colors = SwitchDefaults.colors(checkedTrackColor = TestPurple))
            Text("No-match test mode", color = if (f.testMode) TestPurple else Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                 modifier = Modifier.weight(1f))
        }
        if (f.testMode) {
            Text("ACTIVE: outputs are energized with nothing connected.",
                 color = TestPurple, fontSize = 13.sp)
        } else {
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
                Text("Outputs on ${f.boxes.count { it.online }} box(es) will be energized. Nothing may be connected.")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(c1, onCheckedChange = { c1 = it })
                    Text("I have physically disconnected every e-match from every box.")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(c2, onCheckedChange = { c2 = it })
                    Text("No leads or clips are touching each other or anything that could ignite.")
                }
                OutlinedTextField(typed, { typed = it }, singleLine = true, label = { Text("Type NO MATCHES to confirm") })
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
/** ESP-NOW only / Auto LoRa backup / LoRa only. Turning LoRa on asks about the antennas first. */
@Composable
internal fun RadioPanel(state: AppState) {
    val f = state.fire
    var confirm by remember { mutableStateOf<LoraMode?>(null) }
    Panel {
        SectionTitle("LoRa backup (915 MHz)")
        when {
            !f.connected -> Text("Connect the PyroLink first.", color = Muted, fontSize = 12.sp)
            !f.loraAvailable -> Text("This PyroLink has no LoRa radio.", color = Muted, fontSize = 12.sp)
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
                    LoraMode.AUTO -> "A box moves to LoRa when its ESP-NOW is lost or weak, and back when it recovers."
                    LoraMode.ON -> "LoRa boxes are controlled over LoRa only."
                }, color = Muted, fontSize = 12.sp)
                val online = f.boxes.filter { it.online }
                val withLora = online.filter { it.hasLora }
                val without = online.filter { it.noLora }
                if (online.isNotEmpty()) Text(
                    (if (withLora.isEmpty()) "None of the linked boxes has LoRa, so the backup covers nothing."
                     else "Covers: " + withLora.joinToString { it.label }) +
                    (if (without.isNotEmpty()) " · ESP-NOW only (no LoRa radio): " + without.joinToString { it.label } else ""),
                    color = if (without.isNotEmpty() && f.loraMode != LoraMode.OFF) Amber else Muted, fontSize = 12.sp)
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
                    Text("Boards will transmit on 915 MHz. A LoRa radio can be damaged without its antenna.")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(ok, onCheckedChange = { ok = it })
                        Text("Every board has its 915 MHz antenna attached.")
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
            }
        }
    }
}

/** One line per box: how each fired channel's post-fire check came out. */
@Composable
internal fun FireResults(f: FireState, b: BoxState) {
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

/** One channel in the selector: click to pick it for firing (only while the box is armed). */
@Composable
internal fun ChannelSelect(f: FireState, b: BoxState, ch: Int) {
    val cont = b.board.cont(ch)
    val fired = ch in b.fired
    val can = b.canFire(ch, f.safetyOn, f.testMode)
    val check = b.checks[ch]
    val picked = (b.no to ch) in f.fireTargets
    val fill = when { check == FireCheck.CLOSED && f.strictFireCheck -> Red; fired -> Amber; cont && f.testMode -> Red; cont -> Green
                      f.testMode && can -> TestPurple; else -> CardBg2 }
    Box(
        Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)).background(fill.copy(alpha = if (can) 0.9f else 0.35f))
            .border(if (picked) 3.dp else 2.dp, if (picked) Color.White else if (can) Red else Line, RoundedCornerShape(8.dp))
            .clickable(enabled = can && !f.firing) { f.selectToFire(b.no, ch) },
        contentAlignment = Alignment.Center,
    ) {
        Text(when (check) { FireCheck.CONFIRMED -> "$ch✓"; FireCheck.CLOSED -> if (f.strictFireCheck) "$ch✗" else "$ch?"; FireCheck.UNKNOWN -> "$ch?"; else -> "$ch" },
             color = if (can || fill != CardBg2) Color.Black else Muted, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
}

/** Settings → Testing: the dry-run switch plus the pretend-hardware controls for each simulated box. */
@Composable
internal fun DryRunPanel(state: AppState) {
    val f = state.fire
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(checked = f.simulated, onCheckedChange = { on -> f.setDryRun(on) },
                   enabled = f.simulated || (!f.anyLive && f.run == null), colors = SwitchDefaults.colors(checkedTrackColor = Amber))
            Text("Dry run (2 simulated boxes)", color = if (f.simulated) Amber else Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                 modifier = Modifier.weight(1f))
        }
        if (f.simulated) f.boxes.forEach { b ->
            Text(b.label, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(b.no !in f.simNoMatches, onCheckedChange = { f.dryRunMatches(b.no, it) })
                    Text("Matches connected", color = Muted, fontSize = 12.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(b.no in f.simStayClosed, onCheckedChange = { f.dryRunStayClosed(b.no, it) })
                    Text("Fired matches stay closed", color = Muted, fontSize = 12.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(b.no in f.simOutOfRange, onCheckedChange = { f.dryRunOutOfRange(b.no, it) })
                    Text("Out of ESP-NOW range", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}

/** Settings → Sounds & voice. */
@Composable
internal fun SoundsPanel(state: AppState) {
    val f = state.fire
    val scope = rememberCoroutineScope()
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(checked = f.soundsOn, onCheckedChange = { f.setSounds(it); state.saveSettings() })
            Text("Voice and warning sounds", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { f.voice.say("Box 1 armed.") }, enabled = f.soundsOn) { Text("Test voice") }
            OutlinedButton(onClick = { f.voice.siren() }, enabled = f.soundsOn) { Text("Test siren") }
            OutlinedButton(onClick = { scope.launch { f.voice.buzz(FireState.FIRE_BUZZ_MS) } }, enabled = f.soundsOn) { Text("Test fire buzzer") }
        }
        if (f.voice.speechEngine == null)
            Text("No speech program found. Install one: sudo apt install espeak-ng",
                 color = Amber, fontSize = 12.sp)
        if (!f.voice.audioOk) Text("No sound output found.", color = Amber, fontSize = 12.sp)
    }
}

