package com.gus.pyroigniter.ui

import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.R
import com.gus.pyroigniter.UiState

@Composable
fun LogoMark(size: Dp) = Image(painterResource(R.drawable.logo_mark), contentDescription = null, modifier = Modifier.size(size))

/** Small pill: selected = filled accent. */
@Composable
fun Chip(text: String, selected: Boolean, enabled: Boolean = true, color: Color = Accent, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50))
            .background(if (selected) color else Color(0xFF242A30))
            .border(1.dp, if (selected) color else Color(0xFF353C44), RoundedCornerShape(50))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (selected) Color.Black else if (enabled) Color.White else Muted,
             fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, fontSize = 14.sp)
    }
}

@Composable
fun BoxBadge(no: Int, size: Dp = 30.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2C3A44)), contentAlignment = Alignment.Center) {
        Text("$no", color = Accent, fontWeight = FontWeight.Black, fontSize = (size.value * 0.5f).sp)
    }
}

fun fmtCountdown(s: Int) = if (s >= 60) "%d:%02d".format(s / 60, s % 60) else "$s s"

/** Countdown length: presets plus fine −/+ steps. */
@Composable
fun CountdownPicker(seconds: Int, enabled: Boolean, onChange: (Int) -> Unit) {
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                SectionTitle("Countdown")
                Text("Boxes beep every 10 s, then every second for the last 10", color = Muted, fontSize = 12.sp)
            }
            val step = if (seconds > 60) 15 else if (seconds > 30) 5 else 1
            Chip("−", false, enabled) { onChange(seconds - step) }
            Text(fmtCountdown(seconds), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black,
                 fontFamily = FontFamily.Monospace, modifier = Modifier.padding(horizontal = 10.dp))
            Chip("+", false, enabled) { onChange(seconds + step) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(5, 10, 15, 30, 60, 120, 300).forEach { s -> Chip(fmtCountdown(s), seconds == s, enabled) { onChange(s) } }
        }
    }
}

/** Live clock + ABORT ALL, pinned above every tab while any box is counting down or running. */
@Composable
fun LiveBanner(ui: UiState, onAbort: () -> Unit) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) withFrameMillis { now = SystemClock.elapsedRealtime() } }
    val run = ui.run
    val active = ui.boxes.filter { it.board.showActive }
    val clockMs = run?.clockMs(now) ?: active.firstOrNull()?.let { it.board.showMs + (now - it.statusAt).coerceIn(0, 1500) } ?: 0
    val countdown = clockMs < 0
    val bg = if (countdown) Color(0xFF4A3300) else Color(0xFF4A1010)

    Column(Modifier.fillMaxWidth().background(bg).padding(horizontal = 16.dp, vertical = 10.dp),
           verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(run?.title ?: "Show running", color = Color.White, fontWeight = FontWeight.Bold)
                val boxes = ui.runBoxes.ifEmpty { active }
                Text(boxes.joinToString("  ") { b ->
                    val st = when {
                        run != null && b.address in run.done -> "done"
                        !b.connected -> "LOST"
                        b.board.queued > 0 -> "${b.board.state} · ${b.board.queued} queued"
                        else -> b.board.state
                    }
                    "${b.label}: $st"
                }, color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp)
            }
            val sec = (-clockMs + 999) / 1000
            Text(
                if (countdown) "T−" + if (sec >= 60) "%d:%02d".format(sec / 60, sec % 60) else "$sec"
                else "T+%.1f".format(clockMs / 1000.0),
                color = if (countdown) Amber else Color.White, fontSize = 34.sp, fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
            )
        }
        Button(onClick = onAbort, modifier = Modifier.fillMaxWidth().height(64.dp),
               colors = ButtonDefaults.buttonColors(containerColor = Red)) {
            Text("ABORT ALL", fontSize = 26.sp, fontWeight = FontWeight.Black)
        }
    }
}

@Composable
fun StatePill(state: String, extra: String? = null) {
    val c = when (state) { "SAFE" -> Green; "ARMED", "COUNTDOWN", "SHOW" -> Red; else -> Muted }
    Badge(state + (extra?.let { " · $it" } ?: ""), c)
}

/** Outlined tinted label, the same as the desktop app's. */
@Composable
fun Badge(text: String, color: Color) {
    Box(Modifier.clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = 0.2f))
            .border(1.dp, color, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp)) {
        Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** Rounded status pill (show cards), as on the desktop. */
@Composable
fun StatusPill(text: String, color: Color) {
    Box(Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.18f)).padding(horizontal = 10.dp, vertical = 3.dp)) {
        Text(text, color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun Dot(on: Boolean, color: Color = Green) =
    Box(Modifier.size(8.dp).clip(CircleShape).background(if (on) color else Color(0xFF555B61)))

@Composable
fun HSpace(w: Dp) = Spacer(Modifier.width(w))
