package com.gus.pyroigniter.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.desktop.AppState
import com.gus.pyroigniter.show.EffectType

val Bg = Color(0xFF101214)
val CardBg = Color(0xFF1B1F23)
val CardBg2 = Color(0xFF23282D)
val Line = Color(0xFF30363C)
val Green = Color(0xFF43A047)
val Amber = Color(0xFFF9A825)
val Red = Color(0xFFE53935)
val Muted = Color(0xFF8A939C)
val Accent = Color(0xFF4FC3F7)

/** Same channel palette as the phone, so bars look the same on both. */
val ChannelColors = listOf(
    0xFFEF5350, 0xFFFFA726, 0xFFFFEE58, 0xFF66BB6A, 0xFF26C6DA, 0xFF42A5F5, 0xFF7E57C2, 0xFFEC407A,
    0xFF8D6E63, 0xFFD4E157, 0xFF26A69A, 0xFF5C6BC0, 0xFFAB47BC, 0xFFFF7043, 0xFF9CCC65, 0xFF29B6F6,
).map { Color(it) }
fun channelColor(ch: Int) = ChannelColors[(ch - 1).mod(ChannelColors.size)]

fun typeColor(t: EffectType) = when (t) {
    EffectType.CAKE -> Color(0xFFFFA726); EffectType.SHELL -> Color(0xFF42A5F5); EffectType.FOUNTAIN -> Color(0xFFFFEE58)
    EffectType.MINE -> Color(0xFFEF5350); EffectType.COMET -> Color(0xFF26C6DA); EffectType.WHEEL -> Color(0xFFAB47BC)
    EffectType.OTHER -> Color(0xFF9E9E9E)
}

val PyroColors = darkColorScheme(
    primary = Accent, onPrimary = Color.Black, secondary = Amber, onSecondary = Color.Black,
    background = Bg, surface = CardBg, surfaceVariant = CardBg2, onSurface = Color.White, onSurfaceVariant = Muted,
    error = Red, outline = Line, surfaceContainer = CardBg, surfaceContainerHigh = CardBg2, surfaceContainerHighest = CardBg2,
)

@Composable
fun PyroTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = PyroColors, content = content)

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CardBg).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content,
    )
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = modifier)

@Composable
fun Stat(label: String, value: String, color: Color = Color.White, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Muted, fontSize = 12.sp)
        Text(value, color = color, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

/** A small clickable pill. */
@Composable
fun Pill(text: String, selected: Boolean = false, color: Color = Accent, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50))
            .background(if (selected) color.copy(alpha = 0.25f) else CardBg2)
            .border(1.dp, if (selected) color else Line, RoundedCornerShape(50))
            .let { if (enabled) it.clickable(onClick = onClick).pointerHoverIcon(PointerIcon.Hand) else it }
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) { Text(text, color = if (!enabled) Muted.copy(alpha = 0.5f) else if (selected) color else Color.White, fontSize = 12.sp) }
}

/**
 * A text field that only commits on Enter or when it loses focus, and resets when the
 * value changes elsewhere (undo, drag). Marks the app as "typing" so shortcuts stay out of the way.
 */
@Composable
fun CommitField(
    state: AppState,
    value: String,
    onCommit: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    suffix: String? = null,
    width: Int? = null,
    isValid: (String) -> Boolean = { true },
    singleLine: Boolean = true,
    placeholder: String? = null,
    commitOnType: Boolean = false,
) {
    var text by remember(value) { mutableStateOf(value) }
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val ok = isValid(text)
    LaunchedEffect(focused) { state.textEditing = focused }
    Column(modifier.let { if (width != null) it.width(width.dp) else it }) {
        if (label != null) Text(label, color = Muted, fontSize = 11.sp, modifier = Modifier.padding(bottom = 2.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(Bg)
                .border(1.dp, if (!ok) Red else if (focused) Accent else Line, RoundedCornerShape(6.dp))
                .heightIn(min = 32.dp).padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = text, onValueChange = { text = it; if (commitOnType) onCommit(it) }, singleLine = singleLine,
                decorationBox = { inner ->
                    Box { if (text.isEmpty() && placeholder != null) Text(placeholder, color = Muted, fontSize = 13.sp); inner() }
                },
                textStyle = TextStyle(color = Color.White, fontSize = 13.sp), cursorBrush = SolidColor(Accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (ok) onCommit(text); focus.clearFocus() }),
                modifier = Modifier.weight(1f)
                    .onFocusChanged {
                        if (focused && !it.isFocused && text != value) { if (isValid(text)) onCommit(text) else text = value }
                        focused = it.isFocused
                    }
                    .onKeyEvent { e ->
                        when {
                            singleLine && e.key == Key.Enter -> { if (isValid(text)) onCommit(text); focus.clearFocus(); true }
                            e.key == Key.Escape -> { text = value; focus.clearFocus(); true }
                            else -> false
                        }
                    },
            )
            if (suffix != null) Text(suffix, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp))
        }
    }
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

/** "1:23.4" style clock used in the editor (always minutes). */
fun clock(s: Double): String {
    val neg = s < 0; val a = kotlin.math.abs(s)
    val m = (a / 60).toInt(); val sec = a - m * 60
    return (if (neg) "-" else "") + "%d:%04.1f".format(m, sec)
}

/** drawText that quietly skips text whose top-left is off the canvas (drawText throws there). */
fun androidx.compose.ui.graphics.drawscope.DrawScope.textAt(
    m: androidx.compose.ui.text.TextMeasurer, text: String, at: androidx.compose.ui.geometry.Offset, style: TextStyle,
) {
    if (at.x >= size.width - 2 || at.y >= size.height - 2) return
    drawText(m, text, at, style, softWrap = false, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Clip)
}
