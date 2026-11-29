package com.gus.pyroigniter.desktop.fire

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Dry run: a pretend PyroLink with [boxCount] pretend 8-channel boxes, speaking the real
 * serial protocol, so the whole Fire / Player flow (upload, verify, arm, countdown, music
 * sync, cue reports, abort) can be rehearsed with no hardware. Every channel shows
 * continuity, the keys are in, and boxes follow the master clock exactly like v4 firmware.
 * Boxes 1–2 are Heltec V3 (LoRa); box 3 and up are DevKit boards (ESP-NOW only).
 * After a channel fires, its pretend match goes open (post-fire check "open") unless the
 * box is set to "matches stay closed".
 */
class SimLink(boxCount: Int, private val emit: (String) -> Unit) : Transport {
    private class Box(val no: Int) {
        var state = "SAFE"; var token = ""; var loaded = false
        val cues = mutableListOf<Pair<Int, Long>>()     // ch, ms
        var next = 0; var ownT0Ns = 0L; var lastPing = System.currentTimeMillis()
        var armedAt = 0L
        var matches = true          // dry run: are e-matches (continuity) connected?
        var testMode = false
        val lora = no <= 2           // Heltec V3 boxes 1–2; DevKit from box 3
        var stayClosed = false       // dry run: fired matches keep continuity
        var burnt = 0                // channels whose pretend match burned open
        var pfOpen = 0; var pfStuck = 0
        val batV get() = if (no == 2) 11.72 else 12.64    // box 2's battery is low (dry run)
        val batPct get() = if (no == 2) 16 else 93
        val cont get() = if (matches) 255 and burnt.inv() else 0
    }

    private val boxes = (1..boxCount.coerceIn(1, 8)).map { Box(it) }
    private val exec = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "pyrolink-sim").apply { isDaemon = true } }
    @Volatile private var open = true
    private var clkRun = false
    private var clkT0Ns = 0L
    private var hostPing = System.currentTimeMillis()
    private var tick = 0L
    // LoRa backup simulation
    @Volatile private var loraMode = "OFF"
    private val outOfRange = java.util.Collections.synchronizedSet(mutableSetOf<Int>())
    private val onLora = mutableMapOf<Int, Boolean>()

    /** Dry run only: fired matches on [box] keep continuity (like many MJG matches do). */
    fun setStayClosed(box: Int, on: Boolean) { exec.execute { boxes.firstOrNull { it.no == box }?.stayClosed = on } }

    /** Dry run only: connect or disconnect the pretend e-matches on [box]. */
    fun setMatches(box: Int, connected: Boolean) { exec.execute { boxes.firstOrNull { it.no == box }?.let { it.matches = connected; if (connected) it.burnt = 0 } } }

    /** Dry run only: pretend [box] walked out of ESP-NOW range (or back in). */
    fun setOutOfRange(box: Int, out: Boolean) { exec.execute { if (out) outOfRange += box else outOfRange -= box } }

    private fun hasLora(no: Int) = boxes.firstOrNull { it.no == no }?.lora == true
    private fun reachable(no: Int) = no !in outOfRange || (loraMode != "OFF" && hasLora(no))
    private fun viaLora(no: Int) = hasLora(no) && (loraMode == "ON" || (loraMode == "AUTO" && no in outOfRange))

    init {
        exec.execute { emit("{\"t\":\"evt\",\"evt\":\"link_boot\",\"b\":0}") }
        exec.scheduleAtFixedRate({ runCatching { step() } }, 50, 10, TimeUnit.MILLISECONDS)
    }

    private fun masterMs() = (System.nanoTime() - clkT0Ns) / 1_000_000

    private fun step() {
        tick++
        val now = System.currentTimeMillis()
        for (b in boxes) {
            val l = viaLora(b.no)
            if (onLora[b.no] != l) {
                if (onLora[b.no] != null) emit("{\"t\":\"evt\",\"evt\":\"path\",\"b\":${b.no},\"via\":\"${if (l) "lora" else "espnow"}\"," +
                    "\"why\":\"${if (loraMode == "ON" || (!l && loraMode == "OFF")) "mode" else if (l) "lost" else "recovered"}\"}")
                onLora[b.no] = l
            }
        }
        if (tick % 25 == 0L) {
            val list = boxes.filter { reachable(it.no) }.joinToString(",") {
                val l = viaLora(it.no)
                "{\"b\":${it.no},\"via\":\"${if (l) "lora" else "espnow"}\",\"rssi\":${if (l) -95 else -40 - it.no * 3},\"nr\":${if (it.no in outOfRange) 0 else -40 - it.no * 3}," +
                "\"lr\":${if (loraMode == "OFF" || !it.lora) 0 else -95},\"ls\":7,\"age\":20,\"fw\":4,\"ch\":8,\"q\":0,\"lc\":${if (it.lora) 1 else 0}}"
            }
            emit("{\"t\":\"link\",\"dev\":\"link\",\"ver\":\"1.2.0\",\"hw\":\"heltec_v3\",\"fw\":1,\"wch\":6,\"run\":${if (clkRun) 1 else 0},\"ms\":${if (clkRun) masterMs() else 0},\"host\":1," +
                 "\"lora\":\"${loraMode.lowercase()}\",\"lok\":1,\"boxes\":[$list]}")
        }
        if (now - hostPing > 3000) boxes.forEach { if (it.state != "SAFE") disarm(it, "disconnected") }
        for (b in boxes) {
            if (b.testMode && b.cont != 0) {
                evt(b, "{\"t\":\"evt\",\"evt\":\"match_detected\",\"mask\":${b.cont}}"); disarm(b, "match_detected")
                b.testMode = false; evt(b, "{\"t\":\"evt\",\"evt\":\"test_mode\",\"on\":0,\"why\":\"match_detected\"}")
            }
            if (b.state != "SAFE" && now - b.lastPing > 3000) disarm(b, "heartbeat")
            if (b.state == "ARMED" && now - b.armedAt > 60_000) disarm(b, "timeout")
            if (b.state == "COUNTDOWN" || b.state == "SHOW") {
                val t = if (clkRun) masterMs() else (System.nanoTime() - b.ownT0Ns) / 1_000_000
                if (b.state == "COUNTDOWN" && t >= 0) { b.state = "SHOW"; evt(b, "{\"t\":\"evt\",\"evt\":\"show_started\"}") }
                if (b.state == "SHOW") {
                    while (b.next < b.cues.size && b.cues[b.next].second <= t) {
                        val (ch, ms) = b.cues[b.next]
                        evt(b, "{\"t\":\"evt\",\"evt\":\"cue\",\"i\":${b.next},\"ch\":$ch,\"ms\":$ms,\"at\":$t,\"q\":0}")
                        postFire(b, ch)
                        b.next++
                    }
                    if (b.next >= b.cues.size) { evt(b, "{\"t\":\"evt\",\"evt\":\"show_complete\"}"); disarm(b, "show_complete") }
                }
            }
            if (tick % 50 == (b.no * 7L) % 50) status(b)
            if (tick % 300 == (b.no * 11L) % 300) info(b)
        }
    }

    private fun info(b: Box) = evt(b, "{\"t\":\"info\",\"dev\":\"box\",\"box\":${b.no},\"hw\":\"${if (b.lora) "heltec_v3" else "devkit"}\"," +
        "\"ver\":\"4.2.0\",\"fw\":4,\"ch\":8,\"lora\":${if (b.lora) 1 else 0},\"pfo\":${b.pfOpen},\"pfs\":${b.pfStuck},\"bp\":${b.batPct},\"bt\":\"sla\",\"bs\":1}")

    /** Like the box: watch the channel after its pulse; open = confirmed, still closed after the window = "closed". */
    private fun postFire(b: Box, ch: Int) {
        if (b.testMode) return
        val bit = 1 shl (ch - 1)
        val closed = b.stayClosed
        exec.schedule({
            if (closed) { b.pfStuck = b.pfStuck or bit; evt(b, "{\"t\":\"evt\",\"evt\":\"fire_check\",\"ch\":$ch,\"res\":\"closed\"}") }
            else { b.burnt = b.burnt or bit; b.pfOpen = b.pfOpen or bit; evt(b, "{\"t\":\"evt\",\"evt\":\"fire_check\",\"ch\":$ch,\"res\":\"open\"}") }
        }, if (closed) 2250L else 900L, TimeUnit.MILLISECONDS)
    }

    private fun showMs(b: Box) = when (b.state) {
        "COUNTDOWN", "SHOW" -> if (clkRun) masterMs() else (System.nanoTime() - b.ownT0Ns) / 1_000_000
        else -> 0
    }

    private fun status(b: Box) {
        val dur = b.cues.maxOfOrNull { it.second } ?: 0
        evt(b, "{\"t\":\"status\",\"state\":\"${b.state}\",\"key\":1,\"vbat\":12.6,\"ch\":8,\"cont\":${b.cont},\"loaded\":${if (b.loaded) 1 else 0}," +
               "\"showN\":${b.cues.size},\"showDur\":$dur,\"showMs\":${showMs(b)},\"next\":${b.next},\"armLeftMs\":0,\"q\":0,\"fw\":4," +
               "\"sy\":${if (b.state == "SHOW") Random.nextInt(-3, 4) else 0},\"own\":${if (b.state == "SAFE") 0 else 2},\"tm\":${if (b.testMode) 1 else 0},\"ck\":0,\"bat\":${"%.2f".format(java.util.Locale.ROOT, b.batV)}}")
    }

    private fun evt(b: Box, json: String) = emit("@${b.no} $json")

    private fun disarm(b: Box, reason: String) {
        if (b.state == "SAFE") return
        if ((b.state == "COUNTDOWN" || b.state == "SHOW") && reason != "show_complete")
            evt(b, "{\"t\":\"evt\",\"evt\":\"show_aborted\",\"reason\":\"$reason\"}")
        b.state = "SAFE"; b.token = ""; b.next = 0
        evt(b, "{\"t\":\"evt\",\"evt\":\"disarmed\",\"reason\":\"$reason\"}")
    }

    private fun reject(b: Box, reason: String) = evt(b, "{\"t\":\"evt\",\"evt\":\"rejected\",\"reason\":\"$reason\"}")

    private fun boxCommand(b: Box, cmd: String) {
        val p = cmd.split(" ")
        when {
            cmd == "STATUS" -> status(b)
            cmd == "DISARM" -> disarm(b, "user")
            cmd == "SHOW ABORT" -> if (b.state == "COUNTDOWN" || b.state == "SHOW") disarm(b, "user_abort")
            cmd == "SHOW ABORT FIRECHK" -> disarm(b, "fire_check")
            cmd == "LOST" -> disarm(b, "disconnected")
            cmd == "TESTMODE 0" -> { if (b.testMode) { b.testMode = false; evt(b, "{\"t\":\"evt\",\"evt\":\"test_mode\",\"on\":0,\"why\":\"user\"}") } }
            cmd == "TESTMODE 1" -> {
                if (b.state != "SAFE") { reject(b, "not_safe_state"); return }
                if (b.cont != 0) { evt(b, "{\"t\":\"evt\",\"evt\":\"rejected\",\"reason\":\"match_detected\",\"mask\":${b.cont}}"); return }
                b.testMode = true; evt(b, "{\"t\":\"evt\",\"evt\":\"test_mode\",\"on\":1,\"why\":\"user\"}")
            }
            cmd == "PING" -> b.lastPing = System.currentTimeMillis()
            cmd == "SHOW CLEAR" -> { b.cues.clear(); b.loaded = false; evt(b, "{\"t\":\"evt\",\"evt\":\"show_cleared\"}") }
            p[0] == "SHOW" && p[1] == "ADD" -> { b.cues += p[2].toInt() to p[3].toLong(); b.loaded = false }
            p[0] == "SHOW" && p[1] == "END" -> {
                if (p[2].toInt() != b.cues.size) { b.cues.clear(); reject(b, "count_mismatch"); return }
                b.cues.sortWith(compareBy({ it.second }, { it.first }))
                b.loaded = true
                val mask = b.cues.fold(0L) { m, c -> m or (1L shl (c.first - 1)) }
                evt(b, "{\"t\":\"evt\",\"evt\":\"show_loaded\",\"n\":${b.cues.size},\"durMs\":${b.cues.last().second},\"chMask\":$mask,\"crc\":${ShowSync.crc(b.cues)}}")
            }
            cmd == "ARM" -> {
                if (b.state != "SAFE") { reject(b, "not_safe_state"); return }
                if (b.testMode && b.cont != 0) { evt(b, "{\"t\":\"evt\",\"evt\":\"rejected\",\"reason\":\"match_detected\",\"mask\":${b.cont}}"); return }
                if (!b.testMode && b.cont == 0) { reject(b, "no_continuity"); return }
                b.state = "ARMED"; b.token = "%06d".format(Random.nextInt(1_000_000)); b.armedAt = System.currentTimeMillis()
                b.pfOpen = 0; b.pfStuck = 0
                b.lastPing = System.currentTimeMillis()
                evt(b, "{\"t\":\"evt\",\"evt\":\"armed\",\"token\":\"${b.token}\"}")
            }
            p[0] == "SHOW" && p[1] == "START" -> {
                if (b.state != "ARMED") { reject(b, "not_armed"); return }
                if (p[2] != b.token) { disarm(b, "bad_token"); return }
                if (!b.loaded) { reject(b, "no_show_loaded"); return }
                val cd = p.getOrNull(3)?.toLong() ?: 5000
                b.next = 0; b.ownT0Ns = System.nanoTime() + cd * 1_000_000; b.state = "COUNTDOWN"
                evt(b, "{\"t\":\"evt\",\"evt\":\"countdown\",\"cdMs\":$cd}")
            }
            p[0] == "FIRE" -> {
                if (b.state != "ARMED") { reject(b, "not_armed"); return }
                if (p[1] != b.token) { disarm(b, "bad_token"); return }
                evt(b, "{\"t\":\"evt\",\"evt\":\"fired\",\"ch\":${p[2]},\"q\":0,\"waitMs\":0}")
                postFire(b, p[2].toInt())
                b.armedAt = System.currentTimeMillis()
            }
            else -> reject(b, "unknown_command")
        }
    }

    override fun write(line: String): Boolean {
        if (!open) return false
        exec.execute {
            when {
                line == "PING" -> { hostPing = System.currentTimeMillis(); boxes.forEach { it.lastPing = hostPing } }
                line == "INFO" -> tick = 24
                line == "ABORT" -> { boxes.forEach { if (it.state == "COUNTDOWN" || it.state == "SHOW") disarm(it, "user_abort"); disarm(it, "user") }; clkRun = false }
                line == "CLK STOP" -> clkRun = false
                line.startsWith("LORA ") -> { loraMode = line.substring(5); tick = 24 }
                line.startsWith("CLK ") -> {
                    val target = line.substring(4).toLong()
                    if (!clkRun) { clkT0Ns = System.nanoTime() - target * 1_000_000; clkRun = true }
                    else { val err = target - masterMs(); clkT0Ns -= (err / 2).coerceIn(-20, 20) * 1_000_000 }
                }
                line.startsWith("@") -> {
                    val head = line.substringBefore(' ')
                    val no = head.substring(1).substringBefore(':').toIntOrNull()
                    val id = head.substringAfter(':', "").toLongOrNull()
                    val b = boxes.firstOrNull { it.no == no }?.takeIf { reachable(it.no) }
                    val run = {
                        if (id != null) emit("{\"t\":\"ack\",\"id\":$id,\"ok\":${if (b != null) 1 else 0}}")
                        if (b != null) boxCommand(b, line.substringAfter(' '))
                    }
                    // LoRa is slower: about 120 ms per command
                    if (b != null && viaLora(b.no)) exec.schedule(run, 120, TimeUnit.MILLISECONDS) else run()
                }
            }
        }
        return true
    }

    override fun close() { open = false; exec.shutdownNow() }
}
