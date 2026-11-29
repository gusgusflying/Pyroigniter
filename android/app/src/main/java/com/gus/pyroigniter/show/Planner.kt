package com.gus.pyroigniter.show

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToLong

/** One effect's rigging, as it appears on the cue sheet. */
data class PlannedEffect(
    val effect: Effect,
    val delayFuseS: Double,     // time between the channel firing and this item's fuse lighting
    val delayFuseIn: Double,    // cut length incl. splice allowance (0 if lit directly)
) {
    val direct get() = delayFuseS < 0.05
}

/** One firing channel on one box = one cue that box will fire. */
data class PlannedCue(
    val box: Int,
    val channel: Int,
    val fireTimeS: Double,      // on the show clock (before offset)
    val boardMs: Long,          // ms after T=0 the cue is due (offset applied, never negative)
    val effects: List<PlannedEffect>,
    val actualMs: Long = boardMs, // when it really fires, after the fuse guard
) {
    val guardDelayMs get() = actualMs - boardMs
    val label get() = "B$box·$channel"
}

enum class Severity { ERROR, WARNING, INFO }
data class PlanIssue(val severity: Severity, val message: String)

data class Plan(
    val cues: List<PlannedCue>,
    val offsetS: Double,           // added to the show clock so the first cue is at T >= 0
    val showLengthS: Double,       // from T=0 until the last effect ends
    val channelsUsed: Int,
    val matchesNeeded: Int,        // incl. redundancy, excl. spares
    val matchesToBring: Int,       // incl. spares
    val chainedConnections: Int,
    val fuseInches: Double,        // exact total
    val fuseToBringInches: Double, // with spare %
    val longestDelayFuseIn: Double,
    val issues: List<PlanIssue>,
) {
    val hasErrors get() = issues.any { it.severity == Severity.ERROR }
    val boxesUsed: List<Int> get() = cues.map { it.box }.distinct().sorted()
    fun cuesFor(box: Int) = cues.filter { it.box == box }

    /** Lines sent to one box: SHOW CLEAR, SHOW ADD..., SHOW END n */
    fun uploadScript(box: Int): List<String> {
        val c = cuesFor(box)
        return listOf("SHOW CLEAR") + c.map { "SHOW ADD ${it.channel} ${it.boardMs}" } + "SHOW END ${c.size}"
    }
    /** Stable fingerprint so the app knows whether a box holds ITS part of this plan. */
    fun signature(box: Int): String = cuesFor(box).joinToString(";") { "${it.channel}@${it.boardMs}" }
    val guardDelayedCues get() = cues.filter { it.guardDelayMs > 0 }
}

/**
 * Mirror of the firmware's fuse guard: at most [maxConcurrent] channels pulse at once;
 * a channel that comes due while all slots are busy waits until a pulse ends.
 * Waiting channels start earliest-due first, ties by lowest channel — same as the box.
 */
object FuseGuard {
    const val MAX_CONCURRENT = 4
    const val PULSE_MS = 500L

    /** [due] = (channel, dueMs) for ONE box. Returns channel -> actual start ms. */
    fun simulate(due: List<Pair<Int, Long>>, maxConcurrent: Int = MAX_CONCURRENT, pulseMs: Long = PULSE_MS): Map<Int, Long> {
        val ends = mutableListOf<Long>()
        val out = LinkedHashMap<Int, Long>()
        for ((ch, ms) in due.sortedWith(compareBy({ it.second }, { it.first }))) {
            var t = ms
            while (ends.count { it > t } >= maxConcurrent) t = ends.filter { it > t }.min()
            out[ch] = t
            ends += t + pulseMs
        }
        return out
    }
}

object Planner {

    private const val MAX_SHOW_MS = 60L * 60L * 1000L
    private const val LONG_FUSE_WARN_IN = 36.0

    fun plan(show: Show): Plan {
        val rig = show.rig
        val issues = mutableListOf<PlanIssue>()

        if (show.effects.isEmpty()) issues += PlanIssue(Severity.INFO, "Add some effects to build a plan.")
        if (rig.fuseSecondsPerInch <= 0.0) issues += PlanIssue(Severity.ERROR, "Fuse burn rate must be > 0.")

        val valid = show.effects.filter { e ->
            val okBox = e.box in 1..rig.boxes
            val okCh = e.channel in 1..rig.boardChannels
            if (!okBox) issues += PlanIssue(Severity.ERROR, "“${e.name}” is on box ${e.box}, show uses ${rig.boxes}.")
            if (!okCh) issues += PlanIssue(Severity.ERROR, "“${e.name}” is on channel ${e.channel}, boxes have ${rig.boardChannels}.")
            if (e.builtInDelayS < 0) issues += PlanIssue(Severity.ERROR, "“${e.name}” has a negative built-in fuse time.")
            if (e.builtInDelayS == 0.0 && e.type != EffectType.OTHER)
                issues += PlanIssue(Severity.WARNING, "“${e.name}” has 0 s built-in fuse — measure it for accurate timing.")
            okBox && okCh
        }

        val byCue = valid.groupBy { it.box to it.channel }
        val rawCues = byCue.map { (key, effs) ->
            val fire = effs.minOf { it.lightTimeS }
            val planned = effs.sortedBy { it.lightTimeS }.map { e ->
                val delay = e.lightTimeS - fire
                val len = if (delay < 0.05 || rig.fuseSecondsPerInch <= 0) 0.0
                          else delay / rig.fuseSecondsPerInch + rig.spliceAllowanceIn
                PlannedEffect(e, delay, len)
            }
            Triple(key, fire, planned)
        }

        val earliest = rawCues.minOfOrNull { it.second } ?: 0.0
        val offset = if (earliest < 0) -earliest else 0.0
        if (offset > 0) issues += PlanIssue(Severity.INFO,
            "First cue must fire %.1f s before show time 0 (built-in fuses). The show clock is shifted by +%.1f s.".format(offset, offset))

        var cues = rawCues.map { (key, fire, p) ->
            PlannedCue(key.first, key.second, fire, ((fire + offset) * 1000).roundToLong(), p)
        }.sortedWith(compareBy({ it.boardMs }, { it.box }, { it.channel }))

        // Fuse guard, per box.
        val actual = cues.groupBy { it.box }.mapValues { (_, c) ->
            FuseGuard.simulate(c.map { it.channel to it.boardMs })
        }
        cues = cues.map { it.copy(actualMs = actual[it.box]?.get(it.channel) ?: it.boardMs) }
        cues.filter { it.guardDelayMs > 0 }.groupBy { it.box }.forEach { (box, d) ->
            val worst = d.maxOf { it.guardDelayMs }
            issues += PlanIssue(Severity.WARNING,
                "Box $box: more than ${FuseGuard.MAX_CONCURRENT} channels within %.1f s — fuse guard fires ch %s up to %.1f s late. "
                    .format(FuseGuard.PULSE_MS / 1000.0, d.joinToString(", ") { "${it.channel}" }, worst / 1000.0) +
                "Spread those cues ≥0.5 s apart, or move some to another box, to keep exact timing.")
        }

        cues.filter { it.boardMs > MAX_SHOW_MS }.forEach {
            issues += PlanIssue(Severity.ERROR, "Box ${it.box} ch ${it.channel} fires after the 1 hour limit.")
        }

        val allPlanned = cues.flatMap { it.effects }
        val chained = allPlanned.count { !it.direct }
        val fuse = allPlanned.sumOf { it.delayFuseIn }
        val longest = allPlanned.maxOfOrNull { it.delayFuseIn } ?: 0.0
        allPlanned.filter { it.delayFuseIn > LONG_FUSE_WARN_IN }.forEach {
            issues += PlanIssue(Severity.WARNING,
                "“${it.effect.name}” needs %.0f in of delay fuse — long chains drift; consider its own channel.".format(it.delayFuseIn))
        }

        // Site layout: anything placed closer to the audience than the minimum you set.
        val lay = show.layout
        valid.forEach { e ->
            lay.effects[e.id]?.let { p ->
                val d = lay.audienceDistance(p)
                if (d < lay.minAudienceM) issues += PlanIssue(Severity.WARNING,
                    "“${e.name}” is placed %.0f m from the audience (your minimum is %.0f m).".format(d, lay.minAudienceM))
            }
        }

        val matches = cues.size * max(1, rig.matchesPerCue)
        val end = valid.maxOfOrNull { e ->
            val delay = cues.firstOrNull { it.box == e.box && it.channel == e.channel }?.guardDelayMs ?: 0
            e.effectTimeS + e.durationS + offset + delay / 1000.0
        } ?: 0.0

        return Plan(
            cues = cues,
            offsetS = offset,
            showLengthS = max(end, (cues.maxOfOrNull { it.actualMs } ?: 0L) / 1000.0),
            channelsUsed = cues.size,
            matchesNeeded = matches,
            matchesToBring = matches + max(0, rig.spareMatches),
            chainedConnections = chained,
            fuseInches = fuse,
            fuseToBringInches = if (fuse == 0.0) 0.0 else ceil(fuse * (1 + rig.fuseSparePercent / 100.0)),
            longestDelayFuseIn = longest,
            issues = issues,
        )
    }

    fun formatLength(inches: Double): String =
        if (inches < 24) "%.1f in".format(inches) else "%.1f ft (%.0f in)".format(inches / 12, inches)

    fun formatTime(s: Double): String {
        val neg = s < 0; val a = kotlin.math.abs(s)
        val m = (a / 60).toInt(); val sec = a - m * 60
        return (if (neg) "-" else "") + if (m > 0) "%d:%04.1f".format(m, sec) else "%.1f s".format(sec)
    }
}
