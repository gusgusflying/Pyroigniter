package com.gus.pyroigniter.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.desktop.AppState
import com.gus.pyroigniter.desktop.fire.FireState

/**
 * Single-channel firing: opens when a channel is picked on an armed box. Shows what will
 * fire; you add or remove channels with the chips, type FIRE and press Enter. The buzzer
 * sounds for 0.7 s and then the fire commands go out. Cancel closes it without firing.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FireOverlay(state: AppState) {
    val f = state.fire
    val accent = if (f.testMode) TestPurple else Red
    var typed by remember { mutableStateOf("") }
    var hint by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    DisposableEffect(Unit) { state.dialogsOpen++; onDispose { state.dialogsOpen = (state.dialogsOpen - 1).coerceAtLeast(0) } }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    fun submit() {
        if (f.firing) return
        if (typed.trim().equals("FIRE", ignoreCase = true)) { hint = null; f.fireConfirmed() }
        else { hint = "Type FIRE exactly, then press Enter"; typed = "" }
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.78f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { runCatching { focus.requestFocus() } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.width(640.dp).clip(RoundedCornerShape(16.dp)).background(CardBg).border(3.dp, accent, RoundedCornerShape(16.dp)).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Flame(Modifier.size(150.dp), lit = f.firing)
            Text(if (f.testMode) "TEST FIRE" else "FIRE", color = accent, fontSize = 40.sp, fontWeight = FontWeight.Black)

            // what fires
            Text(if (f.fireTargets.isEmpty()) "No channel picked" else
                     f.fireTargets.groupBy({ it.first }, { it.second }).entries.joinToString("   ·   ") { (no, chs) ->
                         "Box $no: ch " + chs.joinToString(", ")
                     },
                 color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            // chips to add / remove channels on every armed box
            f.boxes.filter { it.online && it.token != null }.forEach { b ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(b.label, color = Muted, fontSize = 13.sp, modifier = Modifier.width(56.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        (1..(b.board.channels.takeIf { it > 0 } ?: 8)).forEach { ch ->
                            val on = (b.no to ch) in f.fireTargets
                            val can = b.canFire(ch, f.safetyOn, f.testMode)
                            Box(Modifier.size(32.dp).clip(RoundedCornerShape(6.dp))
                                    .background(if (on) accent else if (can) CardBg2 else CardBg2.copy(alpha = 0.4f))
                                    .border(1.dp, if (on) Color.White else if (can) Line else Color.Transparent, RoundedCornerShape(6.dp))
                                    .clickable(enabled = !f.firing && (on || can)) { f.toggleTarget(b.no, ch); runCatching { focus.requestFocus() } },
                                contentAlignment = Alignment.Center) {
                                Text("$ch", color = if (on) Color.Black else if (can) Color.White else Muted, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
            Text("Click to add or remove channels. Only channels with continuity on an armed box can be picked.", color = Muted, fontSize = 12.sp)

            if (f.firing) {
                BuzzerProgress(accent)
                Text("FIRING…", color = accent, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            } else {
                OutlinedTextField(
                    typed, { typed = it.take(12); hint = null },
                    singleLine = true,
                    placeholder = { Text("Type FIRE, then press Enter", color = Muted) },
                    textStyle = TextStyle(color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold,
                                          fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = accent, cursorColor = accent),
                    modifier = Modifier.fillMaxWidth().height(72.dp).focusRequester(focus).onPreviewKeyEvent { e ->
                        if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) { submit(); true } else false
                    },
                )
                val blocker = f.fireTargetsBlocker()
                (hint ?: blocker)?.let { Text(it, color = Amber, fontSize = 13.sp) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                OutlinedButton(onClick = { f.cancelFire() }) { Text(if (f.firing) "STOP — don't fire" else "Cancel") }
                Text("Esc = ABORT ALL (disarms every box)", color = Muted, fontSize = 12.sp)
            }
        }
    }
}

/** Fills over the buzzer time, so you can see when the command will go out. */
@Composable
private fun BuzzerProgress(color: Color) {
    var p by remember { mutableStateOf(0f) }
    LaunchedEffect(Unit) {
        val t0 = withFrameNanos { it }
        while (p < 1f) { val now = withFrameNanos { it }; p = ((now - t0) / 1e6f / FireState.FIRE_BUZZ_MS).coerceAtMost(1f) }
    }
    LinearProgressIndicator(progress = { p }, color = color, trackColor = CardBg2, modifier = Modifier.fillMaxWidth().height(10.dp))
}

/** A big drawn flame (no emoji font needed). Brighter while the buzzer sounds. */
@Composable
private fun Flame(modifier: Modifier, lit: Boolean) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        fun flame(scale: Float): Path {
            val cx = w / 2; val bottom = h * 0.97f
            val fw = w * 0.42f * scale; val top = h - (h * 0.95f * scale)
            return Path().apply {
                moveTo(cx, top)
                cubicTo(cx + fw * 0.15f, h * 0.25f + top * 0.3f, cx + fw * 1.1f, h * 0.45f, cx + fw * 0.95f, h * 0.68f)
                cubicTo(cx + fw * 0.85f, h * 0.88f, cx + fw * 0.4f, bottom, cx, bottom)
                cubicTo(cx - fw * 0.4f, bottom, cx - fw * 0.85f, h * 0.88f, cx - fw * 0.95f, h * 0.68f)
                cubicTo(cx - fw * 1.05f, h * 0.5f, cx - fw * 0.5f, h * 0.42f, cx - fw * 0.3f, h * 0.2f + top * 0.4f)
                cubicTo(cx - fw * 0.05f, h * 0.38f, cx + fw * 0.05f, h * 0.2f, cx, top)
                close()
            }
        }
        val a = if (lit) 1f else 0.85f
        drawPath(flame(1f), Brush.verticalGradient(listOf(Color(0xFFFF3D00).copy(alpha = a), Color(0xFFE53935).copy(alpha = a)),
                                                    startY = 0f, endY = h))
        drawPath(flame(0.68f), Brush.verticalGradient(listOf(Color(0xFFFF9100), Color(0xFFFFC400)), startY = h * 0.3f, endY = h))
        drawPath(flame(0.38f), Color(0xFFFFF59D).copy(alpha = if (lit) 1f else 0.9f))
    }
}
