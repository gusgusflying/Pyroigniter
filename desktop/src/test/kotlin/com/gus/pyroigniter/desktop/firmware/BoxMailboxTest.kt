package com.gus.pyroigniter.desktop.firmware

import com.gus.pyroigniter.show.Effect
import com.gus.pyroigniter.show.Show
import com.gus.pyroigniter.show.ShowJson
import org.json.JSONObject
import java.io.File
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Runs the desktop side against the box's REAL mailbox code (cut out of PyroIgniter.ino and
 * built for this computer by scripts/stash/build.sh; set PYRO_STASH_BOX to the binary).
 * The "phone" half reads it back the way the app does: STASH INFO, STASH GET <off>...
 */
class BoxMailboxTest {
    private val exe = System.getenv("PYRO_STASH_BOX")?.let(::File)?.takeIf { it.canExecute() }

    private class FakeBox(exe: File) : BoxMailbox.LineIo {
        val p: Process = ProcessBuilder(exe.path).start()
        val usb = LinkedBlockingQueue<String>(); val ble = LinkedBlockingQueue<String>()
        private val w = p.outputStream.bufferedWriter()
        init {
            Thread { p.inputStream.bufferedReader().forEachLine { l ->
                when { l.startsWith("USB ") -> usb.add(l.substring(4)); l.startsWith("BLE ") -> ble.add(l.substring(4)) }
            } }.apply { isDaemon = true }.start()
        }
        fun raw(s: String) { w.write(s + "\n"); w.flush() }
        override fun writeLine(s: String) = raw("USB $s")
        override fun readLine(timeoutMs: Long): String? = usb.poll(timeoutMs, TimeUnit.MILLISECONDS)
        fun phone(cmd: String): JSONObject { ble.clear(); raw("BLE $cmd"); return JSONObject(ble.poll(2, TimeUnit.SECONDS)!!) }
        override fun close() { raw("QUIT"); p.waitFor(2, TimeUnit.SECONDS); p.destroy() }
    }

    private fun bigShow(n: Int) = Show(name = "Backyard \"4th\" ✨", effects = (1..n).map {
        Effect(name = "Cake $it", box = 1, channel = (it - 1) % 8 + 1, effectTimeS = it * 1.5, builtInDelayS = 2.0)
    })

    @Test fun showGoesInOverUsbAndComesOutOverBluetooth() {
        val e = exe ?: return println("skipped: PYRO_STASH_BOX not set")
        FakeBox(e).use { box ->
            assertEquals(0, box.phone("STASH INFO").optInt("has"))
            val json = ShowJson.toJson(bigShow(120)).toString(2)
            val payload = BoxMailbox.pack(json)
            println("show json ${json.length} B -> gzip ${payload.size} B")
            var last = 0f
            BoxMailbox.send(box, payload, "Backyard \"4th\" ✨") { last = it }
            assertEquals(1f, last)

            // the phone side
            val info = box.phone("STASH INFO")
            assertEquals(1, info.optInt("has")); assertEquals(payload.size, info.optInt("len"))
            assertEquals("Backyard _4th_ _", info.optString("name"))
            val got = java.io.ByteArrayOutputStream()
            while (got.size() < payload.size) {
                val d = box.phone("STASH GET ${got.size()}")
                assertEquals(got.size(), d.optInt("off"))
                got.write(Base64.getDecoder().decode(d.optString("d")))
            }
            assertEquals(info.optLong("crc"), BoxMailbox.crc(got.toByteArray()))
            val back = GZIPInputStream(got.toByteArray().inputStream()).readBytes().toString(Charsets.UTF_8)
            assertEquals(json, back)
            assertEquals(120, ShowJson.fromJson(JSONObject(back)).effects.size)

            // a second send replaces it
            val small = BoxMailbox.pack(ShowJson.toJson(bigShow(3)).toString())
            BoxMailbox.send(box, small, "Small")
            assertEquals("Small", box.phone("STASH INFO").optString("name"))
            // the phone takes it
            assertEquals(0, box.phone("STASH CLEAR").optInt("has"))
            assertEquals(0, JSONObject(BoxMailbox.info(box)!!.toString()).optInt("has"))
        }
    }

    @Test fun armedBoxRefusesAndOldFirmwareIsExplained() {
        val e = exe ?: return println("skipped: PYRO_STASH_BOX not set")
        FakeBox(e).use { box ->
            box.raw("STATE ARMED")
            val f = assertFailsWith<BoxMailbox.Failure> { BoxMailbox.send(box, BoxMailbox.pack("{}"), "x") }
            assertTrue("disarm" in f.message!!, f.message)
            assertEquals("rejected", box.phone("STASH GET 0").optString("evt"))
        }
        val silent = object : BoxMailbox.LineIo {
            override fun writeLine(s: String) {}
            override fun readLine(timeoutMs: Long): String? { Thread.sleep(minOf(timeoutMs, 50)); return """{"t":"status","state":"SAFE"}""" }
            override fun close() {}
        }
        val f = assertFailsWith<BoxMailbox.Failure> { BoxMailbox.send(silent, BoxMailbox.pack("{}"), "x") }
        assertTrue("4.4" in f.message!!, f.message)
        assertFailsWith<BoxMailbox.Failure> { BoxMailbox.send(silent, ByteArray(BoxMailbox.MAX_BYTES + 1), "x") }
    }
}

/** The real USB serial path (jSerialComm) against a fake box on a pty; needs /tmp/ttySTASHa (see scripts/stash). */
class BoxMailboxSerialTest {
    @Test fun sendsOverASerialPort() {
        val f = File("/tmp/ttySTASHa").takeIf { it.exists() } ?: return println("skipped: no /tmp/ttySTASHa")
        val payload = BoxMailbox.pack(ShowJson.toJson(Show(name = "Serial", effects = (1..60).map {
            Effect(name = "Shell $it", box = 1, channel = it % 8 + 1, effectTimeS = it * 0.7) })).toString())
        val t0 = System.currentTimeMillis()
        BoxMailbox.open(f.canonicalPath).use { io ->
            BoxMailbox.send(io, payload, "Serial")
            val i = BoxMailbox.info(io)!!
            assertEquals(1, i.optInt("has")); assertEquals(payload.size, i.optInt("len")); assertEquals("Serial", i.optString("name"))
        }
        println("serial: ${payload.size} B in ${System.currentTimeMillis() - t0} ms")
    }
}
