package com.gus.pyroigniter.show

/**
 * Clock arithmetic for music-synced shows (same as the desktop app's ShowSync).
 *
 *   board ms   = the clock every box runs its cues on (0 = first cue's T=0, from the planner)
 *   show time  = board time − plan.offsetS
 *   song time  = show time − musicOffsetS   ("music starts at show time")
 *
 * The speaker plays a little behind what the player reports ([latencyMs]: Bluetooth speakers
 * ~150–250 ms); the clock follows what you HEAR.
 */
object ShowSync {
    fun boardMsFromSong(songPosS: Double, musicOffsetS: Double, planOffsetS: Double, latencyMs: Int): Double =
        (songPosS - latencyMs / 1000.0 + musicOffsetS + planOffsetS) * 1000.0

    /** The position the player must REPORT at board time [boardMs] (heard position + speaker delay). */
    fun reportedSongPos(boardMs: Double, musicOffsetS: Double, planOffsetS: Double, latencyMs: Int): Double =
        boardMs / 1000.0 - planOffsetS - musicOffsetS + latencyMs / 1000.0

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
