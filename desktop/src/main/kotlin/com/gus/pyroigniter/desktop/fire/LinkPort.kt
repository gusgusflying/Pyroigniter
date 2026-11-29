package com.gus.pyroigniter.desktop.fire

import com.fazecast.jSerialComm.SerialPort
import java.io.IOException

/** One serial port as seen in the port picker. */
data class PortInfo(val path: String, val label: String) {
    /** USB-serial chips found on ESP32 boards (CP210x on the Heltec V3, CH340, native USB). */
    val looksLikeEsp32 get() = Regex("CP210|CH34|USB|ACM|Silicon Labs|Espressif", RegexOption.IGNORE_CASE).containsMatchIn("$path $label")
}

/**
 * The USB serial link to the PyroLink radio: 460800 baud, text lines both ways.
 * A reader thread splits incoming bytes into lines and hands them to [onLine];
 * [onClosed] runs once when the port goes away (unplugged, closed, error).
 */
class LinkPort private constructor(private val port: SerialPort, private val onLine: (String) -> Unit, private val onClosed: (String?) -> Unit) {
    @Volatile private var open = true
    private val writeLock = Any()

    private val reader = Thread({
        val buf = ByteArray(1024)
        val line = StringBuilder()
        var why: String? = null
        try {
            while (open) {
                val n = port.readBytes(buf, buf.size)
                if (n < 0) { why = "port closed"; break }
                for (i in 0 until n) {
                    val c = buf[i].toInt().toChar()
                    if (c == '\n') { val s = line.toString().trim(); line.setLength(0); if (s.isNotEmpty()) onLine(s) }
                    else if (c != '\r') { if (line.length < 2048) line.append(c) else line.setLength(0) }
                }
                if (!port.isOpen) { why = "port closed"; break }
            }
        } catch (e: Exception) { why = e.message ?: "read error" }
        close()
        onClosed(why)
    }, "pyrolink-reader").apply { isDaemon = true }

    init { reader.start() }

    val path: String get() = port.systemPortPath

    /** Sends one line (adds the newline). Returns false if the port is gone. */
    fun write(line: String): Boolean = synchronized(writeLock) {
        if (!open) return false
        val b = (line + "\n").toByteArray(Charsets.US_ASCII)
        try { port.writeBytes(b, b.size) == b.size } catch (_: Exception) { false }
    }

    fun close() {
        if (!open) return
        open = false
        runCatching { port.closePort() }
    }

    companion object {
        const val BAUD = 460800

        fun list(): List<PortInfo> = runCatching {
            SerialPort.getCommPorts().map { PortInfo(it.systemPortPath, "${it.systemPortPath} — ${it.portDescription}") }
        }.getOrDefault(emptyList()).sortedByDescending { it.looksLikeEsp32 }

        /** Opens [path]. Throws IOException with a human message when it can't. */
        fun open(path: String, onLine: (String) -> Unit, onClosed: (String?) -> Unit): LinkPort {
            val p = SerialPort.getCommPort(path)
            p.setComPortParameters(BAUD, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY)
            p.setFlowControl(SerialPort.FLOW_CONTROL_DISABLED)
            p.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING, 200, 200)
            if (!p.openPort()) {
                val linux = System.getProperty("os.name").lowercase().contains("linux")
                throw IOException("Couldn't open $path." + if (linux)
                    " On Linux your user must be in the 'dialout' group: sudo usermod -aG dialout \$USER, then log out and back in." else "")
            }
            // DTR/RTS low = the ESP32's auto-reset circuit leaves it running.
            p.clearDTR(); p.clearRTS()
            return LinkPort(p, onLine, onClosed)
        }
    }
}
