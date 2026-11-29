package com.gus.pyroigniter.desktop

import com.gus.pyroigniter.desktop.fire.FireCheck
import com.gus.pyroigniter.desktop.fire.FireState
import com.gus.pyroigniter.desktop.fire.LoraMode
import com.gus.pyroigniter.desktop.fire.Via
import com.gus.pyroigniter.desktop.fire.ShowSync
import com.gus.pyroigniter.show.Effect
import com.gus.pyroigniter.show.Planner
import com.gus.pyroigniter.show.RigSettings
import com.gus.pyroigniter.show.Show
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FireFlowTest {
    private fun show() = Show(name = "Test", rig = RigSettings(boxes = 2, autoChannels = false), effects = listOf(
        Effect(name = "A", box = 1, channel = 1, effectTimeS = 0.5, builtInDelayS = 1.0),
        Effect(name = "B", box = 1, channel = 2, effectTimeS = 2.0, builtInDelayS = 0.5),
        Effect(name = "C", box = 2, channel = 1, effectTimeS = 2.5, builtInDelayS = 0.5),
        Effect(name = "D", box = 2, channel = 3, effectTimeS = 3.0, builtInDelayS = 0.0),
    ))

    private suspend fun until(timeoutMs: Long, what: String, cond: () -> Boolean) {
        val t0 = System.currentTimeMillis()
        while (!withContext(FireState.Ui) { cond() }) {
            if (System.currentTimeMillis() - t0 > timeoutMs) error("timed out waiting for $what")
            delay(20)
        }
    }

    @Test fun syncMath() {
        // song 10 s in, music starts at show time 5, board shifted 0.5 s, 100 ms speaker delay
        assertEquals(15400.0, ShowSync.boardMsFromSong(10.0, 5.0, 0.5, 100), 1e-6)
        assertEquals(10.0, ShowSync.songPosFromBoard(15500.0, 5.0, 0.5), 1e-9)
        assertEquals("T-10", ShowSync.tClock(-9001)); assertEquals("T+1:05.5", ShowSync.tClock(65500))
        // the same value the firmware prints for "1@0;2@1500;" (checked against PyroNet.h in C)
        println("CRC_TEST=" + ShowSync.crc(listOf(2 to 1500L, 1 to 0L)))
    }

    @Test fun fullShowOnSimulator() = runBlocking {
        val plan = Planner.plan(show())
        assertEquals(0.5, plan.offsetS, 1e-9)                   // A must be lit 0.5 s before show time 0
        val f = withContext(FireState.Ui) { FireState().also { it.connectSimulator(2) } }
        until(3000, "boxes") { f.connected && f.boxes.count { it.fresh() } == 2 }

        withContext(FireState.Ui) {
            assertNotNull(f.startBlocker(plan))                  // nothing uploaded yet
            f.armShowBoxes(plan)                                 // safety on: refused
            assertTrue(f.boxes.none { it.token != null })
            assertNull(f.uploadBlocker(plan))
            f.uploadShow(plan)
        }
        until(5000, "upload") { !f.uploading && plan.boxesUsed.all { f.box(it)?.signature == plan.signature(it) } }
        withContext(FireState.Ui) { f.setSafety(false); f.armShowBoxes(plan) }
        until(3000, "armed") { plan.boxesUsed.all { f.box(it)?.token != null } }
        withContext(FireState.Ui) {
            assertNull(f.startBlocker(plan))
            f.startShow(plan, "Test", countdownS = 5, music = null, musicOffsetS = 0.0, latencyMs = 0)
            assertNotNull(f.run)
        }
        until(15000, "show complete") { f.run == null }
        withContext(FireState.Ui) {
            println(f.log.reversed().joinToString("\n"))
            assertEquals(plan.cues.size, f.cueHits.size, "every cue fired")
            f.cueHits.forEach { h -> assertTrue(kotlin.math.abs(h.actualMs - h.plannedMs) < 60, "cue on time: $h") }
            assertTrue(f.lastResult!!.contains("complete"))
            assertTrue(f.safetyOn)
        }
        until(4000, "post-fire checks") { f.boxes.all { b -> b.checks.values.none { it == FireCheck.PENDING } } }
        withContext(FireState.Ui) {
            // every fired channel's pretend match burned open: confirmed by the post-fire check
            assertTrue(plan.cues.all { c -> f.boxes.first { it.no == c.box }.checks[c.channel] == FireCheck.CONFIRMED },
                       f.boxes.joinToString { "${it.no}: ${it.checks}" })
        }
        // abort path: new matches in, arm again, start, abort in the countdown
        withContext(FireState.Ui) { f.dryRunMatches(1, true); f.dryRunMatches(2, true) }
        until(3000, "fresh matches") { plan.cues.all { c -> f.box(c.box)!!.board.cont(c.channel) } }
        withContext(FireState.Ui) { f.setSafety(false); f.armShowBoxes(plan) }
        until(3000, "re-armed") { plan.boxesUsed.all { f.box(it)?.token != null } }
        withContext(FireState.Ui) { f.startShow(plan, "Test 2", 5, null, 0.0, 0) }
        delay(1500)
        withContext(FireState.Ui) { f.abortAll("test") ; assertNull(f.run); assertTrue(f.safetyOn) }
        until(3000, "boxes safe") { f.boxes.all { it.board.state == "SAFE" } }
        withContext(FireState.Ui) { assertTrue(f.cueHits.isEmpty()); f.shutdown() }
    }

    @Test fun loraBackupTakesOverAndRunsTheShow() = runBlocking {
        val plan = Planner.plan(show())
        val f = withContext(FireState.Ui) { FireState().also { it.connectSimulator(2) } }
        until(3000, "boxes") { f.connected && f.boxes.count { it.fresh() } == 2 }

        // OFF: a box out of ESP-NOW range is simply gone
        withContext(FireState.Ui) { f.dryRunOutOfRange(2, true) }
        until(3000, "box 2 lost") { f.boxes.first { it.no == 2 }.online.not() }

        // AUTO: it comes back on LoRa, with a warning
        withContext(FireState.Ui) { assertTrue(f.setLoraMode(LoraMode.AUTO)) }
        until(3000, "box 2 on LoRa") { f.box(2)?.via == Via.LORA }
        withContext(FireState.Ui) {
            assertTrue(f.log.map { it.text }.any { "Box 2" in it && "switched to LoRa backup" in it }, f.log.joinToString("\n"))
            assertEquals(Via.ESPNOW, f.box(1)?.via)
            f.uploadShow(plan)
        }
        until(8000, "upload over LoRa") { !f.uploading && plan.boxesUsed.all { f.box(it)?.signature == plan.signature(it) } }
        withContext(FireState.Ui) { f.setSafety(false); f.armShowBoxes(plan) }
        until(3000, "armed") { plan.boxesUsed.all { f.box(it)?.token != null } }
        withContext(FireState.Ui) {
            assertTrue(!f.setLoraMode(LoraMode.OFF), "radio setting is locked while armed")
            f.startShow(plan, "LoRa test", 5, null, 0.0, 0)
        }
        until(15000, "show complete") { f.run == null }
        withContext(FireState.Ui) {
            assertEquals(plan.cues.size, f.cueHits.size, "every cue fired, LoRa box included")
            assertTrue(f.lastResult!!.contains("complete"))
            f.dryRunOutOfRange(2, false)
        }
        until(3000, "box 2 back on ESP-NOW") { f.box(2)?.via == Via.ESPNOW }
        withContext(FireState.Ui) {
            assertTrue(f.log.map { it.text }.any { "Box 2 back on ESP-NOW" in it })
            f.shutdown()
        }
    }

    @Test fun noMatchTestModeEnergizesOnlyWithNothingConnected() = runBlocking {
        val plan = Planner.plan(show())
        val f = withContext(FireState.Ui) { FireState().also { it.connectSimulator(2) } }
        until(3000, "boxes") { f.connected && f.boxes.count { it.fresh() } == 2 }

        // matches connected: the app refuses before even asking the boxes
        withContext(FireState.Ui) { assertNotNull(f.testModeBlocker()); f.startTestMode(); assertTrue(!f.testMode) }

        // disconnect everything, enter test mode
        withContext(FireState.Ui) { f.dryRunMatches(1, false); f.dryRunMatches(2, false) }
        until(3000, "open channels") { f.boxes.all { it.board.contMask == 0L } }
        withContext(FireState.Ui) { assertNull(f.testModeBlocker()); f.startTestMode(); assertTrue(f.testMode) }
        until(3000, "boxes in test mode") { f.boxes.all { it.board.testMode } }

        // normal arm rules are reversed: arm with nothing connected, energize a channel
        withContext(FireState.Ui) { f.setSafety(false); f.arm(1) }
        until(3000, "armed") { f.box(1)?.token != null }
        withContext(FireState.Ui) { assertTrue(f.box(1)!!.canFire(3, f.safetyOn, f.testMode)); f.fire(1, 3) }
        until(3000, "fired") { 3 in f.box(1)!!.fired }

        // a whole show runs too (upload + test run)
        withContext(FireState.Ui) { f.disarm(1) }
        until(3000, "safe") { f.box(1)?.board?.state == "SAFE" }
        withContext(FireState.Ui) { f.uploadShow(plan) }
        until(5000, "upload") { !f.uploading && plan.boxesUsed.all { f.box(it)?.signature == plan.signature(it) } }
        withContext(FireState.Ui) { f.setSafety(false); f.armShowBoxes(plan) }
        until(3000, "armed for show") { plan.boxesUsed.all { f.box(it)?.token != null } }
        withContext(FireState.Ui) { assertNull(f.startBlocker(plan)); f.startShow(plan, "Test run", 5, null, 0.0, 0) }
        delay(6200)                                           // into the show

        // someone clips a match on mid-run: the box stops, the app stops everything and leaves test mode
        withContext(FireState.Ui) { f.dryRunMatches(2, true) }
        until(4000, "test stopped") { f.run == null && !f.testMode }
        withContext(FireState.Ui) {
            assertTrue(f.safetyOn)
            assertTrue(f.log.map { it.text }.any { "Box 2 shows continuity" in it }, f.log.joinToString("\n"))
        }
        until(3000, "boxes out of test mode and safe") { f.boxes.all { !it.board.testMode && it.board.state == "SAFE" } }
        withContext(FireState.Ui) { f.shutdown() }
    }

    @Test fun typedFireWaitsForTheBuzzerAndCanBeStopped() = runBlocking {
        val f = withContext(FireState.Ui) { FireState().also { it.setSounds(false, announce = false); it.connectSimulator(2) } }
        until(3000, "boxes") { f.connected && f.boxes.count { it.fresh() } == 2 }
        // not armed: picking a channel doesn't open the overlay
        withContext(FireState.Ui) { f.selectToFire(1, 2); assertTrue(!f.fireOverlay) }
        withContext(FireState.Ui) { f.setSafety(false); f.arm(1); f.arm(2) }
        until(3000, "armed") { f.box(1)?.token != null && f.box(2)?.token != null }

        // pick two channels on box 1 and one on box 2, then FIRE
        withContext(FireState.Ui) {
            f.selectToFire(1, 2); assertTrue(f.fireOverlay)
            f.toggleTarget(1, 4); f.toggleTarget(2, 1)
            f.toggleTarget(2, 1); f.toggleTarget(2, 1)          // off and on again
            assertEquals(listOf(1 to 2, 1 to 4, 2 to 1), f.fireTargets)
            assertNull(f.fireTargetsBlocker())
            f.fireConfirmed()
            assertTrue(f.firing)
        }
        val t0 = System.currentTimeMillis()
        delay(400)
        withContext(FireState.Ui) { assertTrue(f.boxes.all { it.fired.isEmpty() }, "nothing may fire during the buzzer") }
        until(3000, "fired") { 2 in f.box(1)!!.fired && 4 in f.box(1)!!.fired && 1 in f.box(2)!!.fired }
        assertTrue(System.currentTimeMillis() - t0 >= FireState.FIRE_BUZZ_MS - 50)
        withContext(FireState.Ui) { assertTrue(!f.firing && !f.fireOverlay) }

        // STOP during the buzzer: nothing goes out
        withContext(FireState.Ui) { f.selectToFire(1, 6); f.fireConfirmed() }
        delay(200)
        withContext(FireState.Ui) { f.cancelFire(); assertTrue(!f.firing && !f.fireOverlay) }
        delay(1200)
        withContext(FireState.Ui) { assertTrue(6 !in f.box(1)!!.fired) }

        // ABORT during the buzzer: nothing goes out and everything disarms
        withContext(FireState.Ui) { f.selectToFire(2, 3); f.fireConfirmed() }
        delay(200)
        withContext(FireState.Ui) { f.abortAll("test") }
        delay(1200)
        withContext(FireState.Ui) { assertTrue(3 !in f.box(2)!!.fired); assertTrue(f.safetyOn && !f.fireOverlay) }
        until(3000, "safe") { f.boxes.all { it.board.state == "SAFE" } }
        withContext(FireState.Ui) { f.shutdown() }
    }

    @Test fun dryRunTurnsOffCleanly() = runBlocking {
        val f = withContext(FireState.Ui) { FireState().also { it.setSounds(false, announce = false); it.setDryRun(true) } }
        until(3000, "boxes") { f.simulated && f.connected && f.boxes.count { it.fresh() } == 2 }
        withContext(FireState.Ui) { f.setSafety(false) }
        until(8000, "ready to arm") { f.box(1)?.canArm(f.safetyOn, f.uploading, f.testMode) == true }
        withContext(FireState.Ui) { f.arm(1) }
        until(3000, "armed") { f.box(1)?.token != null }
        withContext(FireState.Ui) {
            // A real PyroLink's late "port closed" (it was swapped out for the dry run) must not
            // knock out the pretend link: that left End dry run doing nothing.
            f.onTransportClosed(object : com.gus.pyroigniter.desktop.fire.Transport {
                override fun write(line: String) = true; override fun close() {} }, "late close")
            assertTrue(f.simulated && f.connected, "stale close ignored")
            f.setDryRun(false)                                   // ends even while armed
            assertTrue(!f.simulated && f.boxes.isEmpty() && f.link == com.gus.pyroigniter.desktop.fire.LinkStatus.OFF && !f.anyLive)
            f.setDryRun(true); assertTrue(f.simulated)          // and back on again
        }
        until(3000, "boxes again") { f.connected && f.boxes.count { it.fresh() } == 2 }
        withContext(FireState.Ui) { f.setDryRun(false); assertTrue(!f.simulated); f.shutdown() }
    }

    private fun longShow() = Show(name = "Long", rig = RigSettings(boxes = 2, autoChannels = false), effects = listOf(
        Effect(name = "A", box = 1, channel = 1, effectTimeS = 0.5, builtInDelayS = 0.0),
        Effect(name = "B", box = 1, channel = 2, effectTimeS = 1.0, builtInDelayS = 0.0),
        Effect(name = "C", box = 2, channel = 1, effectTimeS = 1.0, builtInDelayS = 0.0),
        Effect(name = "D", box = 2, channel = 5, effectTimeS = 9.0, builtInDelayS = 0.0),
    ))

    @Test fun postFireCheckReportsAndStrictModeAbortsOnlyThatBox() = runBlocking {
        val plan = Planner.plan(longShow())
        val f = withContext(FireState.Ui) { FireState().also { it.connectSimulator(2) } }
        until(3000, "boxes") { f.connected && f.boxes.count { it.fresh() } == 2 }
        suspend fun armAndRun(title: String) {
            withContext(FireState.Ui) { f.uploadShow(plan) }
            until(5000, "upload") { !f.uploading && plan.boxesUsed.all { f.box(it)?.signature == plan.signature(it) } }
            withContext(FireState.Ui) { f.setSafety(false); f.armShowBoxes(plan) }
            until(3000, "armed") { plan.boxesUsed.all { f.box(it)?.token != null } }
            withContext(FireState.Ui) { assertNull(f.startBlocker(plan)); f.startShow(plan, title, 5, null, 0.0, 0) }
        }

        // 1) report only (default): box 2's matches stay closed -> warning, the show still completes
        withContext(FireState.Ui) { assertTrue(!f.strictFireCheck); f.dryRunStayClosed(2, true) }
        armAndRun("Report only")
        until(20000, "show complete") { f.run == null }
        delay(2600)                                              // last cue's check window
        withContext(FireState.Ui) {
            assertTrue(f.lastResult!!.contains("complete"), f.lastResult)
            assertEquals(FireCheck.CONFIRMED, f.boxes.first { it.no == 1 }.checks[1])
            assertEquals(FireCheck.CLOSED, f.boxes.first { it.no == 2 }.checks[1])
            assertTrue(f.log.any { "Box 2 ch 1 fired — still shows continuity" in it.text }, f.log.joinToString("\n"))
            f.dryRunMatches(1, true); f.dryRunMatches(2, true)  // new matches
        }
        delay(300)

        // 2) strict: box 2 fails its check on ch 1 -> only box 2 is aborted, before its ch 5 cue
        withContext(FireState.Ui) { f.strictFireCheck = true }
        armAndRun("Strict")
        until(20000, "run over") { f.run == null }
        withContext(FireState.Ui) {
            println(f.log.reversed().joinToString("\n"))
            assertTrue(f.lastResult!!.contains("stopped by the post-fire check"), f.lastResult)
            assertTrue(f.cueHits.none { it.box == 2 && it.channel == 5 }, "box 2 was stopped before its last cue")
            assertTrue(f.cueHits.count { it.box == 1 } == 2, "box 1 carried on")
            assertTrue(f.log.none { "ABORT:" in it.text }, "no abort-all")
            assertTrue(f.safetyOn)
        }
        until(3000, "box 2 safe") { f.boxes.first { it.no == 2 }.board.state == "SAFE" }
        withContext(FireState.Ui) { f.shutdown() }
    }

    @Test fun continuityIsLoggedWhileArmedAndStacks() = runBlocking {
        val f = withContext(FireState.Ui) { FireState().also { it.connectSimulator(1) } }
        until(3000, "box") { f.connected && f.boxes.count { it.fresh() } == 1 }
        withContext(FireState.Ui) { f.setSafety(false); f.arm(1) }
        until(3000, "armed") { f.box(1)?.token != null }
        delay(11_000)
        withContext(FireState.Ui) {
            val cont = f.log.filter { it.key == "cont:1" }
            assertEquals(1, cont.size, f.log.joinToString("\n"))
            assertTrue(cont[0].count >= 2, "repeats stacked: ${cont[0]}")
            assertTrue("✓ 1,2,3,4,5,6,7,8" in cont[0].text, cont[0].text)
            f.disarm(1)
        }
        // a change makes a new line; nothing is logged once SAFE
        until(3000, "safe") { f.box(1)?.board?.state == "SAFE" }
        delay(6000)
        withContext(FireState.Ui) { assertEquals(1, f.log.count { it.key == "cont:1" }); f.shutdown() }
    }

    @Test fun devkitBoxWithoutLoraNeverMovesToLora() = runBlocking {
        val f = withContext(FireState.Ui) { FireState().also { it.connectSimulator(3) } }
        until(5000, "boxes + info") { f.connected && f.boxes.count { it.fresh() } == 3 && f.boxes.all { it.hw != null } }
        withContext(FireState.Ui) {
            assertTrue(f.loraUsable)
            assertEquals(listOf(3), f.boxesWithoutLora.map { it.no })
            assertEquals("devkit", f.box(3)?.hw)
            assertTrue(f.setLoraMode(LoraMode.AUTO))
            f.dryRunOutOfRange(3, true); f.dryRunOutOfRange(2, true)
        }
        until(3000, "box 2 on LoRa") { f.box(2)?.via == Via.LORA }
        until(3000, "box 3 gone") { f.boxes.first { it.no == 3 }.online.not() }
        withContext(FireState.Ui) { assertEquals(Via.ESPNOW, f.boxes.first { it.no == 3 }.via); f.shutdown() }
    }

    @Test fun batteryReadoutAndLowWarning() = runBlocking {
        val f = withContext(FireState.Ui) { FireState().also { it.connectSimulator(2) } }
        until(6000, "battery info") { f.boxes.size == 2 && f.boxes.all { it.batPct >= 0 } }
        withContext(FireState.Ui) {
            val b1 = f.box(1)!!; val b2 = f.box(2)!!
            assertEquals(12.64f, b1.batteryV!!, 0.01f); assertEquals(93, b1.batPct); assertTrue(!b1.batteryLow)
            assertTrue(b2.batteryLow)
            assertTrue(f.log.any { "Box 2 battery low" in it.text }, f.log.joinToString("\n"))
            assertEquals(1, f.log.count { "battery low" in it.text })     // warned once, not every 3 s
            f.shutdown()
        }
    }
}
