package com.gus.pyroigniter.ui

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gus.pyroigniter.BoxSync
import com.gus.pyroigniter.Conductor
import com.gus.pyroigniter.IgniterViewModel
import com.gus.pyroigniter.MusicChoice
import com.gus.pyroigniter.MusicState
import com.gus.pyroigniter.UiState
import com.gus.pyroigniter.show.Plan
import com.gus.pyroigniter.show.Planner
import com.gus.pyroigniter.show.Show
import kotlin.math.abs

/**
 * Advanced mode, before the show: the music (file, where it starts, speaker delay) and a
 * live Bluetooth link check for every box in the show.
 */
@Composable
fun AdvancedPreShow(ui: UiState, vm: IgniterViewModel, show: Show, plan: Plan) {
    val ctx = LocalContext.current
    val choice = ui.music[show.id]
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val name = runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: "Music"
        vm.setMusic(show.id, MusicChoice(uri.toString(), name, choice?.offsetS ?: 0.0))
    }
    var offsetText by remember(show.id, choice?.offsetS) { mutableStateOf(choice?.let { Planner.formatTime(it.offsetS) } ?: "0:00.0") }
    var delayText by remember(ui.speakerDelayMs) { mutableStateOf(ui.speakerDelayMs.toString()) }

    Panel {
        SectionTitle("Advanced · music")
        Text(choice?.name ?: "No music for this show", color = if (choice == null) Muted else Color.White,
             fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { pick.launch(arrayOf("audio/*")) }) { Text(if (choice == null) "Choose music…" else "Change…") }
            if (choice != null) OutlinedButton(onClick = { vm.setMusic(show.id, null) }) { Text("Remove") }
        }
        if (choice != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                NumberField("Music starts at show time", offsetText, { t ->
                    offsetText = t
                    parseTime(t)?.let { vm.setMusic(show.id, choice.copy(offsetS = it)) }
                }, modifier = Modifier.weight(1f), isError = parseTime(offsetText) == null)
                NumberField("Speaker delay", delayText, { t ->
                    delayText = t
                    t.trim().toIntOrNull()?.let { vm.setSpeakerDelay(it) }
                }, modifier = Modifier.weight(0.7f), suffix = "ms", isError = delayText.trim().toIntOrNull() !in 0..1000)
            }
            Text("Show time 0 = the start of your timeline. Speaker delay: 0 for the phone speaker or a cable, " +
                 "about 150–250 ms for Bluetooth speakers.", color = Muted, fontSize = 12.sp)
        }
    }

    val c by vm.conductor.ui.collectAsStateWithLifecycle()
    Panel {
        SectionTitle("Advanced · timing link")
        plan.boxesUsed.forEach { no ->
            val b = ui.box(no)
            val s = b?.let { c.boxes[it.address] }
            val (txt, col) = when {
                b == null -> "not connected" to Muted
                !vm.timingCapable(b) -> "firmware ${b.release ?: "older than 4.2"}: needs 4.5 for timing sync (plays on its own clock)" to Amber
                s?.rttMs == null -> "measuring…" to Muted
                s.rttMs > 80 -> "Bluetooth round trip %.0f ms: slow, move closer".format(s.rttMs) to Amber
                else -> "Bluetooth round trip %.0f ms ✓".format(s.rttMs) to Green
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                BoxBadge(no); HSpace(10.dp)
                Text(txt, color = col, fontSize = 13.sp)
            }
        }
        Text("During the show the phone measures every box's clock against the show clock about 4× a second " +
             "and corrects it (and locks the show clock to the music while it plays).", color = Muted, fontSize = 12.sp)
    }
}

/** Advanced mode, during the show: music state + every box's clock offset and link time. */
@Composable
fun AdvancedLive(ui: UiState, vm: IgniterViewModel, plan: Plan) {
    val c by vm.conductor.ui.collectAsStateWithLifecycle()
    Panel {
        SectionTitle("Timing")
        val (mTxt, mCol) = when (c.music) {
            MusicState.NONE -> "No music: boxes follow the phone's clock" to Muted
            MusicState.LOADING -> "Opening the music…" to Muted
            MusicState.WAITING -> "Music waiting for its start time" to Muted
            MusicState.PLAYING -> (if (c.musicLocked) "♫ ${c.musicName} · show clock locked to the music" + (c.songPosS?.let { " · " + Planner.formatTime(it) } ?: "")
                                   else "♫ ${c.musicName} · locking…") to (if (c.musicLocked) Green else Amber)
            MusicState.ENDED -> "Music ended · show clock runs on" to Muted
            MusicState.FAILED -> "Music couldn't be played: boxes follow the phone's clock" to Red
        }
        Text(mTxt, color = mCol, fontSize = 13.sp)
        plan.boxesUsed.forEach { no ->
            val b = ui.box(no) ?: return@forEach
            val s: BoxSync? = c.boxes[b.address]
            Row(verticalAlignment = Alignment.CenterVertically) {
                BoxBadge(no); HSpace(10.dp)
                val (txt, col) = when {
                    !vm.timingCapable(b) -> "own clock (firmware ${b.release ?: "old"})" to Amber
                    s == null || s.errMs == null -> "measuring…" to Muted
                    vm.conductor.stale(s) -> "no timing for a few seconds (Bluetooth busy?) · own clock" to Amber
                    else -> {
                        val e = s.errMs
                        "clock %+.0f ms · link %.0f ms · %d fixes".format(e, s.rttMs ?: 0.0, s.nudges) to
                            when { abs(e) < 15 -> Green; abs(e) < Conductor.WARN_MS -> Amber; else -> Red }
                    }
                }
                Text(txt, color = col, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
            }
        }
        Text("± = how far the box's clock was from the show clock at the last check, before it was corrected.",
             color = Muted, fontSize = 11.sp)
    }
}

/** Music still playing after the last cue (or after an ABORT it stops by itself). */
@Composable
fun MusicStillPlaying(vm: IgniterViewModel) {
    val c by vm.conductor.ui.collectAsStateWithLifecycle()
    if (!c.running) return
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("♫ ${c.musicName ?: "Music"} still playing", color = Color.White, modifier = Modifier.weight(1f))
            Button(onClick = vm::stopMusic) { Text("Stop music") }
        }
    }
}
