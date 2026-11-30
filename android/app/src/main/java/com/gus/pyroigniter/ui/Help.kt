package com.gus.pyroigniter.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private val HELP: List<Pair<String, List<String>>> = listOf(
    "Tabs" to listOf(
        "Fire: connect boxes, safety, arm, fire channels.",
        "Shows: your shows, effects and timelines.",
        "Plan: cue sheet, fuse cuts, totals, site map for the selected show.",
        "Play: upload, arm and run the selected show.",
    ),
    "Connecting" to listOf(
        "Scan finds boxes named PyroIgniter-N; N becomes the box number (change it with ⋮ on the box).",
        "First connection asks for the box's PIN (its Bluetooth passkey).",
        "Leaving the app (home, lock, call) disarms every box and turns safety on.",
        "Box forgets paired phones: hold PRG/BOOT 5 s while SAFE.",
    ),
    "Arming" to listOf(
        "Safety must be off.",
        "A box arms only with: connected and paired, live status, arm key in, at least one channel with continuity, state SAFE.",
        "Boxes disarm after 60 s armed with no activity, 3 s without a heartbeat, on link loss, key out, or DISARM.",
    ),
    "Firing" to listOf(
        "ARM on a box opens the fire overlay: ◀ ▶ pick the channel, hold FIRE for 1.5 s.",
        "Closing the overlay (DISARM AND CLOSE or back) disarms the box. It also closes when the box disarms on its own.",
        "FIRE CONTROLS on an armed box reopens the overlay.",
        "Countdown fire: turn it on above the boxes, pick channels on any boxes, set the countdown, hold start for 2 s.",
        "Green dot = continuity. A box pulses at most 4 channels at once; extras fire 0.5 s later (fuse guard).",
    ),
    "Box card" to listOf(
        "status: time since the last status. key: arm key and its volts. pack: firing battery volts, %, type.",
        "cont: continuity mask and channel list. owner: who armed it. sync: clock error. show: loaded cues. fw: firmware, board.",
    ),
    "Shows" to listOf(
        "Effects: products shared by all shows (type, own fuse delay, duration). Editing one updates every placement.",
        "Timeline: tap an effect to add it at the cursor, long-press to drag. Tap a placement to edit time, box and channel.",
        "Rig (⋮ in the editor): boxes, channels, delay fuse and burn rate, splice allowance, spares.",
        "Share / import: show JSON, or a show sent from the desktop through a box (offered when you connect to that box).",
    ),
    "Planner" to listOf(
        "Fire time of a channel = earliest (effect time − own fuse delay) of its effects.",
        "Later effects on a channel are chained with delay fuse: (light time − fire time) ÷ burn rate + splice allowance.",
        "If a cue fires before show time 0, the board clock is shifted so its T=0 is the first cue.",
    ),
    "Play" to listOf(
        "Upload sends each box its cues; each box confirms them.",
        "Arm, then hold START for 3 s. Every box counts down, beeping every 10 s and each of the last 10.",
        "ABORT ALL stays on screen while anything runs. A pulled key, a lost box or leaving the app stops every box.",
    ),
    "Advanced mode (⋮)" to listOf(
        "Plays the show's music on the phone and keeps every box's clock in step with it over Bluetooth.",
        "Speaker delay: 0 for the phone speaker or a cable, about 150–250 ms for Bluetooth speakers.",
        "± on each box: its clock error at the last check.",
    ),
    "Dry run (⋮)" to listOf(
        "Pretend boxes inside the phone: everything works, nothing real fires. Real boxes are disconnected.",
    ),
)

/** Plain reference for every feature. Opened from the ⋮ menu. */
@Composable
fun HelpScreen(onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Bg).statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp)) {
                Text("Help", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).padding(top = 8.dp))
                TextButton(onClick = onClose) { Text("Close") }
            }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                   verticalArrangement = Arrangement.spacedBy(14.dp)) {
                HELP.forEach { (title, lines) ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(title, color = Flame, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        lines.forEach { l ->
                            Row { Text("•", color = Muted, fontSize = 14.sp); Spacer(Modifier.width(8.dp)); Text(l, color = Color(0xFFDDE2E6), fontSize = 14.sp) }
                        }
                    }
                }
                Spacer(Modifier.padding(8.dp))
            }
        }
    }
}
