package com.gus.pyroigniter.desktop.fire

import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Ring buffer of every line to (→) and from (←) the PyroLink, plus notes (command round
 * trips), for the Fire tab's raw log. Thread-safe; the UI takes snapshots.
 */
class Traffic(private val max: Int = 4000) {
    enum class Kind { CMD, ACK, EVENT, STATUS, HEARTBEAT, LINK, NOTE, OTHER }
    data class Line(val time: String, val out: Boolean, val box: Int?, val kind: Kind, val text: String) {
        override fun toString() = "$time ${if (kind == Kind.NOTE) "·" else if (out) "→" else "←"} $text"
    }

    private val buf = ArrayDeque<Line>()
    @Volatile var version = 0L; private set
    private val fmt = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")

    fun add(out: Boolean, text: String) = push(Line(LocalTime.now().format(fmt), out, boxOf(text), kindOf(out, text), text))
    fun note(box: Int?, text: String) = push(Line(LocalTime.now().format(fmt), false, box, Kind.NOTE, text))
    fun clear() = synchronized(buf) { buf.clear(); version++ }
    fun snapshot(): List<Line> = synchronized(buf) { buf.toList() }

    private fun push(l: Line) = synchronized(buf) { buf.addLast(l); while (buf.size > max) buf.removeFirst(); version++ }

    companion object {
        fun boxOf(t: String): Int? = if (t.startsWith("@")) t.drop(1).takeWhile { it.isDigit() }.toIntOrNull() else
            Regex("\"b\":(\\d+)").find(t)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 && !t.startsWith("{\"t\":\"link\"") }
        fun kindOf(out: Boolean, t: String): Kind = when {
            out && (t == "PING" || t.startsWith("CLK ")) -> Kind.HEARTBEAT
            out && t.endsWith(" PING") -> Kind.HEARTBEAT
            out -> Kind.CMD
            t.startsWith("{\"t\":\"ack\"") -> Kind.ACK
            t.startsWith("{\"t\":\"link\"") -> Kind.LINK
            "\"t\":\"status\"" in t || "\"t\":\"info\"" in t -> Kind.STATUS
            "\"t\":\"evt\"" in t || "\"t\":\"ota\"" in t -> Kind.EVENT
            else -> Kind.OTHER
        }
    }
}
