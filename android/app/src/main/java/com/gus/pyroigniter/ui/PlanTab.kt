package com.gus.pyroigniter.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.clickable
import androidx.compose.material3.Button
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.IgniterViewModel
import com.gus.pyroigniter.UiState
import com.gus.pyroigniter.show.Planner
import com.gus.pyroigniter.show.Severity

@Composable
fun PlanTab(ui: UiState, vm: IgniterViewModel) {
    val show = ui.selectedShow
    var designing by rememberSaveable { mutableStateOf(false) }
    if (designing && show != null) { LayoutDesigner(show, vm, onClose = { designing = false }); return }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (show == null) { Panel { Text("Create or pick a show on the Shows tab first.", color = Muted) }; return@Column }
        val plan = remember(show) { Planner.plan(show) }
        val rig = show.rig

        Text(show.name, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)

        Panel {
            SectionTitle("Summary")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Stat("Length", Planner.formatTime(plan.showLengthS))
                Stat("Cues", "${plan.channelsUsed}/${rig.boardChannels * rig.boxes}")
                Stat("Boxes", "${plan.boxesUsed.size}/${rig.boxes}")
                Stat("Effects", "${show.effects.size}")
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Stat("E-matches", "${plan.matchesToBring}", Amber)
                Stat("${rig.fuseName}", if (plan.fuseToBringInches > 0) Planner.formatLength(plan.fuseToBringInches) else "none", Amber)
                Stat("Chains", "${plan.chainedConnections}")
            }
        }

        if (plan.issues.isNotEmpty()) {
            Panel {
                SectionTitle("Checks")
                plan.issues.sortedBy { it.severity }.forEach { i ->
                    val (g, c) = when (i.severity) { Severity.ERROR -> "⛔" to Red; Severity.WARNING -> "⚠" to Amber; Severity.INFO -> "ℹ" to Accent }
                    Row { Text(g, color = c, modifier = Modifier.width(24.dp)); Text(i.message, color = Color.White, fontSize = 13.sp) }
                }
            }
        }

        Panel {
            SectionTitle("Shopping / prep list")
            Bullet("${plan.matchesNeeded} e-matches for ${plan.channelsUsed} cues" +
                   (if (rig.matchesPerCue > 1) " (${rig.matchesPerCue} per cue)" else "") +
                   " + ${rig.spareMatches} spare = ${plan.matchesToBring}")
            if (plan.fuseInches > 0) {
                Bullet("${rig.fuseName}: ${Planner.formatLength(plan.fuseInches)} needed, bring " +
                       "${Planner.formatLength(plan.fuseToBringInches)} (+${rig.fuseSparePercent}%)")
                Bullet("Longest single delay: ${Planner.formatLength(plan.longestDelayFuseIn)}")
                Bullet("Burn-test 12 in of your ${rig.fuseName} first — the plan assumes ${fmtNum(rig.fuseSecondsPerInch)} s/in")
            } else Bullet("No delay fuse needed — every effect has its own channel")
            Bullet("${plan.channelsUsed} channel leads / clips" +
                   if (plan.boxesUsed.size > 1) " across ${plan.boxesUsed.size} boxes — each with a charged battery and its key" else ", firing battery charged, arm key")
        }

        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("Site layout")
                Spacer(Modifier.weight(1f))
                Button(onClick = { designing = true }) { Text(if (show.layout.effects.isEmpty()) "Design layout" else "Edit layout") }
            }
            if (show.layout.effects.isEmpty() && show.layout.boxes.isEmpty())
                Text("Lay out where each box, each effect and you will be on a 2D map of the site — with your " +
                     "keep-clear distance from the audience and lead-wire lengths.", color = Muted, fontSize = 13.sp)
            else LayoutPreview(show, Modifier.clickable { designing = true })
        }

        if (plan.cues.isNotEmpty()) {
            Panel { SectionTitle("Timeline"); ShowTimeline(plan) }

            Panel {
                SectionTitle("Cue sheet (rigging order)")
                if (plan.offsetS > 0) Text("Board T=0 is ${fmtNum(plan.offsetS)} s before show time 0.", color = Muted, fontSize = 12.sp)
                plan.cues.sortedWith(compareBy({ it.box }, { it.boardMs })).forEach { cue ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(26.dp).clip(CircleShape).background(channelColor(cue.channel)),
                                contentAlignment = Alignment.Center) {
                                Text("${cue.channel}", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text((if (rig.boxes > 1) "Box ${cue.box} · " else "") +
                                     "CH ${cue.channel} fires at T+${"%.2f".format(cue.actualMs / 1000.0)} s",
                                     color = Color.White, fontWeight = FontWeight.SemiBold)
                                if (cue.guardDelayMs > 0) Text("fuse guard: +${cue.guardDelayMs} ms late",
                                                               color = Amber, fontSize = 12.sp)
                            }
                            Spacer(Modifier.weight(1f))
                            Text("${rig.matchesPerCue}× match", color = Muted, fontSize = 12.sp)
                        }
                        cue.effects.forEach { pe ->
                            val how = if (pe.direct) "e-match straight into its fuse"
                                      else "chain ${"%.1f".format(pe.delayFuseS)} s → cut ${Planner.formatLength(pe.delayFuseIn)} ${rig.fuseName}"
                            val lead = show.layout.leadMetres(pe.effect)?.let { "; lead ≈ %.0f m".format(it) } ?: ""
                            Text("   • ${pe.effect.name} (${pe.effect.type.label}) — $how; effect at " +
                                 Planner.formatTime(pe.effect.effectTimeS) + lead, color = Muted, fontSize = 13.sp,
                                 modifier = Modifier.padding(start = 36.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Bullet(text: String) = Row {
    Text("•", color = Accent, modifier = Modifier.width(16.dp)); Text(text, color = Color.White, fontSize = 14.sp)
}
