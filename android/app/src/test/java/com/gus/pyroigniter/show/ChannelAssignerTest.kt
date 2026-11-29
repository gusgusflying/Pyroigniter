package com.gus.pyroigniter.show

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelAssignerTest {
    private fun fx(name: String, t: Double, fuse: Double = 3.0) = Effect(name = name, effectTimeS = t, builtInDelayS = fuse)

    @Test fun eachEffectGetsItsOwnChannel_inFiringOrder() {
        val show = Show(rig = RigSettings(boardChannels = 8, boxes = 1),
                        effects = listOf(fx("C", 30.0), fx("A", 10.0), fx("B", 20.0)))
        val a = ChannelAssigner.assign(show).effects.associateBy { it.name }
        assertEquals(1, a["A"]!!.channel); assertEquals(2, a["B"]!!.channel); assertEquals(3, a["C"]!!.channel)
        assertTrue(a.values.all { it.box == 1 })
    }

    @Test fun sixAtOnce_spreadAcrossTwoBoxes_noFuseGuardDelay() {
        val show = Show(rig = RigSettings(boardChannels = 8, boxes = 2),
                        effects = (1..6).map { fx("F$it", 20.0) })
        val assigned = ChannelAssigner.assign(show)
        val byBox = assigned.effects.groupBy { it.box }
        assertEquals(4, byBox[1]!!.size); assertEquals(2, byBox[2]!!.size)
        assertTrue(Planner.plan(assigned).guardDelayedCues.isEmpty())
    }

    @Test fun spreadOutEffects_stayOnBoxOne() {
        val show = Show(rig = RigSettings(boardChannels = 8, boxes = 2),
                        effects = (1..8).map { fx("E$it", it * 10.0) })
        assertTrue(ChannelAssigner.assign(show).effects.all { it.box == 1 })
    }

    @Test fun moreEffectsThanChannels_chainsAtBiggestGaps() {
        // 4 channels, 6 effects: two tight pairs get chained
        val times = listOf(10.0, 11.0, 30.0, 31.0, 60.0, 90.0)
        val show = Show(rig = RigSettings(boardChannels = 4, boxes = 1), effects = times.mapIndexed { i, t -> fx("E$i", t) })
        val a = ChannelAssigner.assign(show).effects.associateBy { it.name }
        assertEquals(a["E0"]!!.channel, a["E1"]!!.channel)
        assertEquals(a["E2"]!!.channel, a["E3"]!!.channel)
        assertEquals(4, a.values.map { it.channel }.toSet().size)
        assertTrue(!Planner.plan(ChannelAssigner.assign(show)).hasErrors)
    }

    @Test fun neverExceedsChannelsOrBoxes() {
        val show = Show(rig = RigSettings(boardChannels = 8, boxes = 3), effects = (1..40).map { fx("E$it", it * 0.3) })
        val a = ChannelAssigner.assign(show)
        assertTrue(a.effects.all { it.box in 1..3 && it.channel in 1..8 })
        assertTrue(!Planner.plan(a).hasErrors)
    }
}
