package com.gus.pyroigniter.show

import kotlin.math.abs

/**
 * Automatic box/channel assignment (the default for new shows).
 *
 * 1. Effects are taken in the order their fuses must be lit.
 * 2. If there are more effects than channels across all boxes, neighbouring effects
 *    are grouped onto one cue by cutting the timeline at its biggest gaps; the planner
 *    then chains them with delay fuse. Otherwise every effect gets its own channel.
 * 3. Each cue goes to the lowest-numbered box that still has a free channel AND
 *    wouldn't end up with more than [FuseGuard.MAX_CONCURRENT] cues within one pulse
 *    length, so the fuse guard never has to delay a cue unless every box is busy.
 * Channels are numbered in firing order on each box (box 1 ch 1 fires first).
 */
object ChannelAssigner {

    fun assign(show: Show): Show {
        val rig = show.rig
        val boxes = rig.boxes.coerceAtLeast(1)
        val perBox = rig.boardChannels.coerceAtLeast(1)
        val sorted = show.effects.sortedWith(compareBy({ it.lightTimeS }, { it.effectTimeS }, { it.id }))
        if (sorted.isEmpty()) return show

        val slots = boxes * perBox
        val groups: List<List<Effect>> = if (sorted.size <= slots) sorted.map { listOf(it) } else {
            val cuts = (1 until sorted.size)
                .sortedByDescending { sorted[it].lightTimeS - sorted[it - 1].lightTimeS }
                .take(slots - 1).sorted()
            (listOf(0) + cuts + sorted.size).zipWithNext { a, b -> sorted.subList(a, b) }
        }

        val window = FuseGuard.PULSE_MS / 1000.0
        val used = IntArray(boxes)
        val fireTimes = Array(boxes) { mutableListOf<Double>() }
        val assigned = HashMap<String, Pair<Int, Int>>()

        for (g in groups) {
            val t = g.minOf { it.lightTimeS }
            val free = (0 until boxes).filter { used[it] < perBox }
            val box = free.firstOrNull { b -> fireTimes[b].count { abs(it - t) < window } < FuseGuard.MAX_CONCURRENT }
                ?: free.minByOrNull { b -> fireTimes[b].count { abs(it - t) < window } }
                ?: 0
            used[box]++
            fireTimes[box] += t
            g.forEach { assigned[it.id] = (box + 1) to used[box] }
        }
        return show.copy(effects = show.effects.map { e ->
            assigned[e.id]?.let { (b, c) -> e.copy(box = b, channel = c) } ?: e
        })
    }
}
