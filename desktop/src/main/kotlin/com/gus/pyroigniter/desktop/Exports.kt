package com.gus.pyroigniter.desktop

import com.gus.pyroigniter.show.Plan
import com.gus.pyroigniter.show.Planner
import com.gus.pyroigniter.show.Severity
import com.gus.pyroigniter.show.Show
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Cue sheets to take to the field: CSV for spreadsheets, HTML to print. */
object Exports {

    fun cueSheetCsv(show: Show, plan: Plan): String {
        val sb = StringBuilder("Box,Channel,Fires at T+ (s),Fuse guard delay (ms),Effect,Type,Effect at (show clock),Built-in fuse (s),Hookup,Delay fuse cut (in),Lead wire (m)\n")
        plan.cues.sortedWith(compareBy({ it.box }, { it.boardMs })).forEach { c ->
            c.effects.forEach { pe ->
                val e = pe.effect
                sb.append(listOf(
                    c.box, c.channel, "%.2f".format(c.actualMs / 1000.0), c.guardDelayMs, csv(e.name), csv(e.type.label),
                    Planner.formatTime(e.effectTimeS), fmt(e.builtInDelayS),
                    if (pe.direct) "direct" else "chain %.1f s".format(pe.delayFuseS),
                    if (pe.direct) "" else "%.1f".format(pe.delayFuseIn),
                    show.layout.leadMetres(e)?.let { "%.0f".format(it) } ?: "",
                ).joinToString(",")).append('\n')
            }
        }
        return sb.toString()
    }

    fun cueSheetHtml(show: Show, plan: Plan): String {
        val rig = show.rig
        val when_ = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        val issues = plan.issues.sortedBy { it.severity }.joinToString("") { i ->
            val cls = when (i.severity) { Severity.ERROR -> "err"; Severity.WARNING -> "warn"; Severity.INFO -> "info" }
            "<li class=\"$cls\">${esc(i.message)}</li>"
        }
        val leads = show.effects.mapNotNull { show.layout.leadMetres(it) }
        val boxes = plan.boxesUsed.joinToString("") { b ->
            val rows = plan.cuesFor(b).sortedBy { it.boardMs }.joinToString("") { c ->
                val fx = c.effects.joinToString("<br>") { pe ->
                    val how = if (pe.direct) "e-match straight into its fuse"
                              else "chain %.1f s → cut <b>%s</b> %s".format(pe.delayFuseS, Planner.formatLength(pe.delayFuseIn), esc(rig.fuseName))
                    val lead = show.layout.leadMetres(pe.effect)?.let { "; lead ≈ %.0f m".format(it) } ?: ""
                    "${esc(pe.effect.name)} <span class=\"m\">(${esc(pe.effect.type.label)}, effect at ${Planner.formatTime(pe.effect.effectTimeS)})</span> — $how$lead"
                }
                "<tr><td class=\"ch\">${c.channel}</td><td>T+%.2f s%s</td><td>$fx</td><td>${rig.matchesPerCue}×</td><td class=\"tick\">☐</td></tr>"
                    .format(c.actualMs / 1000.0, if (c.guardDelayMs > 0) "<br><span class=\"warn\">+${c.guardDelayMs} ms guard</span>" else "")
            }
            "<h2>Box $b</h2><table><tr><th>CH</th><th>Fires</th><th>Effects and hookup</th><th>Matches</th><th>Rigged</th></tr>$rows</table>"
        }
        return """<!DOCTYPE html><html><head><meta charset="utf-8"><title>${esc(show.name)} — cue sheet</title>
<style>
body{font:13px/1.4 system-ui,Segoe UI,Arial,sans-serif;margin:24px;color:#111}
h1{margin:0 0 2px}h2{margin:22px 0 6px;border-bottom:2px solid #111}
.m{color:#666}.sum{display:flex;gap:28px;margin:12px 0}.sum div b{display:block;font-size:18px}
table{border-collapse:collapse;width:100%}th,td{border:1px solid #bbb;padding:5px 7px;vertical-align:top;text-align:left}
th{background:#eee}.ch{font-weight:bold;font-size:16px;text-align:center;width:36px}.tick{font-size:18px;text-align:center;width:50px}
.err{color:#b00020}.warn{color:#a15c00}.info{color:#245}
@media print{body{margin:10mm}h2{break-after:avoid}tr{break-inside:avoid}}
</style></head><body>
<h1>${esc(show.name)}</h1><div class="m">Cue sheet · printed $when_ · PyroIgniter</div>
${if (show.notes.isNotBlank()) "<p>${esc(show.notes)}</p>" else ""}
<div class="sum">
<div>Length<b>${Planner.formatTime(plan.showLengthS)}</b></div>
<div>Cues<b>${plan.channelsUsed}</b></div>
<div>Boxes<b>${plan.boxesUsed.size}</b></div>
<div>E-matches to bring<b>${plan.matchesToBring}</b></div>
<div>${esc(rig.fuseName)} to bring<b>${if (plan.fuseToBringInches > 0) Planner.formatLength(plan.fuseToBringInches) else "none"}</b></div>
${if (leads.isNotEmpty()) "<div>Lead wire<b>≈ %.0f m</b></div>".format(leads.sum()) else ""}
</div>
${if (plan.offsetS > 0) "<p><b>Board T=0 is %.1f s before show time 0</b> (built-in fuses).</p>".format(plan.offsetS) else ""}
${if (issues.isNotEmpty()) "<h2>Checks</h2><ul>$issues</ul>" else ""}
<h2>Prep</h2><ul>
<li>${plan.matchesNeeded} e-matches for ${plan.channelsUsed} cues + ${rig.spareMatches} spare = ${plan.matchesToBring}</li>
${if (plan.fuseInches > 0) "<li>${esc(rig.fuseName)}: ${Planner.formatLength(plan.fuseInches)} needed, bring ${Planner.formatLength(plan.fuseToBringInches)} (+${rig.fuseSparePercent}%). Plan assumes ${fmt(rig.fuseSecondsPerInch)} s/in. Burn-test your roll first.</li>" else "<li>No delay fuse needed</li>"}
<li>Hook up matches with the arm key out.</li>
</ul>
$boxes
</body></html>"""
    }

    private fun csv(s: String) = if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    private fun fmt(d: Double) = if (d == Math.floor(d)) d.toLong().toString() else "%.2f".format(d).trimEnd('0').trimEnd('.')
}
