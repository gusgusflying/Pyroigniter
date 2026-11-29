package com.gus.pyroigniter.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.IgniterViewModel
import com.gus.pyroigniter.RunKind
import com.gus.pyroigniter.UiState
import com.gus.pyroigniter.show.Plan
import com.gus.pyroigniter.show.Planner

private const val HOLD_TO_START_MS = 3000

@Composable
fun PlayTab(ui: UiState, vm: IgniterViewModel) {
    val show = ui.selectedShow
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (show == null) { Panel { Text("Create or pick a show on the Shows tab first.", color = Muted) }; return@Column }
        val plan = remember(show) { Planner.plan(show) }

        Text(show.name, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text("${plan.channelsUsed} cues on ${plan.boxesUsed.size} box(es) · ${Planner.formatTime(plan.showLengthS)}",
             color = Muted, fontSize = 13.sp)

        if (ui.advanced && ui.run == null) MusicStillPlaying(vm)
        if (ui.run?.kind == RunKind.SHOW) {
            LiveShow(ui, plan, if (ui.advanced) vm.conductor::masterMsNow else null)
            if (ui.advanced) AdvancedLive(ui, vm, plan)
        } else if (!ui.anyShowActive) {
            if (ui.advanced) AdvancedPreShow(ui, vm, show, plan)
            PreShow(ui, plan, vm)
        }

        if (plan.cues.isNotEmpty() && ui.run == null) Panel { SectionTitle("Timeline"); ShowTimeline(plan) }
        EventLog(ui.log)
    }
}

// ------------------------------------------------------------- pre-show
@Composable
private fun PreShow(ui: UiState, plan: Plan, vm: IgniterViewModel) {
    // Per-box readiness
    Panel {
        SectionTitle("Boxes for this show")
        if (plan.boxesUsed.isEmpty()) Text("No cues yet.", color = Muted)
        plan.boxesUsed.forEach { no ->
            val b = ui.box(no)
            val cues = plan.cuesFor(no)
            val open = b?.let { cues.map { c -> c.channel }.filterNot { ch -> b.board.cont(ch) } }.orEmpty()
            val uploaded = b != null && b.signature == plan.signature(no)
            Row(verticalAlignment = Alignment.CenterVertically) {
                BoxBadge(no)
                HSpace(10.dp)
                Column(Modifier.weight(1f)) {
                    Text("Box $no · ${cues.size} cues (ch ${cues.joinToString(",") { "${it.channel}" }})",
                         color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    val (txt, col) = when {
                        b == null -> "not connected" to Red
                        !b.statusFresh -> "no status" to Red
                        !uploaded -> "needs upload" to Amber
                        !b.board.keyIn -> "uploaded ✓ · key OUT" to Amber
                        open.isNotEmpty() -> "no continuity: ch ${open.joinToString(", ")}" to Red
                        !b.armed -> "uploaded ✓ · ready to arm" to Green
                        else -> "ARMED · ready" to Red
                    }
                    Text(txt, color = col, fontSize = 12.sp)
                }
                if (b != null) StatePill(b.board.state)
            }
        }
    }

    // Step 1: upload
    val uploadBlock = vm.uploadBlocker(ui, plan)
    val allUploaded = plan.boxesUsed.isNotEmpty() && plan.boxesUsed.all { ui.box(it)?.signature == plan.signature(it) }
    Button(
        onClick = { vm.uploadShow(plan) }, enabled = uploadBlock == null && !ui.uploading,
        modifier = Modifier.fillMaxWidth().height(52.dp),
    ) {
        if (ui.uploading) CircularProgressIndicator(Modifier.height(20.dp), strokeWidth = 2.dp, color = Color.White)
        else Text(if (allUploaded) "Re-upload show" else "1 · Upload show to ${plan.boxesUsed.size} box(es)")
    }
    if (uploadBlock != null && !allUploaded) Text(uploadBlock, color = Muted, fontSize = 12.sp)

    // Step 2: safety + arm
    val showBoxes = plan.boxesUsed.mapNotNull { ui.box(it) }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (ui.safetyOn) "SAFETY ON" else "SAFETY OFF", color = if (ui.safetyOn) Green else Red,
                     fontSize = 18.sp, fontWeight = FontWeight.Black)
                Text("2 · Keys in, safety off, then arm", color = Muted, fontSize = 12.sp)
            }
            Switch(checked = !ui.safetyOn, onCheckedChange = { vm.setSafety(!it) },
                   colors = SwitchDefaults.colors(checkedTrackColor = Red, uncheckedTrackColor = Green,
                                                  uncheckedThumbColor = Color.White))
        }
        if (showBoxes.any { it.board.live }) {
            Button(onClick = vm::disarmAll, modifier = Modifier.fillMaxWidth().height(56.dp),
                   colors = ButtonDefaults.buttonColors(containerColor = Green)) {
                Text("DISARM ALL", fontSize = 20.sp, fontWeight = FontWeight.Black)
            }
        }
        val canArmAny = showBoxes.any { !it.board.live && it.canArm(ui.safetyOn, ui.uploading) }
        if (showBoxes.any { !it.armed }) {
            Button(onClick = { vm.armShowBoxes(plan) }, enabled = canArmAny,
                   modifier = Modifier.fillMaxWidth().height(56.dp),
                   colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color.Black)) {
                Text(if (showBoxes.size > 1) "ARM ${showBoxes.size} BOXES" else "ARM", fontSize = 20.sp, fontWeight = FontWeight.Black)
            }
            Text("Boxes stay armed for 60 s without activity — arm right before you start.", color = Muted, fontSize = 12.sp)
        }
    }

    // Step 3: countdown length
    CountdownPicker(ui.countdownS, enabled = true, onChange = vm::setCountdown)

    // Step 4: hold to start
    val blocker = vm.startBlocker(ui, plan)
    HoldButton(
        enabled = blocker == null && !ui.anyShowActive, holdMs = HOLD_TO_START_MS,
        modifier = Modifier.fillMaxWidth().height(110.dp), shape = RoundedCornerShape(20.dp),
        activeColor = Red, onComplete = { vm.startShow(plan) },
        onPressedChange = vm::fireButtonHeld,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("START SHOW", fontSize = 30.sp, fontWeight = FontWeight.Black,
                 color = if (blocker == null) Color.White else Color(0xFF555B61))
            Text(blocker ?: "hold ${HOLD_TO_START_MS / 1000} s — ${fmtCountdown(ui.countdownS)} countdown on every box",
                 fontSize = 12.sp, color = if (blocker == null) Color.White else Color(0xFF6A7178))
        }
    }
}

// ------------------------------------------------------------- live show
@Composable
private fun LiveShow(ui: UiState, plan: Plan, master: (() -> Long?)? = null) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) withFrameMillis { now = SystemClock.elapsedRealtime() } }
    // advanced mode: the music-locked show clock the boxes are being kept on
    val clockMs = master?.invoke() ?: ui.run?.clockMs(now) ?: 0
    val fired = ui.cueHits.size
    val total = plan.cues.size

    Panel {
        LinearProgressIndicator(
            progress = { if (plan.showLengthS <= 0) 0f else (clockMs / 1000.0 / plan.showLengthS).toFloat().coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(), color = Accent,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Stat("Cues fired", "$fired/$total", Amber)
            val firedSet = ui.cueHits.map { it.box to it.channel }.toSet()
            val next = plan.cues.sortedBy { it.actualMs }.firstOrNull { (it.box to it.channel) !in firedSet }
            Stat("Next", next?.let {
                "B${it.box}·${it.channel} in ${"%.1f".format(((it.actualMs - clockMs) / 1000.0).coerceAtLeast(0.0))}s"
            } ?: "—")
        }
        ShowTimeline(plan, playheadS = if (clockMs < 0) null else clockMs / 1000.0,
                     fired = ui.cueHits.map { it.box to it.channel }.toSet())
        Text("Pulling any key, losing any box or leaving the app stops every box.", color = Muted, fontSize = 12.sp)
    }
}
