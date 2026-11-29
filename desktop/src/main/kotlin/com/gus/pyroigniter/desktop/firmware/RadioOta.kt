package com.gus.pyroigniter.desktop.firmware

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64

/**
 * Sends one box its new firmware over the radio, through the PyroLink (PyroLink 1.5+, box 4.7+).
 *
 * Line protocol to the PyroLink:
 *   OTA <box> BEGIN <size> <sha256 hex>    OTA <box> DATA <offset> <base64, up to 800 bytes>
 *   OTA <box> END                          OTA <box> ABORT
 * Each request is answered with {"t":"ota","b":box,"op":"begin|data|end|abort","st":code,"next":offset},
 * where `next` is how many bytes the box has written so far. The PyroLink resends lost radio
 * frames itself; this side always continues from the box's `next`, so nothing is skipped.
 * The box checks the SHA-256, that the image was built for it (box number + board) and
 * Espressif's image check before it switches to the new firmware.
 */
class RadioOta(private val write: (String) -> Boolean) {
    private val replies = Channel<JSONObject>(Channel.UNLIMITED)

    /** Feed every {"t":"ota"} line from the PyroLink here. */
    fun onReply(j: JSONObject) { replies.trySend(j) }

    class Failed(message: String) : Exception(message)

    /**
     * Returns normally once the box has accepted and checked the whole image (it then restarts).
     * [progress] gets bytes the box has written so far. Throws [Failed] with a readable reason.
     */
    suspend fun send(box: Int, image: ByteArray, progress: (Long, Long) -> Unit = { _, _ -> }) {
        while (replies.tryReceive().isSuccess) { /* drop stale replies */ }
        val sha = MessageDigest.getInstance("SHA-256").digest(image).joinToString("") { "%02x".format(it) }
        try {
            request(box, "BEGIN ${image.size} $sha", "begin", BEGIN_WAIT_MS).also { check(it, "begin") }
            var next = 0L
            var stuck = 0
            progress(0, image.size.toLong())
            while (next < image.size) {
                val off = next.toInt()
                val n = minOf(BLOCK, image.size - off)
                val b64 = Base64.getEncoder().encodeToString(image.copyOfRange(off, off + n))
                val r = request(box, "DATA $off $b64", "data", DATA_WAIT_MS, allowTimeout = true)
                val st = r?.optInt("st", -1) ?: NO_ANSWER
                if (st == NO_ANSWER) { if (++stuck > MAX_STUCK) throw Failed("the box stopped answering at ${pct(next, image.size)}"); continue }
                if (st != 0) throw Failed(reason(st))
                val got = r!!.optLong("next", next).coerceIn(0, image.size.toLong())
                stuck = if (got > next) 0 else stuck + 1
                if (stuck > MAX_STUCK) throw Failed("the box made no progress at ${pct(next, image.size)}")
                next = got
                progress(next, image.size.toLong())
            }
            request(box, "END", "end", END_WAIT_MS).also { check(it, "end") }
        } catch (e: Throwable) {
            write("OTA $box ABORT")
            throw e
        }
    }

    private fun check(r: JSONObject?, op: String) {
        val st = r?.optInt("st", -1) ?: NO_ANSWER
        if (st != 0) throw Failed(if (st == NO_ANSWER) "no answer from the PyroLink ($op)" else reason(st))
    }

    private suspend fun request(box: Int, cmd: String, op: String, waitMs: Long, allowTimeout: Boolean = false): JSONObject? {
        if (!write("OTA $box $cmd")) throw Failed("the PyroLink isn't connected")
        val r = withTimeoutOrNull(waitMs) {
            while (true) {
                val j = replies.receive()
                if (j.optInt("b") == box && (j.optString("op") == op || j.optString("op") == "?")) return@withTimeoutOrNull j
            }
            @Suppress("UNREACHABLE_CODE") null
        }
        if (r == null && !allowTimeout) throw Failed("no answer from the PyroLink ($op)")
        return r
    }

    private fun pct(n: Long, of: Int) = "${n * 100 / maxOf(1, of)} %"

    companion object {
        const val BLOCK = 800
        const val BEGIN_WAIT_MS = 6_000L
        const val DATA_WAIT_MS = 4_000L
        const val END_WAIT_MS = 15_000L
        const val MAX_STUCK = 6
        private const val NO_ANSWER = -100

        /** Box / PyroLink status codes (PyroNet.h PN_OTA_*, PyroLink relay codes). */
        fun reason(st: Int) = when (st) {
            1 -> "the box isn't SAFE (disarm it, wait for any check to finish)"
            2 -> "the arm key is in — take it out"
            3 -> "the box has no room for a second firmware (update it by USB once to get the new layout)"
            4 -> "the box couldn't write its flash"
            5 -> "the firmware arrived damaged (checksum)"
            6 -> "that firmware was built for a different box or board"
            7 -> "the box rejected the firmware image"
            8 -> "the box lost the update (it restarted or timed out)"
            9 -> "the box didn't get the whole firmware"
            20 -> "the box isn't reachable on ESP-NOW (LoRa can't carry updates)"
            21 -> "no answer from the box over the radio"
            22 -> "another radio update is running"
            23 -> "the PyroLink didn't understand the request"
            else -> "error $st"
        }
    }
}
