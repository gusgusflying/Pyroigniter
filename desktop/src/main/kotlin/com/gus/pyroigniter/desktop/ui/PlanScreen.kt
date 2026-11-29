package com.gus.pyroigniter.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.desktop.AppState
import com.gus.pyroigniter.desktop.EditorTab
import com.gus.pyroigniter.desktop.Exports
import com.gus.pyroigniter.desktop.FileDialogs
import com.gus.pyroigniter.show.Plan
import com.gus.pyroigniter.show.Planner
import com.gus.pyroigniter.show.Severity
import java.awt.Desktop
import java.io.File
import kotlin.math.max

@Composable
fun PlanScreen(state: AppState) {
    val show = state.openShow ?: return
    val plan = state.plan ?: return
    val rig = show.rig
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 1100.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(show.name, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { printCueSheet(state) }) { Text("Printable cue sheet") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { exportCsv(state) }) { Text("Export CSV") }
            }

            Panel {
                SectionTitle("Summary")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Stat("Length", Planner.formatTime(plan.showLengthS))
                    Stat("Cues", "${plan.channelsUsed}/${rig.boardChannels * rig.boxes}")
                    Stat("Boxes", "${plan.boxesUsed.size}/${rig.boxes}")
                    Stat("Effects", "${show.effects.size}")
                    Stat("E-matches", "${plan.matchesToBring}", Amber)
                    Stat(rig.fuseName, if (plan.fuseToBringInches > 0) Planner.formatLength(plan.fuseToBringInches) else "none", Amber)
                    Stat("Chains", "${plan.chainedConnections}")
                }
            }

            if (plan.issues.isNotEmpty()) Panel {
                SectionTitle("Checks")
                plan.issues.sortedBy { it.severity }.forEach { i ->
                    val (g, c) = when (i.severity) { Severity.ERROR -> "ERROR" to Red; Severity.WARNING -> "WARN" to Amber; Severity.INFO -> "INFO" to Accent }
                    Row { Text(g, color = c, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(52.dp)); Text(i.message, color = Color.White, fontSize = 13.sp) }
                }
            }

            Panel {
                SectionTitle("Shopping / prep list")
                Bullet("${plan.matchesNeeded} e-matches for ${plan.channelsUsed} cues" +
                       (if (rig.matchesPerCue > 1) " (${rig.matchesPerCue} per cue)" else "") + " + ${rig.spareMatches} spare = ${plan.matchesToBring}")
                if (plan.fuseInches > 0) {
                    Bullet("${rig.fuseName}: ${Planner.formatLength(plan.fuseInches)} needed, bring ${Planner.formatLength(plan.fuseToBringInches)} (+${rig.fuseSparePercent}%)")
                    Bullet("Longest single delay: ${Planner.formatLength(plan.longestDelayFuseIn)}")
                    Bullet("Burn-test 12 in of your ${rig.fuseName} first. The plan assumes ${fmtNum(rig.fuseSecondsPerInch)} s/in")
                } else Bullet("No delay fuse needed. Every effect has its own channel")
                val leads = show.effects.mapNotNull { show.layout.leadMetres(it) }
                if (leads.isNotEmpty()) Bullet("Lead wire ≈ %.0f m in total (box → effect, +25 %% slack)".format(leads.sum()))
                Bullet("${plan.channelsUsed} channel leads / clips" +
                       if (plan.boxesUsed.size > 1) " across ${plan.boxesUsed.size} boxes, each with a charged battery and its key" else ", firing battery charged, arm key")
            }

            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("Site layout", Modifier.weight(1f))
                    OutlinedButton(onClick = { state.tab = EditorTab.SITE }) { Text(if (show.layout.effects.isEmpty()) "Design layout" else "Edit layout") }
                }
                if (show.layout.effects.isEmpty() && show.layout.boxes.isEmpty())
                    Text("Lay out where each box, each effect and you will be on a 2D map of the site, with your keep-clear distance from the audience and lead-wire lengths.",
                         color = Muted, fontSize = 13.sp)
                else SiteMap(state, interactive = false, modifier = Modifier.fillMaxWidth().height(260.dp))
            }

            if (plan.cues.isNotEmpty()) {
                Panel { SectionTitle("Firing timeline (board clock)"); CueTimeline(plan, rig.boxes > 1) }
                Panel {
                    SectionTitle("Cue sheet (rigging order)")
                    if (plan.offsetS > 0) Text("Board T=0 is ${fmtNum(plan.offsetS)} s before show time 0.", color = Muted, fontSize = 12.sp)
                    plan.cues.sortedWith(compareBy({ it.box }, { it.boardMs })).forEach { cue ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(26.dp).clip(CircleShape).background(channelColor(cue.channel)), contentAlignment = Alignment.Center) {
                                    Text("${cue.channel}", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text((if (rig.boxes > 1) "Box ${cue.box} · " else "") + "CH ${cue.channel} fires at T+${"%.2f".format(cue.actualMs / 1000.0)} s",
                                         color = Color.White, fontWeight = FontWeight.SemiBold)
                                    if (cue.guardDelayMs > 0) Text("fuse guard: +${cue.guardDelayMs} ms late", color = Amber, fontSize = 12.sp)
                                }
                                Text("${rig.matchesPerCue}× match", color = Muted, fontSize = 12.sp)
                            }
                            cue.effects.forEach { pe ->
                                val how = if (pe.direct) "e-match straight into its fuse"
                                          else "chain ${"%.1f".format(pe.delayFuseS)} s → cut ${Planner.formatLength(pe.delayFuseIn)} ${rig.fuseName}"
                                val lead = show.layout.leadMetres(pe.effect)?.let { "; lead ≈ %.0f m".format(it) } ?: ""
                                Text("• ${pe.effect.name} (${pe.effect.type.label}) — $how; effect at ${Planner.formatTime(pe.effect.effectTimeS)}$lead",
                                     color = Muted, fontSize = 13.sp, modifier = Modifier.padding(start = 36.dp))
                            }
                        }
                        HorizontalDivider(color = Line)
                    }
                }
            }
            Text("To fire this show, use the Player tab (Ctrl+4) with a PyroLink plugged in, or export it (File → Export show) and fire it from the phone.",
                 color = Muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun Bullet(text: String) = Row {
    Text("•", color = Accent, modifier = Modifier.width(16.dp)); Text(text, color = Color.White, fontSize = 14.sp)
}

/** One row per cue on the board clock: the e-match fire, and each effect it sets off. */
@Composable
private fun CueTimeline(plan: Plan, multiBox: Boolean) {
    val measurer = rememberTextMeasurer()
    val cues = plan.cues.sortedWith(compareBy({ it.box }, { it.channel }))
    val rowH = 22f
    Canvas(Modifier.fillMaxWidth().height((cues.size * rowH + 24).dp.coerceAtMost(600.dp))) {
        val gutter = 64f
        val total = max(plan.showLengthS, 1.0)
        val rh = (size.height - 20f) / cues.size
        fun x(t: Double) = gutter + ((t / total) * (size.width - gutter - 8)).toFloat()
        cues.forEachIndexed { i, c ->
            val y = i * rh
            textAt(measurer, if (multiBox) "B${c.box} · ${c.channel}" else "CH ${c.channel}", Offset(0f, y + rh / 2 - 8), TextStyle(color = Muted, fontSize = 11.sp))
            c.effects.forEach { pe ->
                val st = pe.effect.effectTimeS + plan.offsetS + c.guardDelayMs / 1000.0
                drawRoundRect(channelColor(c.channel).copy(alpha = 0.8f), Offset(x(st), y + rh * 0.2f),
                              Size(max(3f, x(st + pe.effect.durationS) - x(st)), rh * 0.6f), CornerRadius(3f))
            }
            val fx = x(c.actualMs / 1000.0)
            drawLine(if (c.guardDelayMs > 0) Amber else Color.White, Offset(fx, y + 2), Offset(fx, y + rh - 2), 2f)
        }
        val step = listOf(1.0, 5.0, 10.0, 15.0, 30.0, 60.0, 120.0, 300.0).first { total / it <= 12 }
        var t = 0.0
        while (t <= total) {
            textAt(measurer, clock(t).removeSuffix(".0"), Offset(x(t), size.height - 16), TextStyle(color = Muted, fontSize = 10.sp))
            t += step
        }
    }
}

private fun exportCsv(state: AppState) {
    val show = state.openShow ?: return; val plan = state.plan ?: return
    FileDialogs.save("Export cue sheet (CSV)", FileDialogs.safeFileName(show.name) + " cue sheet.csv", "csv")?.let {
        it.writeText(Exports.cueSheetCsv(show, plan)); state.message = "Saved ${it.name}"
    }
}

fun printCueSheet(state: AppState) {
    val show = state.openShow ?: return; val plan = state.plan ?: return
    val f = FileDialogs.save("Save printable cue sheet", FileDialogs.safeFileName(show.name) + " cue sheet.html", "html") ?: return
    f.writeText(Exports.cueSheetHtml(show, plan))
    openInBrowser(state, f)
}

fun openInBrowser(state: AppState, f: File) {
    runCatching { Desktop.getDesktop().browse(f.toURI()) }
        .onSuccess { state.message = "Opened ${f.name}. Print it from your browser." }
        .onFailure { state.message = "Saved ${f.name}" }
}
