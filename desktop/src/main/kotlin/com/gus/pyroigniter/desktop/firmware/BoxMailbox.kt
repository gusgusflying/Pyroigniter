package com.gus.pyroigniter.desktop.firmware

import com.fazecast.jSerialComm.SerialPort
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.GZIPOutputStream

/**
 * Leaves a show in a box for the phone (box firmware 4.4+). The desktop writes it over USB;
 * the phone downloads it over Bluetooth the next time it connects to that box, then clears it.
 *
 * USB protocol (one line each way; only these commands exist on the box's USB port):
 *   STASH INFO                       -> {"t":"stash","has":0|1,...}
 *   STASH BEGIN <len> <crc32> <name> -> {"t":"stash","ok":1,"off":0}
 *   STASH DATA <offset> <base64>     -> {"t":"stash","ok":1,"off":<bytes so far>}
 *   STASH END                        -> {"t":"stash","ok":1,...} once the box re-read and checked the flash
 *   STASH CLEAR
 * The box only accepts a show while it's SAFE. The payload is the phone's show JSON, gzip'd.
 */
object BoxMailbox {
    const val MAX_BYTES = 60 * 1024
    private const val CHUNK = 192

    /** Two-way text lines to a box (the USB port, or a stand-in in tests). */
    interface LineIo : AutoCloseable {
        fun writeLine(s: String)
        /** The next line, or null after [timeoutMs] with nothing. */
        fun readLine(timeoutMs: Long): String?
    }

    class Failure(msg: String) : Exception(msg)

    fun pack(showJson: String): ByteArray = ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write(showJson.toByteArray()) } }.toByteArray()

    fun crc(b: ByteArray) = CRC32().apply { update(b) }.value

    /** The box keeps names as plain ASCII; anything else becomes '_'. */
    fun cleanName(s: String) = s.map { if (it.code in 32..126 && it != '"' && it != '\\') it else '_' }.joinToString("").trim().take(47).ifEmpty { "Show" }

    /**
     * Sends [payload] to the box on [io]. [progress] gets 0..1. Throws [Failure] with a
     * message meant for the user.
     */
    fun send(io: LineIo, payload: ByteArray, name: String, progress: (Float) -> Unit = {}) {
        if (payload.isEmpty()) throw Failure("Nothing to send")
        if (payload.size > MAX_BYTES) throw Failure("This show is too big for a box (${payload.size / 1024} KB, max ${MAX_BYTES / 1024} KB)")
        // Does this firmware have the mailbox at all? Old boxes stay silent on USB input.
        val info = ask(io, "STASH INFO", 2500, retries = 2)
            ?: throw Failure("The box didn't answer. It needs firmware 4.4 or newer: update it in Settings → Firmware updates")
        if (info.optInt("ok", 1) == 0 && info.optInt("has") == 0) throw Failure("This box has no storage for a show (unusual partition scheme)")
        val crc = crc(payload)
        expectOk(io, "STASH BEGIN ${payload.size} $crc ${cleanName(name)}", 4000)
        var off = 0
        while (off < payload.size) {
            val n = minOf(CHUNK, payload.size - off)
            val b64 = Base64.getEncoder().encodeToString(payload.copyOfRange(off, off + n))
            val r = expectOk(io, "STASH DATA $off $b64", 3000)
            off += n
            if (r.optInt("off", -1) != off) throw Failure("The box lost track of the transfer, try again")
            progress(off.toFloat() / payload.size)
        }
        expectOk(io, "STASH END", 8000)
    }

    /** What the box is holding, or null if it didn't answer (old firmware). */
    fun info(io: LineIo): JSONObject? = ask(io, "STASH INFO", 2500, retries = 2)

    fun clear(io: LineIo) { expectOk(io, "STASH CLEAR", 4000) }

    private fun expectOk(io: LineIo, cmd: String, timeoutMs: Long): JSONObject {
        val r = ask(io, cmd, timeoutMs) ?: throw Failure("The box stopped answering (USB cable?)")
        if (r.optInt("ok") != 1) throw Failure(when (val e = r.optString("err")) {
            "not_safe" -> "The box is armed: disarm it (key out) and try again"
            "crc_mismatch" -> "The show didn't arrive intact, try again"
            "no_storage" -> "This box has no storage for a show (unusual partition scheme)"
            else -> "The box refused: $e"
        })
        return r
    }

    /** Sends [cmd] and waits for the box's {"t":"stash"} answer, skipping its status/info lines. */
    private fun ask(io: LineIo, cmd: String, timeoutMs: Long, retries: Int = 0): JSONObject? {
        repeat(retries + 1) {
            io.writeLine(cmd)
            val end = System.currentTimeMillis() + timeoutMs
            while (true) {
                val left = end - System.currentTimeMillis()
                if (left <= 0) break
                val l = io.readLine(left) ?: break
                if (!l.startsWith("{")) continue
                val j = runCatching { JSONObject(l) }.getOrNull() ?: continue
                if (j.optString("t") == "stash") return j
            }
        }
        return null
    }

    /** The box's USB port at 115200, opened without resetting the board (DTR/RTS low). */
    fun open(path: String): LineIo {
        val p = SerialPort.getCommPort(path)
        p.setComPortParameters(115200, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY)
        p.setFlowControl(SerialPort.FLOW_CONTROL_DISABLED)
        p.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING, 100, 1000)
        runCatching { p.clearDTR(); p.clearRTS() }
        if (!p.openPort()) throw Failure("Couldn't open $path (is another program using it?)")
        runCatching { p.clearDTR(); p.clearRTS() }
        return object : LineIo {
            private val line = StringBuilder()
            private val pending = ArrayDeque<String>()
            private val buf = ByteArray(512)
            override fun writeLine(s: String) { val b = (s + "\n").toByteArray(); p.writeBytes(b, b.size) }
            override fun readLine(timeoutMs: Long): String? {
                val end = System.currentTimeMillis() + timeoutMs
                while (pending.isEmpty() && System.currentTimeMillis() < end) {
                    val n = p.readBytes(buf, buf.size)
                    if (n < 0) throw Failure("The box was unplugged")
                    for (k in 0 until n) {
                        val c = buf[k].toInt().toChar()
                        if (c == '\n') { pending.add(line.toString().trim()); line.setLength(0) }
                        else if (c != '\r' && line.length < 2048) line.append(c)
                    }
                }
                return pending.removeFirstOrNull()
            }
            override fun close() { runCatching { p.closePort() } }
        }
    }
}
