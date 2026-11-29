package com.gus.pyroigniter.desktop.fire

import com.gus.pyroigniter.show.Plan
import java.util.zip.CRC32

/**
 * The clock arithmetic that lines the boxes up with the music.
 *
 *   board ms   = the clock every box runs its cues on (0 = first cue's T=0, from the planner)
 *   show time  = board time − plan.offsetS
 *   song time  = show time − musicOffsetS   ("Music starts at show time" in the Timeline)
 *
 * The audio device plays a little behind what Java reports ([latencyMs], set in the
 * Player); the clock follows what you HEAR, so the reported position is pulled back by it.
 */
object ShowSync {
    fun boardMsFromSong(songPosS: Double, musicOffsetS: Double, planOffsetS: Double, latencyMs: Int): Double =
        (songPosS - latencyMs / 1000.0 + musicOffsetS + planOffsetS) * 1000.0

    fun songPosFromBoard(boardMs: Double, musicOffsetS: Double, planOffsetS: Double): Double =
        boardMs / 1000.0 - planOffsetS - musicOffsetS

    /**
     * Fingerprint of one box's cue list, the same CRC-32 the v4 firmware sends back in
     * show_loaded: cues sorted by time then channel, as "ch@ms;" text.
     */
    fun crc(cues: List<Pair<Int, Long>>): Long {
        val c = CRC32()
        cues.sortedWith(compareBy({ it.second }, { it.first })).forEach { (ch, ms) -> c.update("$ch@$ms;".toByteArray()) }
        return c.value
    }

    fun crc(plan: Plan, box: Int): Long = crc(plan.cuesFor(box).map { it.channel to it.boardMs })

    /** "T-12", "T+1:23.4" */
    fun tClock(ms: Long): String {
        if (ms < 0) {
            val s = (-ms + 999) / 1000
            return if (s >= 60) "T-%d:%02d".format(s / 60, s % 60) else "T-$s"
        }
        val s = ms / 1000.0
        val m = (s / 60).toInt()
        return if (m > 0) "T+%d:%04.1f".format(m, s - m * 60) else "T+%.1f".format(s)
    }
}
