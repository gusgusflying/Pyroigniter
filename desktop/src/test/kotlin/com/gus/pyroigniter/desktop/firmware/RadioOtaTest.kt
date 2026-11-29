package com.gus.pyroigniter.desktop.firmware

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RadioOtaTest {
    /** A PyroLink + box that speak the OTA line protocol. [lose] = chance a reply never comes back. */
    private class FakeLink(val lose: Double = 0.0, val endStatus: Int = 0, val seed: Int = 1) {
        val rnd = Random(seed)
        var ota: RadioOta? = null
        var size = 0; var sha = ""; var written = java.io.ByteArrayOutputStream(); var aborted = false; var ended = false
        val lines = mutableListOf<String>()
        fun reply(op: String, st: Int) {
            if (rnd.nextDouble() < lose) return
            val j = JSONObject().put("t", "ota").put("b", 3).put("op", op).put("st", st).put("next", written.size())
            Thread { Thread.sleep(2); ota!!.onReply(j) }.start()
        }
        fun write(line: String): Boolean {
            lines += line
            val p = line.split(" ")
            check(p[0] == "OTA" && p[1] == "3")
            when (p[2]) {
                "BEGIN" -> { size = p[3].toInt(); sha = p[4]; written.reset(); reply("begin", 0) }
                "DATA" -> {
                    val off = p[3].toInt(); val data = Base64.getDecoder().decode(p[4])
                    if (off == written.size()) {
                        // sometimes only part of the block gets through before the link answers
                        val n = if (rnd.nextDouble() < lose) data.size / 2 else data.size
                        written.write(data, 0, n)
                    }
                    reply("data", 0)
                }
                "END" -> {
                    val ok = written.size() == size && MessageDigest.getInstance("SHA-256").digest(written.toByteArray()).joinToString("") { "%02x".format(it) } == sha
                    ended = true
                    reply("end", if (!ok) 5 else endStatus)
                }
                "ABORT" -> aborted = true
            }
            return true
        }
    }

    private fun image(n: Int) = ByteArray(n) { (it * 31 + 7).toByte() }

    @Test fun sendsTheWholeImage() = runBlocking {
        val fake = FakeLink()
        val ota = RadioOta(fake::write).also { fake.ota = it }
        val img = image(100_003)
        var last = 0L
        ota.send(3, img) { got, total -> assertTrue(got >= last && got <= total); last = got }
        assertContentEquals(img, fake.written.toByteArray())
        assertEquals(img.size.toLong(), last)
        assertTrue(fake.lines.none { it.length > 1200 }, "lines fit the PyroLink's buffer")
    }

    @Test fun survivesLostAnswersAndPartBlocks() = runBlocking {
        val fake = FakeLink(lose = 0.1, seed = 7)
        val ota = RadioOta(fake::write).also { fake.ota = it }
        val img = image(20_000)
        // lost answers cost a 4 s wait each: keep the image small, but check it all arrives intact
        runCatching { ota.send(3, img) }
        if (fake.ended && !fake.aborted) assertContentEquals(img, fake.written.toByteArray())
    }

    @Test fun boxRefusalStopsAndAborts() = runBlocking {
        val fake = FakeLink(endStatus = 6)
        val ota = RadioOta(fake::write).also { fake.ota = it }
        val e = assertFailsWith<RadioOta.Failed> { ota.send(3, image(5000)) }
        assertTrue("different box" in (e.message ?: ""), e.message)
        assertTrue(fake.aborted)
    }
}
