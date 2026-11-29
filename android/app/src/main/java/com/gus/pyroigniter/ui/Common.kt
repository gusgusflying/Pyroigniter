package com.gus.pyroigniter.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

val Bg = Color(0xFF101214)
val CardBg = Color(0xFF1B1F23)
val Green = Color(0xFF43A047)
val Amber = Color(0xFFF9A825)
val Red = Color(0xFFE53935)
val Muted = Color(0xFF8A939C)
val Accent = Color(0xFF4FC3F7)
// same as the desktop app
val Flame = Color(0xFFFF7A1A)
val CardBg2 = Color(0xFF23282D)
val Line = Color(0xFF30363C)
val DryRunPurple = Color(0xFF5E35B1)
val DryRunLight = Color(0xFFB39DDB)

/** Distinct colours for channels in timelines. */
val ChannelColors = listOf(
    0xFFEF5350, 0xFFFFA726, 0xFFFFEE58, 0xFF66BB6A, 0xFF26C6DA, 0xFF42A5F5, 0xFF7E57C2, 0xFFEC407A,
    0xFF8D6E63, 0xFFD4E157, 0xFF26A69A, 0xFF5C6BC0, 0xFFAB47BC, 0xFFFF7043, 0xFF9CCC65, 0xFF29B6F6,
).map { Color(it) }
fun channelColor(ch: Int) = ChannelColors[(ch - 1).mod(ChannelColors.size)]

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardBg)
            .border(1.dp, Color(0xFF242A31), RoundedCornerShape(16.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

@Composable
fun SectionTitle(text: String) =
    Text(text, color = Color.White, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)

@Composable
fun CheckRow(label: String, ok: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (ok) "✓" else "✗", color = if (ok) Green else Red, fontWeight = FontWeight.Bold,
             modifier = Modifier.width(24.dp))
        Text(label, color = if (ok) Color.White else Muted, fontSize = 14.sp)
    }
}

@Composable
fun Stat(label: String, value: String, color: Color = Color.White, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Muted, fontSize = 12.sp)
        Text(value, color = color, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * A press-and-hold control: a ring/fill grows while held, [onComplete] runs only if the
 * hold lasts [holdMs]. Releasing early — or [enabled] going false mid-hold — cancels.
 */
@Composable
fun HoldButton(
    enabled: Boolean,
    holdMs: Int,
    modifier: Modifier,
    shape: Shape,
    activeColor: Color,
    onComplete: () -> Unit,
    onPressedChange: (Boolean) -> Unit = {},
    content: @Composable () -> Unit,
) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var job by remember { mutableStateOf<Job?>(null) }

    val pressedCb by rememberUpdatedState(onPressedChange)
    // The gesture handler below lives across recompositions (it restarts only when
    // [enabled] changes), so it must call the CURRENT onComplete — e.g. the channel
    // picked right now, not the one picked when the button became enabled.
    val completeCb by rememberUpdatedState(onComplete)
    LaunchedEffect(enabled) { if (!enabled) { job?.cancel(); pressedCb(false); progress.snapTo(0f) } }
    DisposableEffect(Unit) { onDispose { pressedCb(false) } }

    Box(
        modifier
            .clip(shape)
            .background(if (enabled) activeColor else Color(0xFF2A2E33))
            .border(3.dp, if (enabled) Color.White.copy(alpha = 0.35f) else Color(0xFF3A3F45), shape)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(onPress = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    pressedCb(true)
                    job = scope.launch {
                        progress.snapTo(0f)
                        progress.animateTo(1f, tween(holdMs, easing = LinearEasing))
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        completeCb()
                    }
                    tryAwaitRelease()
                    pressedCb(false)
                    job?.cancel()
                    scope.launch { progress.animateTo(0f, tween(180)) }
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize().padding(6.dp)) {
            drawArc(Color.White, -90f, 360f * progress.value, useCenter = false,
                    style = Stroke(6.dp.toPx(), cap = StrokeCap.Round))
        }
        content()
    }
}

@Composable
fun NumberField(
    label: String, value: String, onChange: (String) -> Unit,
    modifier: Modifier = Modifier, suffix: String? = null, isError: Boolean = false,
) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) },
        singleLine = true, isError = isError, modifier = modifier,
        suffix = suffix?.let { { Text(it, color = Muted) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
}

/** Accepts "83.5", "1:23.5" or "1:23". Returns null if unparseable. */
fun parseTime(text: String): Double? {
    val t = text.trim()
    if (t.isEmpty()) return null
    val neg = t.startsWith("-")
    val body = t.removePrefix("-")
    val v = if (":" in body) {
        val (m, s) = body.split(":", limit = 2)
        val mm = m.toIntOrNull() ?: return null
        val ss = s.toDoubleOrNull() ?: return null
        mm * 60 + ss
    } else body.toDoubleOrNull() ?: return null
    return if (neg) -v else v
}

fun fmtNum(d: Double): String =
    if (d == Math.floor(d) && kotlin.math.abs(d) < 1e7) d.toLong().toString() else "%.2f".format(d).trimEnd('0').trimEnd('.')
