package com.gus.pyroigniter.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.desktop.AppState
import com.gus.pyroigniter.desktop.EditorTab
import com.gus.pyroigniter.show.Planner
import com.gus.pyroigniter.show.Severity
import kotlinx.coroutines.delay

@Composable
fun App(state: AppState) {
    PyroTheme {
        // autosave
        LaunchedEffect(Unit) { while (true) { delay(700); state.flush() } }
        // start-up: the app is up (an installed update started fine), find the PyroLink, watch USB for firmware
        LaunchedEffect(Unit) { state.appUpdates.markStarted(); state.startup() }
        // messages fade after a few seconds
        LaunchedEffect(state.message) { if (state.message != null) { delay(4000); state.message = null } }
        // firing messages go to the same strip
        LaunchedEffect(state.fire.toast) { state.fire.toast?.let { state.message = it; state.fire.toast = null } }
        PlaybackClock(state)

        Column(Modifier.fillMaxSize().background(Bg)) {
            MainHeader(state)
            Box(Modifier.weight(1f)) {
                when (state.mainTab) {
                    MainTab.FIRE -> FirePage(state)
                    MainTab.SETTINGS -> SettingsPage(state)
                    MainTab.SHOWS -> Column(Modifier.fillMaxSize()) {
                    if (state.openShow == null) Box(Modifier.weight(1f)) { LibraryScreen(state) }
                    else {
                        EditorHeader(state)
                        Box(Modifier.weight(1f)) {
                            when (state.tab) {
                                EditorTab.TIMELINE -> TimelineScreen(state)
                                EditorTab.PLAN -> PlanScreen(state)
                                EditorTab.SITE -> SiteScreen(state)
                                EditorTab.PLAYER -> PlayerScreen(state)
                            }
                        }
                    }
                    }
                }
                if (state.fire.fireOverlay) FireOverlay(state)
                if (state.phone.dialogOpen) SendToPhoneDialog(state)
            }
            state.message?.let {
                Text(it, color = Color.Black, fontSize = 13.sp, modifier = Modifier.fillMaxWidth().background(Amber).padding(horizontal = 12.dp, vertical = 5.dp))
            }
        }
    }
}

/** Moves the cursor during preview playback, following the music if there is any. Visual only. */
@Composable
private fun PlaybackClock(state: AppState) {
    LaunchedEffect(state.playing) {
        if (!state.playing) return@LaunchedEffect
        val end = state.showEndS() + 2
        if (state.cursorS >= end - 2) state.cursorS = 0.0
        val startT = state.cursorS
        val offset = state.openExtras.musicOffsetS
        val music = state.music
        var audio = false
        val t0 = withFrameNanos { it }
        var musicStarted = false
        while (state.playing) {
            val now = withFrameNanos { it }
            val clockT = startT + (now - t0) / 1e9
            // start the music once the show clock reaches it
            if (music != null && !musicStarted && clockT >= offset && clockT < offset + music.durationS) {
                audio = music.play(clockT - offset); musicStarted = true
            }
            val pos = if (audio) music?.positionS else null
            state.cursorS = if (pos != null) pos + offset else clockT
            if (state.cursorS > end) { state.stopPlayback(); break }
        }
        music?.stop()
    }
}

@Composable
private fun EditorHeader(state: AppState) {
    val show = state.openShow ?: return
    val plan = state.plan
    Row(
        Modifier.fillMaxWidth().height(48.dp).background(Color(0xFF15181B)).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        IconButton(onClick = { state.closeShow() }, enabled = state.fire.run == null) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Shows", tint = Color.White) }
        Text(show.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
             modifier = Modifier.width(220.dp))
        EditorTab.entries.forEach { t ->
            val on = state.tab == t
            val tint = if (t == EditorTab.PLAYER) Red else Accent
            Box(Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) tint.copy(alpha = 0.2f) else Color.Transparent)
                    .clickable { state.tab = t }.pointerHoverIcon(PointerIcon.Hand).padding(horizontal = 14.dp, vertical = 7.dp)) {
                Text(t.label, color = if (on) tint else Color.White, fontSize = 14.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
        IconButton(onClick = { state.undo() }, enabled = state.canUndo) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo", tint = if (state.canUndo) Color.White else Muted) }
        IconButton(onClick = { state.redo() }, enabled = state.canRedo) { Icon(Icons.AutoMirrored.Filled.Redo, "Redo", tint = if (state.canRedo) Color.White else Muted) }
        OutlinedButton(onClick = { state.phone.dialogOpen = true }, modifier = Modifier.height(32.dp),
                       contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)) { Text("Send to phone", fontSize = 12.sp) }
        Spacer(Modifier.weight(1f))
        if (plan != null) {
            HeaderStat("Length", Planner.formatTime(plan.showLengthS))
            HeaderStat("Cues", "${plan.channelsUsed}/${show.rig.boardChannels * show.rig.boxes}")
            HeaderStat("E-matches", "${plan.matchesToBring}")
            HeaderStat(show.rig.fuseName, if (plan.fuseToBringInches > 0) Planner.formatLength(plan.fuseToBringInches) else "none")
            val errors = plan.issues.count { it.severity == Severity.ERROR }
            val warns = plan.issues.count { it.severity == Severity.WARNING }
            Box(Modifier.clip(RoundedCornerShape(8.dp)).background((if (errors > 0) Red else if (warns > 0) Amber else Green).copy(alpha = 0.2f))
                    .clickable { state.tab = EditorTab.PLAN }.padding(horizontal = 10.dp, vertical = 5.dp)) {
                Text(when { errors > 0 -> "$errors error${if (errors == 1) "" else "s"}"; warns > 0 -> "$warns warning${if (warns == 1) "" else "s"}"; else -> "Plan OK" },
                     color = if (errors > 0) Red else if (warns > 0) Amber else Green, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun HeaderStat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(horizontal = 6.dp)) {
        Text(label, color = Muted, fontSize = 10.sp)
        Text(value, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}
