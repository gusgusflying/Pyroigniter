package com.gus.pyroigniter.show

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Snapping on the show timeline. With snapping on, a dragged or dropped effect's start
 * jumps to the FRONT (start) or BACK (end) of the nearest other effect, if one is within
 * [thresholdS]. That lets you stack an effect on a new row to go off together with the
 * one above it, or butt it straight onto the end of another. Otherwise it lands on
 * the nearest 0.1 s.
 */
object Snap {
    fun targets(effects: List<Effect>, excludeId: String?): List<Double> =
        effects.filter { it.id != excludeId }.flatMap { listOf(it.effectTimeS, it.effectTimeS + it.durationS) }

    fun snap(effects: List<Effect>, rawS: Double, excludeId: String?, thresholdS: Double, enabled: Boolean): Double {
        val free = ((rawS * 10).roundToInt() / 10.0).coerceAtLeast(0.0)
        if (!enabled) return free
        val best = targets(effects, excludeId).minByOrNull { abs(it - rawS) } ?: return free
        return if (abs(best - rawS) <= thresholdS) ((best * 1000).roundToInt() / 1000.0).coerceAtLeast(0.0) else free
    }
}
