package com.gus.pyroigniter.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.gus.pyroigniter.desktop.fire.FireState
import com.gus.pyroigniter.desktop.firmware.BoxMailbox
import com.gus.pyroigniter.desktop.firmware.DevKind
import com.gus.pyroigniter.desktop.firmware.FirmwareUpdater
import com.gus.pyroigniter.desktop.firmware.Release
import com.gus.pyroigniter.desktop.firmware.UsbDevice
import com.gus.pyroigniter.show.Show
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Send to phone" without a PyroLink: the show goes into a box plugged in by USB, and the
 * phone picks it up from that box over Bluetooth. No network of any kind is involved.
 */
class PhoneSender(private val firmware: FirmwareUpdater, private val fire: FireState) {
    companion object { const val MIN_BOX = "4.4.0" }
    private val scope = CoroutineScope(SupervisorJob() + FireState.Ui)

    var dialogOpen by mutableStateOf(false)
    var sending by mutableStateOf<String?>(null); private set      // device path while sending
    var progress by mutableStateOf(0f); private set
    var result by mutableStateOf<String?>(null); private set
    var ok by mutableStateOf(false); private set

    /** Boxes on USB (identified), newest-firmware first. */
    val boxes get() = firmware.devices.filter { it.checked && it.kind == DevKind.BOX }
    val probing get() = firmware.devices.any { !it.checked && !it.inUse }

    fun supports(d: UsbDevice) = !Release.older(d.release, MIN_BOX)

    fun blocker(d: UsbDevice): String? = when {
        fire.run != null -> "A show is running"
        firmware.busy != null -> "Wait for the firmware job to finish"
        sending != null -> "Already sending"
        !supports(d) -> "${d.name} has firmware ${d.release ?: "older than 4.2"}: it needs $MIN_BOX or newer"
        d.state != null && d.state != "SAFE" -> "${d.name} is ${d.state}: disarm it first"
        else -> null
    }

    /** [showJson] = the phone export of the show (the same file as File → Export show for the phone). */
    fun send(d: UsbDevice, show: Show, showJson: String) {
        blocker(d)?.let { result = it; ok = false; return }
        val payload = BoxMailbox.pack(showJson)
        sending = d.path; progress = 0f; result = null; ok = false
        firmware.portHeld = d.path
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    BoxMailbox.open(d.path).use { io ->
                        BoxMailbox.send(io, payload, show.name) { p -> scope.launch { progress = p } }
                    }
                }
            }
            firmware.portHeld = null
            sending = null
            r.onSuccess {
                ok = true
                result = "✓ “${show.name}” is waiting in ${d.name}. Connect the phone app to ${d.name} and it will offer to import it."
                fire.say("Show “${show.name}” left in ${d.name} for the phone")
            }.onFailure { e ->
                ok = false
                result = "✗ " + (if (e is BoxMailbox.Failure) e.message else "Couldn't send: ${e.message}")
            }
        }
    }
}
