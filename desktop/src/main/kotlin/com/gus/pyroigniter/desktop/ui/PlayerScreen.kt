package com.gus.pyroigniter.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.desktop.AppState
import com.gus.pyroigniter.desktop.fire.ShowSync
import com.gus.pyroigniter.desktop.fire.Via
import com.gus.pyroigniter.desktop.fire.FireCheck
import com.gus.pyroigniter.show.Plan
import com.gus.pyroigniter.show.PlannedCue
import kotlin.math.abs
import kotlin.math.max

/**
 * Player: runs the open show on the boxes together with its music.
 * Steps top to bottom on the left; the live clock, cues and timing checks on the right.
 */
@Composable
fun PlayerScreen(state: AppState) {
    val show = state.openShow ?: return
    val plan = state.plan ?: return
    val f = state.fire
    var confirm by remember { mutableStateOf(false) }

    // The show clock, read straight from the sync loop every frame.
    var clockMs by remember { mutableLongStateOf(0L) }
    var running by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { while (true) { withFrameNanos { }; clockMs = f.clockMs; running = f.clockRunning } }

    Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // ------------------------------------------------------------ steps
        Column(Modifier.width(400.dp).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Panel {
                SectionTitle("Run the show")
                val up = f.uploadBlocker(plan)
                Step("1", "Upload to the boxes", done = plan.boxesUsed.all { f.box(it)?.signature == plan.signature(it) }) {
                    Button(onClick = { f.uploadShow(plan) }, enabled = up == null && !f.uploading) { Text(if (f.uploading) "Uploading…" else "Upload show") }
                    if (up != null) Text(up, color = Amber, fontSize = 12.sp)
                }
                Step("2", "Safety off", done = !f.safetyOn) {
                    Switch(checked = !f.safetyOn, onCheckedChange = { f.setSafety(!it) },
                           colors = SwitchDefaults.colors(checkedTrackColor = Red, uncheckedTrackColor = Green.copy(alpha = 0.5f)))
                }
                Step("3", "Arm the show's boxes", done = plan.boxesUsed.all { f.box(it)?.token != null }) {
                    Button(onClick = { f.armShowBoxes(plan) }, enabled = !f.safetyOn && f.run == null,
                           colors = ButtonDefaults.buttonColors(containerColor = Red)) { Text("ARM ${plan.boxesUsed.size} box(es)") }
                }
                val blocker = f.startBlocker(plan)
                Step("4", "Start", done = f.run != null) {
                    Button(onClick = { confirm = true; state.dialogsOpen++ }, enabled = blocker == null,
                           colors = ButtonDefaults.buttonColors(containerColor = Red, contentColor = Color.White),
                           modifier = Modifier.height(52.dp)) {
                        Text((if (f.testMode) "▶ START TEST RUN" else "▶ START SHOW") + if (state.music != null) " + MUSIC" else "", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                    if (blocker != null && f.run == null) Text(blocker, color = Amber, fontSize = 12.sp)
                }
                Spacer(Modifier.height(6.dp))
                AbortButton(f, modifier = Modifier.fillMaxWidth())
                if (f.musicPlaying && f.run == null)
                    OutlinedButton(onClick = { f.stopMusic() }, modifier = Modifier.fillMaxWidth()) { Text("Stop music") }
            }
            BoxesPanel(state, plan)
            MusicPanel(state, plan)
        }
        // ------------------------------------------------------------ live
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ClockPanel(state, plan, clockMs, running)
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CueList(state, plan, clockMs, running, Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.width(360.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    TimingPanel(state, plan)
                    LogPanel(f, Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
    }

    if (confirm) {
        var clear by remember { mutableStateOf(false) }
        DisposableEffect(Unit) { onDispose { state.dialogsOpen = (state.dialogsOpen - 1).coerceAtLeast(0) } }
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(if (f.testMode) "Test-run “${show.name}”?" else "Start “${show.name}”?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${plan.cues.size} cues on ${plan.boxesUsed.size} box(es) · ${Planner_formatTime(plan.showLengthS)} · ${state.countdownS} s countdown")
                    Text(state.music?.let { "Music: ${it.file.name}, starts at show time ${fmtNum(state.openExtras.musicOffsetS)} s" }
                         ?: "No music: the boxes run on the PyroLink clock alone.")
                    if (f.testMode) Text("🧪 NO-MATCH TEST RUN: the outputs will be energized with nothing connected.", color = TestPurple, fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { clear = !clear }) {
                        Checkbox(clear, onCheckedChange = { clear = it })
                        Text(if (f.testMode) "No e-matches are connected to any box, and no leads are touching anything."
                             else "The firing area is clear and everyone is at a safe distance.")
                    }
                }
            },
            confirmButton = {
                Button(onClick = { confirm = false; state.startLiveShow() }, enabled = clear,
                       colors = ButtonDefaults.buttonColors(containerColor = Red)) { Text("START") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}

private fun Planner_formatTime(s: Double) = com.gus.pyroigniter.show.Planner.formatTime(s)

@Composable
private fun Step(n: String, title: String, done: Boolean, content: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(24.dp).clip(RoundedCornerShape(50)).background(if (done) Green else CardBg2), contentAlignment = Alignment.Center) {
            Text(if (done) "✓" else n, color = if (done) Color.Black else Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun MusicPanel(state: AppState, plan: Plan) {
    val m = state.music
    val locked = state.fire.run != null
    Panel {
        SectionTitle("Music")
        Text(m?.let { "${it.file.name} · ${clock(it.durationS)}" } ?: "No music. Add a track from the music button on the Timeline tab.",
             color = if (m != null) Color.White else Amber, fontSize = 13.sp)
        if (m != null) Text("Starts at show time ${fmtNum(state.openExtras.musicOffsetS)} s (set on the Timeline)." +
                            if (plan.offsetS > 0) " Board T=0 is ${fmtNum(plan.offsetS)} s before show time 0." else "",
                            color = Muted, fontSize = 12.sp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Countdown ${state.countdownS} s · speaker delay ${state.audioLatencyMs} ms", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
            if (!locked) TextButton(onClick = { state.settingsSection = com.gus.pyroigniter.desktop.SettingsSection.PLAYER
                                                 state.fire.openPanel(com.gus.pyroigniter.desktop.fire.PanelTab.SETTINGS) }) { Text("Change in Settings") }
        }
    }
}

@Composable
private fun BoxesPanel(state: AppState, plan: Plan) {
    val f = state.fire
    Panel {
        SectionTitle("Boxes in this show")
        if (plan.cues.isEmpty()) Text("The show has no cues yet.", color = Muted, fontSize = 13.sp)
        plan.boxesUsed.forEach { no ->
            val b = f.box(no)
            val used = plan.cuesFor(no).map { it.channel }
            val contOk = b?.let { used.count { ch -> it.board.cont(ch) } } ?: 0
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Box $no", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.width(54.dp))
                when {
                    b == null -> Badge("NOT LINKED", Muted)
                    !b.fresh() -> Badge("STALE", Muted)
                    else -> Badge(b.board.state, if (b.board.state == "SAFE") Green else Red)
                }
                if (b != null) {
                    Text("key ${if (b.board.keyIn) "in" else "OUT"}", color = if (b.board.keyIn) Color.White else Amber, fontSize = 12.sp)
                    BatteryLine(b, compact = true)
                    Text("cont $contOk/${used.size}", color = if (contOk == used.size) Color.White else Amber, fontSize = 12.sp)
                    Text(if (b.signature == plan.signature(no)) "loaded ✓" else "not loaded", color = if (b.signature == plan.signature(no)) Green else Muted, fontSize = 12.sp)
                    if (b.via == Via.LORA) Badge("LoRa", Amber)
                }
            }
        }
        if (state.fire.link.name != "ONLINE") OutlinedButton(onClick = { f.openPanel(com.gus.pyroigniter.desktop.fire.PanelTab.CONNECT) }) { Text("Connect the PyroLink…") }
    }
}

@Composable
private fun ClockPanel(state: AppState, plan: Plan, clockMs: Long, running: Boolean) {
    val f = state.fire
    val m = state.music
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(when {
                        running -> ShowSync.tClock(clockMs)
                        f.lastResult != null -> f.lastResult!!
                        else -> "Ready"
                     },
                     color = if (running && clockMs < 0) Amber else if (running) Red else Color.White,
                     fontSize = if (running) 64.sp else 28.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                if (running && m != null) {
                    val song = ShowSync.songPosFromBoard(clockMs.toDouble(), state.openExtras.musicOffsetS, plan.offsetS)
                    Text(if (song < 0) "Music starts in ${clock(-song)}" else "Music ${clock(song)} / ${clock(m.durationS)}" +
                         if (f.musicPlaying) "  ·  music lock ${"%+d".format(f.syncErrMs)} ms" else "",
                         color = Muted, fontSize = 14.sp)
                }
                if (running && m == null) Text("No music · PyroLink clock", color = Muted, fontSize = 14.sp)
                if (f.testMode) Text("🧪 NO-MATCH TEST — nothing connected", color = TestPurple, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                f.run?.failed?.takeIf { it.isNotEmpty() }?.let { bad ->
                    Text("✗ ${bad.sorted().joinToString { "Box $it" }} aborted by the post-fire check", color = Red, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                plan.boxesUsed.mapNotNull { f.box(it) }.filter { it.via == Via.LORA }.takeIf { it.isNotEmpty() }?.let { l ->
                    Text("⚠ ${l.joinToString { it.label }} on LoRa backup", color = Amber, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            val fired = f.cueHits.size
            Stat("Cues fired", "$fired / ${plan.cues.size}")
            val confirmed = plan.cues.count { c -> f.boxes.firstOrNull { it.no == c.box }?.checks?.get(c.channel) == FireCheck.CONFIRMED }
            if (fired > 0) Stat("Confirmed", "$confirmed / $fired")
        }
        // progress bar with cue ticks
        val total = max(plan.showLengthS, 1.0) * 1000
        Canvas(Modifier.fillMaxWidth().height(26.dp)) {
            drawRect(CardBg2, size = size)
            plan.cues.forEach { c ->
                val x = (c.actualMs / total * size.width).toFloat()
                val hit = f.cueHits.any { it.box == c.box && it.channel == c.channel }
                drawRect(if (hit) Amber else channelColor(c.channel), Offset(x - 1f, 3f), Size(2.5f, size.height - 6f))
            }
            if (running && clockMs >= 0) {
                val x = (clockMs / total * size.width).toFloat().coerceAtMost(size.width)
                drawRect(Color.White, Offset(x - 1.5f, 0f), Size(3f, size.height))
            }
        }
    }
}

@Composable
private fun CueList(state: AppState, plan: Plan, clockMs: Long, running: Boolean, modifier: Modifier) {
    val f = state.fire
    val cues = plan.cues.sortedWith(compareBy({ it.actualMs }, { it.box }, { it.channel }))
    val list = rememberLazyListState()
    val nextIdx = if (running) cues.indexOfFirst { it.actualMs > clockMs }.let { if (it < 0) cues.size else it } else 0
    LaunchedEffect(nextIdx) { if (running && nextIdx > 2) list.animateScrollToItem(nextIdx - 2) }
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(CardBg).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionTitle("Cues")
        LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(cues, key = { "${it.box}:${it.channel}" }) { c -> CueRow(c, f.cueHits.firstOrNull { it.box == c.box && it.channel == c.channel }?.actualMs,
                                                                               next = running && cues.getOrNull(nextIdx) === c, multiBox = plan.boxesUsed.size > 1,
                                                                               check = f.boxes.firstOrNull { it.no == c.box }?.checks?.get(c.channel),
                                                                               strict = f.strictFireCheck) }
        }
    }
}

@Composable
private fun CueRow(c: PlannedCue, firedAt: Long?, next: Boolean, multiBox: Boolean, check: FireCheck? = null, strict: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(if (next) Amber.copy(alpha = 0.2f) else Color.Transparent).padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(ShowSync.tClock(c.actualMs), color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 13.sp, modifier = Modifier.width(90.dp))
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(50)).background(channelColor(c.channel)))
        Text(if (multiBox) "B${c.box} · ch ${c.channel}" else "ch ${c.channel}", color = Color.White, fontSize = 13.sp, modifier = Modifier.width(90.dp))
        Text(c.effects.joinToString(", ") { it.effect.name }, color = Muted, fontSize = 13.sp, maxLines = 1, modifier = Modifier.weight(1f))
        if (firedAt != null) {
            val d = firedAt - c.actualMs
            Text("🔥 ${"%+d".format(d)} ms", color = if (abs(d) <= 50) Green else Amber, fontSize = 12.sp)
        }
        when (check) {
            FireCheck.PENDING -> Text("checking…", color = Muted, fontSize = 12.sp)
            FireCheck.CONFIRMED -> Text("✓ confirmed", color = Green, fontSize = 12.sp)
            FireCheck.CLOSED -> Text(if (strict) "✗ FAIL: still closed" else "⚠ still closed", color = if (strict) Red else Amber, fontSize = 12.sp)
            FireCheck.UNKNOWN -> Text("? no check", color = Muted, fontSize = 12.sp)
            null -> {}
        }
    }
}

@Composable
private fun TimingPanel(state: AppState, plan: Plan) {
    val f = state.fire
    Panel {
        SectionTitle("Timing check")
        Text("Each box reports how far its clock was from the PyroLink's music clock.", color = Muted, fontSize = 11.sp)
        plan.boxesUsed.forEach { no ->
            val b = f.box(no)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Box $no", color = Color.White, fontSize = 13.sp, modifier = Modifier.width(54.dp))
                if (b?.via == Via.LORA) Text("LoRa", color = Amber, fontSize = 12.sp)
                if (b == null || !b.fresh()) Text("—", color = Muted, fontSize = 13.sp)
                else {
                    val drift = b.driftMs
                    Text("sync ${"%+d".format(b.board.syncErrMs)} ms", color = if (abs(b.board.syncErrMs) <= 20) Green else Amber, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                    Text(if (drift != null) "clock ${"%+d".format(drift)} ms" else b.board.state.lowercase(), color = Muted, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}
