package com.gus.pyroigniter.show

import org.json.JSONObject
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream

/**
 * The phone half of the box's show mailbox (box firmware 4.4+): the desktop app leaves a
 * gzip'd show in a box over USB; the phone reads it over Bluetooth with
 * STASH INFO / STASH GET <offset> / STASH CLEAR.
 */
object ShowMailbox {
    /** The bytes in a stash_data event, if it's the chunk at [offset]. */
    fun chunk(j: JSONObject, offset: Int): ByteArray? {
        if (j.optInt("off", -1) != offset || !j.has("d")) return null
        return runCatching { Base64.getDecoder().decode(j.getString("d")) }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    /** Checks length + CRC-32 and unzips to the show's JSON text. Throws with a readable message. */
    fun unpack(bytes: ByteArray, len: Int, crc: Long): String {
        val c = CRC32().apply { update(bytes) }.value
        if (bytes.size != len || c != crc) throw IllegalStateException("the show didn't arrive intact")
        return GZIPInputStream(bytes.inputStream()).readBytes().toString(Charsets.UTF_8)
    }
}
