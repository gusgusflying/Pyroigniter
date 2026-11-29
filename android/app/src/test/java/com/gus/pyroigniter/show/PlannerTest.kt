package com.gus.pyroigniter.show

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlannerTest {
    private val rig = RigSettings(fuseSecondsPerInch = 2.5, spliceAllowanceIn = 2.0, fuseSparePercent = 25,
                                  matchesPerCue = 1, spareMatches = 2, boardChannels = 16)

    @Test fun oneEffectPerChannel_noFuse() {
        val show = Show(rig = rig, effects = listOf(
            Effect(name = "A", channel = 1, effectTimeS = 10.0, builtInDelayS = 4.0),
            Effect(name = "B", channel = 2, effectTimeS = 20.0, builtInDelayS = 4.0),
        ))
        val p = Planner.plan(show)
        assertEquals(2, p.cues.size)
        assertEquals(6000L, p.cues[0].boardMs)
        assertEquals(16000L, p.cues[1].boardMs)
        assertEquals(0.0, p.fuseInches, 1e-9)
        assertEquals(2, p.matchesNeeded); assertEquals(4, p.matchesToBring)
        assertFalse(p.hasErrors)
    }

    @Test fun chainedEffect_fuseLength() {
        val show = Show(rig = rig, effects = listOf(
            Effect(name = "A", channel = 3, effectTimeS = 10.0, builtInDelayS = 4.0),
            Effect(name = "B", channel = 3, effectTimeS = 15.0, builtInDelayS = 4.0),
        ))
        val p = Planner.plan(show)
        assertEquals(1, p.cues.size)
        assertEquals(4.0, p.fuseInches, 1e-9)
        assertEquals(5.0, p.fuseToBringInches, 1e-9)
        assertEquals(1, p.chainedConnections)
        assertEquals(listOf("SHOW CLEAR", "SHOW ADD 3 6000", "SHOW END 1"), p.uploadScript(1))
    }

    @Test fun negativeLightTime_shiftsClock() {
        val show = Show(rig = rig, effects = listOf(
            Effect(name = "Opener", channel = 1, effectTimeS = 0.0, builtInDelayS = 3.0),
            Effect(name = "Next", channel = 2, effectTimeS = 5.0, builtInDelayS = 3.0),
        ))
        val p = Planner.plan(show)
        assertEquals(3.0, p.offsetS, 1e-9)
        assertEquals(0L, p.cues[0].boardMs)
        assertEquals(5000L, p.cues[1].boardMs)
    }

    @Test fun channelOutOfRange_isError() {
        val show = Show(rig = rig.copy(boardChannels = 8),
                        effects = listOf(Effect(name = "X", channel = 12, builtInDelayS = 3.0)))
        assertTrue(Planner.plan(show).hasErrors)
    }

    @Test fun boxOutOfRange_isError() {
        val show = Show(rig = rig.copy(boxes = 2), effects = listOf(Effect(name = "X", box = 3, channel = 1, builtInDelayS = 3.0)))
        assertTrue(Planner.plan(show).hasErrors)
    }

    @Test fun twoBoxes_splitUploadsAndSignatures() {
        val show = Show(rig = rig.copy(boxes = 2), effects = listOf(
            Effect(name = "A", box = 1, channel = 1, effectTimeS = 5.0, builtInDelayS = 3.0),
            Effect(name = "B", box = 2, channel = 1, effectTimeS = 5.0, builtInDelayS = 3.0),
            Effect(name = "C", box = 2, channel = 4, effectTimeS = 9.0, builtInDelayS = 3.0),
        ))
        val p = Planner.plan(show)
        assertEquals(listOf(1, 2), p.boxesUsed)
        assertEquals(listOf("SHOW CLEAR", "SHOW ADD 1 2000", "SHOW END 1"), p.uploadScript(1))
        assertEquals(listOf("SHOW CLEAR", "SHOW ADD 1 2000", "SHOW ADD 4 6000", "SHOW END 2"), p.uploadScript(2))
        assertEquals("1@2000;4@6000", p.signature(2))
        assertTrue(p.guardDelayedCues.isEmpty())   // same channel number on different boxes is fine
    }

    // ------------------------------------------------------------ fuse guard
    @Test fun fuseGuard_fourAtOnceIsFine() {
        val r = FuseGuard.simulate((1..4).map { it to 1000L })
        assertTrue(r.values.all { it == 1000L })
    }

    @Test fun fuseGuard_sixAtOnce_twoWaitOnePulse() {
        val r = FuseGuard.simulate((1..6).map { it to 1000L })
        assertEquals(listOf(1000L, 1000L, 1000L, 1000L, 1500L, 1500L), (1..6).map { r[it] })
    }

    @Test fun fuseGuard_staggeredWithinPulseCounts() {
        // 5 cues 100 ms apart: the 5th overlaps the first four pulses -> waits for ch1 to end at 500
        val r = FuseGuard.simulate((1..5).map { it to (it - 1) * 100L })
        assertEquals(500L, r[5])
        assertEquals(300L, r[4])
    }

    @Test fun fuseGuard_nineAtOnce_threeWaves() {
        val r = FuseGuard.simulate((1..9).map { it to 0L })
        assertEquals(4, r.values.count { it == 0L })
        assertEquals(4, r.values.count { it == 500L })
        assertEquals(1000L, r[9])
    }

    @Test fun planner_warnsAndShiftsWhenGuardDelays() {
        val show = Show(rig = rig, effects = (1..6).map {
            Effect(name = "F$it", channel = it, effectTimeS = 20.0, builtInDelayS = 2.0)
        })
        val p = Planner.plan(show)
        assertEquals(2, p.guardDelayedCues.size)
        assertEquals(setOf(5, 6), p.guardDelayedCues.map { it.channel }.toSet())
        assertTrue(p.guardDelayedCues.all { it.actualMs == 18500L })
        assertTrue(p.issues.any { it.severity == Severity.WARNING && "fuse guard" in it.message })
        // upload still sends the intended times; the box applies the guard itself
        assertTrue("SHOW ADD 6 18000" in p.uploadScript(1))
    }

    @Test fun json_roundTripKeepsBoxes() {
        val show = Show(rig = rig.copy(boxes = 3), effects = listOf(Effect(name = "A", box = 3, channel = 2)))
        val back = ShowJson.fromJson(ShowJson.toJson(show))
        assertEquals(3, back.rig.boxes)
        assertEquals(3, back.effects[0].box)
    }

    @Test fun json_oldShowsDefaultToBoxOne() {
        val old = org.json.JSONObject("""{"name":"old","rig":{"boardChannels":8},"effects":[{"name":"x","channel":2}]}""")
        val s = ShowJson.fromJson(old)
        assertEquals(1, s.rig.boxes); assertEquals(1, s.effects[0].box)
    }
}
