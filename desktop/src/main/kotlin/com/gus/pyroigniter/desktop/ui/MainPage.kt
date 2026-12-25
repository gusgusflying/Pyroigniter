package com.gus.pyroigniter.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.lazy.items
import com.gus.pyroigniter.desktop.AppState
import com.gus.pyroigniter.desktop.SettingsSection
import com.gus.pyroigniter.desktop.fire.LinkStatus
import com.gus.pyroigniter.desktop.fire.LoraMode
import com.gus.pyroigniter.desktop.fire.PanelTab

/** The three places on the main page. Fire and Settings are FireState's panel; Shows is everything else. */
enum class MainTab { SHOWS, FIRE, SETTINGS }

val AppState.mainTab: MainTab get() = when {
    !fire.panelOpen -> MainTab.SHOWS
    fire.panelTab == PanelTab.SETTINGS -> MainTab.SETTINGS
    else -> MainTab.FIRE
}

fun AppState.goTo(t: MainTab) = when (t) {
    MainTab.SHOWS -> fire.panelOpen = false
    MainTab.FIRE -> fire.openPanel(PanelTab.FIRE)
    MainTab.SETTINGS -> fire.openPanel(PanelTab.SETTINGS)
}

private val Flame = Color(0xFFFF7A1A)

// ===================================================================== header
/** Logo, the Shows / Fire tabs, live status, settings, and ABORT whenever anything is live. */
@Composable
fun MainHeader(state: AppState) {
    val f = state.fire
    val live = f.anyLive || f.run != null
    Row(
        Modifier.fillMaxWidth().height(54.dp)
            .background(when {
                f.testMode -> Brush.horizontalGradient(listOf(Color(0xFF241A33), Color(0xFF0B0D0F)))
                live -> Brush.horizontalGradient(listOf(Color(0xFF4A1515), Color(0xFF1A0D0D)))
                else -> Brush.horizontalGradient(listOf(Color(0xFF1C1410), Color(0xFF0B0D0F), Color(0xFF0B0D0F)))
            })
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Canvas(Modifier.size(30.dp)) { drawBurst(1f) }
        Text(buildAnnotatedString {
            withStyle(SpanStyle(color = Color.White)) { append("Pyro") }
            withStyle(SpanStyle(color = Flame)) { append("Igniter") }
        }, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(14.dp))
        MainTabButton("Shows", state.openShow?.name, state.mainTab == MainTab.SHOWS, Flame) { state.goTo(MainTab.SHOWS) }
        MainTabButton("Fire", when { f.run != null -> "SHOW RUNNING"; f.anyLive -> "ARMED"; f.connected -> "${f.boxes.count { it.online }} box(es)"; else -> null },
                      state.mainTab == MainTab.FIRE, Red) { state.goTo(MainTab.FIRE) }
        Spacer(Modifier.weight(1f))
        // status: link, then only what matters right now
        val (dot, text) = when {
            state.autoConnecting && f.link == LinkStatus.OFF -> Amber to "Looking for PyroLink…"
            f.link == LinkStatus.OFF -> Muted to "PyroLink off"
            f.link == LinkStatus.CONNECTING -> Amber to "Connecting…"
            f.link == LinkStatus.SILENT -> Red to "PyroLink silent"
            else -> Green to "PyroLink · ${f.boxes.count { it.online }} box(es)"
        }
        Row(Modifier.clip(RoundedCornerShape(50)).clickable { state.goTo(MainTab.FIRE) }.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(9.dp).clip(RoundedCornerShape(50)).background(dot))
            Text(text, color = Color.White, fontSize = 12.sp)
        }
        if (f.simulated) Box(Modifier.clickable { f.openPanel(PanelTab.SETTINGS); state.settingsSection = SettingsSection.TESTING }) { Badge("DRY RUN", Amber) }
        if (f.testMode) Badge("NO-MATCH TEST", TestPurple)
        if (f.loraUsable && f.loraMode != LoraMode.OFF) Badge(if (f.loraMode == LoraMode.AUTO) "LoRa BACKUP" else "LoRa ONLY", Accent)
        f.boxesOnLora.takeIf { it.isNotEmpty() && f.loraMode == LoraMode.AUTO }?.let { l -> Badge("⚠ ${l.joinToString(", ") { "Box ${it.no}" }} ON LoRa", Amber) }
        Badge(if (f.safetyOn) "SAFETY ON" else "SAFETY OFF", if (f.safetyOn) Green else Red)
        IconButton(onClick = { com.gus.pyroigniter.desktop.showHelp(state) }) { Text("?", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
        val updates = state.firmware.updateCount + (if (state.firmware.feed.online != null) 1 else 0) + if (state.appUpdates.available != null || state.appUpdates.online != null) 1 else 0
        Box {
            IconButton(onClick = { if (state.mainTab == MainTab.SETTINGS) state.goTo(MainTab.SHOWS) else state.goTo(MainTab.SETTINGS) }) {
                Icon(Icons.Filled.Settings, "Settings", tint = if (state.mainTab == MainTab.SETTINGS) Accent else Color.White)
            }
            if (updates > 0 && f.run == null) Box(Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 4.dp).size(16.dp).clip(RoundedCornerShape(50)).background(Amber),
                                                  contentAlignment = Alignment.Center) { Text("$updates", color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
        }
        if (f.anyLive) AbortButton(f, small = true)
    }
}

@Composable
private fun MainTabButton(label: String, sub: String?, on: Boolean, color: Color, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(10.dp))
            .background(if (on) color.copy(alpha = 0.18f) else Color.Transparent)
            .border(1.dp, if (on) color else Color.Transparent, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick).pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Text(label, color = if (on) color else Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        if (sub != null) Text(sub, color = if (on) Color.White else Muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                              modifier = Modifier.width(110.dp))
    }
}

// ===================================================================== Fire tab
/** Bare bones on purpose: connection, safety, ABORT, the boxes (arm + channels), the log. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FirePage(state: AppState) {
    val f = state.fire
    Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LinkLine(state)
            SafetyLine(state)
            if (f.testMode) Strip("NO-MATCH TEST: firing puts voltage on the outputs, nothing may be connected", TestPurple, "End test") { f.endTestMode() }
            if (f.simulated) Strip("DRY RUN: pretend boxes", Amber, "End dry run") { f.setDryRun(false) }
            if (f.boxes.isEmpty() && f.connected) Text("No boxes yet. Power them on.", color = Muted, fontSize = 13.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                f.boxes.forEach { RawBoxCard(f, it) }
            }
        }
        RawLogPanel(state, Modifier.width(460.dp).fillMaxHeight())
    }
}

/** One line: connected (and to what), or the port picker + Connect. */
@Composable
private fun LinkLine(state: AppState) {
    val f = state.fire
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(CardBg).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val on = f.link == LinkStatus.ONLINE
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(50)).background(when (f.link) { LinkStatus.ONLINE -> Green; LinkStatus.OFF -> Muted; LinkStatus.CONNECTING -> Amber; LinkStatus.SILENT -> Red }))
        if (f.link != LinkStatus.OFF) {
            Column(Modifier.weight(1f)) {
                Text(if (on) "PyroLink ${f.linkRelease ?: "?"} ${f.linkHw ?: ""} · ${f.portPath ?: ""}" + if (f.simulated) " (simulated)" else ""
                     else if (f.link == LinkStatus.CONNECTING) "Connecting…" else "PyroLink not answering",
                     color = Color.White, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                if (on) Text("wch ${f.wifiChannel} · LoRa ${f.loraMode.wire.lowercase()}${if (f.loraAvailable) "" else " (no radio)"} · clk ${if (f.clockRunning) "${f.clockMs} ms" else "stopped"} · " +
                             "report ${f.linkReportAgeMs} ms ago · ${f.boxes.count { it.online }}/${f.boxes.size} boxes",
                             color = Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            }
            TextButton(onClick = { f.disconnect() }, enabled = f.run == null) { Text("Disconnect") }
            return@Row
        }
        Text(if (state.autoConnecting) "Looking for the PyroLink…" else "PyroLink", color = Color.White, fontSize = 13.sp)
        if (state.autoConnecting) LinearProgressIndicator(Modifier.width(120.dp), color = Accent, trackColor = CardBg2)
        Spacer(Modifier.weight(1f))
        Box {
            OutlinedButton(onClick = { f.refreshPorts(); menu = true }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp), modifier = Modifier.height(32.dp)) {
                Text(f.portPath ?: "Pick port", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            }
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                if (f.ports.isEmpty()) DropdownMenuItem(text = { Text("No serial ports: plug the PyroLink in") }, onClick = { menu = false })
                f.ports.forEach { p -> DropdownMenuItem(text = { Text(p.label + if (p.looksLikeEsp32) "  ★" else "") }, onClick = { f.portPath = p.path; menu = false; state.saveSettings() }) }
            }
        }
        IconButton(onClick = { f.refreshPorts() }) { Icon(Icons.Filled.Refresh, "Refresh ports", tint = Color.White) }
        Button(onClick = { f.connect(); state.saveSettings() }, enabled = f.portPath != null, modifier = Modifier.height(32.dp)) { Text("Connect") }
    }
}

@Composable
private fun SafetyLine(state: AppState) {
    val f = state.fire
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (f.safetyOn) CardBg else Color(0xFF3A1414)).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Switch(checked = !f.safetyOn, onCheckedChange = { f.setSafety(!it) },
               colors = SwitchDefaults.colors(checkedTrackColor = Red, uncheckedTrackColor = Green.copy(alpha = 0.5f)))
        Text(if (f.safetyOn) "SAFETY ON" else "SAFETY OFF", color = if (f.safetyOn) Green else Red, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
        Button(onClick = { f.abortAll() }, enabled = f.anyLive || f.run != null,
               colors = ButtonDefaults.buttonColors(containerColor = Red, contentColor = Color.White),
               modifier = Modifier.height(44.dp)) { Text("ABORT ALL  (Esc)", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
    }
}

@Composable
private fun Strip(text: String, color: Color, button: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = 0.15f)).border(1.dp, color, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(text, color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = onClick, modifier = Modifier.height(30.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)) { Text(button, fontSize = 12.sp) }
    }
}

// ===================================================================== Settings
@Composable
fun SettingsPage(state: AppState) {
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Settings", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Box(Modifier.weight(1f)) { SettingsTab(state) }
    }
}


// ===================================================================== raw box card
/** Everything the box and the PyroLink report about it, as numbers, plus arm + channels. */
@Composable
private fun RawBoxCard(f: com.gus.pyroigniter.desktop.fire.FireState, b: com.gus.pyroigniter.desktop.fire.BoxState) {
    val bs = b.board
    val now = System.currentTimeMillis()
    Column(
        Modifier.width(350.dp).clip(RoundedCornerShape(10.dp)).background(CardBg)
            .border(2.dp, when { b.armed || bs.showActive -> Red; !b.fresh(now) -> Line; else -> Color.Transparent }, RoundedCornerShape(10.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(b.label, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Badge(if (!b.online) "OFFLINE" else if (!b.fresh(now)) "STALE" else bs.state, when { !b.online || !b.fresh(now) -> Muted; bs.state == "SAFE" -> Green; else -> Red })
            if (bs.testMode) Badge("TEST", TestPurple)
            if (bs.checking) Badge("KEY CHECK", Accent)
        }
        val ch = bs.channels.takeIf { it > 0 } ?: 8
        val contList = (1..ch).filter { bs.cont(it) }
        @Composable fun row(k: String, v: String, c: Color = Color.White) = Row { Text(k.padEnd(7), color = Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace); Text(v, color = c, fontSize = 12.sp, fontFamily = FontFamily.Monospace) }
        row("via", if (b.via == com.gus.pyroigniter.desktop.fire.Via.LORA) "LoRa" else "ESP-NOW", if (b.via == com.gus.pyroigniter.desktop.fire.Via.LORA) Amber else Color.White)
        row("rssi", "${b.rssi} dBm (avg ${b.netRssi})")
        if (b.hasLora || b.loraRssi != 0) row("lora", "${b.loraRssi} dBm · snr ${b.loraSnr}")
        row("status", if (b.statusAt == 0L) "none yet" else "${now - b.statusAt} ms ago", if (b.fresh(now)) Color.White else Amber)
        row("key", (if (bs.keyIn) "IN" else "out") + " · %.2f V".format(bs.batteryV), if (bs.keyIn) Color.White else Muted)
        row("pack", (if (bs.packV >= 0) "%.2f V".format(bs.packV) else "--") + (if (b.batPct >= 0) " · ${b.batPct} %" else "") + (b.batType?.let { " · $it" } ?: ""),
            if (b.batteryLow) Red else Color.White)
        row("cont", "0x%X".format(bs.contMask) + " · " + (if (contList.isEmpty()) "none" else contList.joinToString(" ")) + " / $ch")
        row("owner", when (bs.owner) { 1 -> "phone"; 2 -> "desktop"; else -> "none" } + " · queue ${bs.queued}")
        row("sync", "${bs.syncErrMs} ms" + (b.driftMs?.let { " · drift $it ms" } ?: ""))
        row("show", if (bs.showLoaded) "${bs.showCount} cues · ${bs.showDurMs} ms · next ${bs.nextCue} · t ${bs.showMs}" else "none loaded")
        if (bs.armLeftMs > 0 && b.armed) row("disarm", "in ${bs.armLeftMs / 1000} s", Amber)
        row("fw", "${b.release ?: "fw${bs.fw}"} · ${b.hw ?: "?"}" + when (b.loraCap) { 1 -> " · LoRa"; 0 -> " · no LoRa"; else -> "" } + if (b.ota == true) " · OTA" else "")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            Switch(checked = b.token != null, onCheckedChange = { on -> if (on) f.arm(b.no) else f.disarm(b.no) },
                   enabled = b.token != null || b.canArm(f.safetyOn, f.uploading, f.testMode),
                   colors = SwitchDefaults.colors(checkedTrackColor = Red, uncheckedTrackColor = Green.copy(alpha = 0.4f)))
            Text(when { b.busy && b.token == null -> "Arming…"; b.token != null -> "ARMED"; else -> "Arm" },
                 color = if (b.token != null) Red else Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) { (1..ch).take(8).forEach { c -> ChannelSelect(f, b, c) } }
        if (ch > 8) Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) { (9..ch).forEach { c -> ChannelSelect(f, b, c) } }
        if (b.checks.isNotEmpty()) FireResults(f, b)
        if (b.token == null) b.armChecks(f.safetyOn, f.testMode).filter { !it.second }.takeIf { it.isNotEmpty() }?.let { l ->
            Text("To arm: " + l.joinToString(" · ") { it.first }, color = Amber, fontSize = 12.sp)
        }
    }
}

// ===================================================================== raw log
private enum class LogView(val label: String) { ALL("All"), EVENTS("Events"), RAW("Raw") }

/**
 * Events = the app's log (ms times). All = events + every command with its round trip + box
 * events. Raw = every line to and from the PyroLink, heartbeats and status lines included.
 * Box filter, pause, copy, save.
 */
@Composable
internal fun RawLogPanel(state: AppState, modifier: Modifier) {
    val f = state.fire
    var view by remember { mutableStateOf(LogView.ALL) }
    var boxFilter by remember { mutableStateOf<Int?>(null) }
    var paused by remember { mutableStateOf(false) }
    var boxMenu by remember { mutableStateOf(false) }
    var lines by remember { mutableStateOf<List<String>>(emptyList()) }
    fun build(): List<String> {
        val events = f.log.reversed().filter { e -> boxFilter == null || "Box $boxFilter" in e.text }.map { e -> "${e.time} · ${e.text}" + if (e.count > 1) "  ×${e.count}" else "" }
        if (view == LogView.EVENTS) return events.reversed()
        val t = f.traffic.snapshot().filter { l ->
            (boxFilter == null || l.box == boxFilter) && when (view) {
                LogView.RAW -> true
                else -> l.kind == com.gus.pyroigniter.desktop.fire.Traffic.Kind.CMD || l.kind == com.gus.pyroigniter.desktop.fire.Traffic.Kind.NOTE ||
                        l.kind == com.gus.pyroigniter.desktop.fire.Traffic.Kind.EVENT
            }
        }.map { it.toString() }
        val merged = if (view == LogView.RAW) t else (t + events).sortedBy { it.take(12) }
        return merged.takeLast(1500).reversed()
    }
    androidx.compose.runtime.LaunchedEffect(view, boxFilter, paused) {
        while (true) { if (!paused) lines = build(); kotlinx.coroutines.delay(250) }
    }
    Column(modifier.clip(RoundedCornerShape(10.dp)).background(CardBg).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionTitle("Log", Modifier.padding(end = 4.dp))
            LogView.entries.forEach { v -> Pill(v.label, selected = view == v, color = Flame) { view = v } }
            Box {
                Pill(boxFilter?.let { "Box $it ▾" } ?: "All boxes ▾", selected = boxFilter != null) { boxMenu = true }
                DropdownMenu(boxMenu, onDismissRequest = { boxMenu = false }) {
                    DropdownMenuItem(text = { Text("All boxes") }, onClick = { boxFilter = null; boxMenu = false })
                    f.boxes.forEach { b -> DropdownMenuItem(text = { Text(b.label) }, onClick = { boxFilter = b.no; boxMenu = false }) }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${lines.size} lines" + if (paused) " · PAUSED" else "", color = if (paused) Amber else Muted, fontSize = 11.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { paused = !paused }) { Text(if (paused) "Resume" else "Pause", fontSize = 12.sp) }
            TextButton(onClick = { java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(lines.reversed().joinToString("\n")), null); state.message = "Log copied" }) { Text("Copy", fontSize = 12.sp) }
            TextButton(onClick = {
                com.gus.pyroigniter.desktop.FileDialogs.save("Save log", "pyroigniter-log-" + java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".txt", "txt")
                    ?.let { it.writeText(lines.reversed().joinToString("\n")); state.message = "Saved ${it.name}" }
            }) { Text("Save", fontSize = 12.sp) }
        }
        androidx.compose.foundation.lazy.LazyColumn(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            items(lines.size) { i ->
                val l = lines[i]
                Text(l, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = when {
                    "✗" in l || "REFUSED" in l || "\"evt\":\"rejected\"" in l -> Red
                    "⚠" in l || "✋" in l -> Amber
                    " → " in l.take(16) -> Accent
                    "✓" in l -> Green
                    "\"t\":\"status\"" in l || "\"t\":\"link\"" in l || l.endsWith("PING") -> Muted
                    else -> Color.White
                })
            }
        }
    }
}
