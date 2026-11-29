package com.gus.pyroigniter.show

import com.gus.pyroigniter.releaseAtLeast
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import java.util.zip.GZIPOutputStream

/**
 * The phone's download path against the box's REAL mailbox code (cut out of
 * PyroIgniter.ino, built for this computer: scripts/stash/build.sh; PYRO_STASH_BOX = binary).
 * The desktop's USB send is replayed as raw lines, the same ones BoxMailbox writes.
 */
class ShowMailboxTest {
    @Test fun versions() {
        assertTrue(releaseAtLeast("4.4.0", "4.4.0")); assertTrue(releaseAtLeast("4.10.1", "4.4.0"))
        assertFalse(releaseAtLeast("4.3.0", "4.4.0")); assertFalse(releaseAtLeast("", "4.4.0")); assertFalse(releaseAtLeast(null, "4.4.0"))
    }

    @Test fun badChunksAreRejected() {
        assertNull(ShowMailbox.chunk(JSONObject("""{"off":96,"d":"aGk="}"""), 0))
        assertNull(ShowMailbox.chunk(JSONObject("""{"err":1}"""), 0))
        assertEquals("hi", String(ShowMailbox.chunk(JSONObject("""{"off":0,"d":"aGk="}"""), 0)!!))
    }

    @Test fun downloadsWhatTheDesktopLeft() {
        val exe = System.getenv("PYRO_STASH_BOX")?.let(::File)?.takeIf { it.canExecute() } ?: return println("skipped: PYRO_STASH_BOX not set")
        val show = Show(name = "Lake show", effects = (1..80).map { Effect(name = "Comet $it", box = 1, channel = it % 8 + 1, effectTimeS = it * 2.0) })
        val json = ShowJson.toJson(show).toString(2)
        val gz = ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write(json.toByteArray()) } }.toByteArray()
        val crc = CRC32().apply { update(gz) }.value

        val p = ProcessBuilder(exe.path).start()
        val ble = LinkedBlockingQueue<String>()
        Thread { p.inputStream.bufferedReader().forEachLine { if (it.startsWith("BLE ")) ble.add(it.substring(4)) } }.apply { isDaemon = true }.start()
        val w = p.outputStream.bufferedWriter()
        fun raw(s: String) { w.write(s + "\n"); w.flush() }
        fun phone(cmd: String): JSONObject { ble.clear(); raw("BLE $cmd"); return JSONObject(ble.poll(2, TimeUnit.SECONDS)!!) }

        // what the desktop sends over USB
        raw("USB STASH BEGIN ${gz.size} $crc Lake show")
        var off = 0
        while (off < gz.size) { val n = minOf(192, gz.size - off); raw("USB STASH DATA $off " + Base64.getEncoder().encodeToString(gz.copyOfRange(off, off + n))); off += n }
        raw("USB STASH END")
        Thread.sleep(300)

        // what the phone does
        val info = phone("STASH INFO")
        assertEquals(1, info.optInt("has")); assertEquals("Lake show", info.optString("name"))
        val out = ByteArrayOutputStream()
        while (out.size() < info.optInt("len")) out.write(ShowMailbox.chunk(phone("STASH GET ${out.size()}"), out.size())!!)
        val text = ShowMailbox.unpack(out.toByteArray(), info.optInt("len"), info.optLong("crc"))
        assertEquals(json, text)
        assertEquals(80, ShowJson.fromJson(JSONObject(text)).effects.size)
        // corrupted copy is caught
        val bad = out.toByteArray().also { it[10] = (it[10] + 1).toByte() }
        assertTrue(runCatching { ShowMailbox.unpack(bad, bad.size, info.optLong("crc")) }.isFailure)
        assertEquals(0, phone("STASH CLEAR").optInt("has"))
        assertEquals(0, phone("STASH INFO").optInt("has"))
        raw("QUIT"); p.waitFor(2, TimeUnit.SECONDS)
    }
}
