package com.gus.pyroigniter.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.gus.pyroigniter.show.Snap
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.show.Plan
import com.gus.pyroigniter.show.Planner
import com.gus.pyroigniter.show.Show
import kotlin.math.max
import kotlin.math.roundToInt

private fun gridStep(total: Double, widthPx: Float, minGapPx: Float): Double =
    listOf(0.5, 1.0, 2.0, 5.0, 10.0, 15.0, 30.0, 60.0, 120.0, 300.0)
        .firstOrNull { it / total * widthPx >= minGapPx } ?: 600.0

private fun fmtAxis(t: Double) =
    if (t >= 60) "%d:%02d".format((t / 60).toInt(), (t % 60).toInt())
    else if (t == Math.floor(t)) "${t.toInt()}s" else "%.1fs".format(t)

/**
 * drawText that can't crash: Compose throws if a label starts at or past the canvas
 * edge (negative layout width), so skip labels with less than [minRoom] px of room
 * and always give the layout an explicit, positive size.
 */
private fun DrawScope.safeText(m: TextMeasurer, text: String, at: Offset, style: TextStyle, minRoom: Float = 12f) {
    val roomW = size.width - at.x
    val roomH = size.height - at.y
    if (at.x < 0f || at.y < 0f || roomW < minRoom || roomH < 6f) return
    drawText(m, text, at, style, overflow = TextOverflow.Clip, maxLines = 1, size = Size(roomW, roomH))
}

private fun DrawScope.grid(m: TextMeasurer, total: Double, x: (Double) -> Float, top: Float, bottom: Float, step: Double) {
    var t = 0.0
    while (t <= total) {
        val gx = x(t)
        drawLine(Color(0xFF2A2F35), Offset(gx, top), Offset(gx, bottom), 1f)
        safeText(m, fmtAxis(t), Offset(gx + 2f, bottom + 2f), TextStyle(color = Muted, fontSize = 9.sp), minRoom = 20f)
        t += step
    }
}

/**
 * Read-only Gantt view: one row per cue (box · channel). Coloured bars = effects,
 * white tick = when the box fires that channel (after the fuse guard), dashed =
 * fuse burning. [playheadS] is on the board clock (T=0 = first cue).
 */
@Composable
fun ShowTimeline(plan: Plan, playheadS: Double? = null, fired: Set<Pair<Int, Int>> = emptySet()) {
    val cues = plan.cues.sortedWith(compareBy({ it.box }, { it.channel }))
    if (cues.isEmpty()) return
    val multiBox = plan.boxesUsed.size > 1 || plan.boxesUsed.firstOrNull() != 1
    val measurer = rememberTextMeasurer()
    val rowDp = 22.dp
    val axisDp = 18.dp
    val total = max(1.0, plan.showLengthS) * 1.03

    Canvas(Modifier.fillMaxWidth().height(rowDp * cues.size + axisDp)) {
        val labelW = (if (multiBox) 40 else 28).dp.toPx()
        val w = size.width - labelW
        val rowH = rowDp.toPx()
        fun x(s: Double) = labelW + (s / total * w).toFloat()
        grid(measurer, total, ::x, 0f, rowH * cues.size, gridStep(total, w, 48.dp.toPx()))

        cues.forEachIndexed { row, cue ->
            val y = row * rowH
            val col = channelColor(cue.channel)
            val done = (cue.box to cue.channel) in fired
            safeText(measurer, if (multiBox) "${cue.box}·${cue.channel}" else "${cue.channel}", Offset(4f, y + rowH * 0.18f),
                     TextStyle(color = if (done) Amber else Color.White, fontSize = 11.sp))
            val fireX = x(cue.actualMs / 1000.0)
            val shift = cue.guardDelayMs / 1000.0
            cue.effects.forEach { pe ->
                val start = pe.effect.effectTimeS + plan.offsetS + shift
                val sx = x(start); val ex = max(sx + 3f, x(start + pe.effect.durationS))
                drawLine(col.copy(alpha = 0.6f), Offset(fireX, y + rowH / 2), Offset(sx, y + rowH / 2), 2f,
                         pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f)))
                drawRoundRect(col.copy(alpha = if (done) 0.45f else 0.9f),
                              Offset(sx, y + rowH * 0.2f), Size(ex - sx, rowH * 0.6f), CornerRadius(4f, 4f))
            }
            if (cue.guardDelayMs > 0) {
                drawLine(Amber, Offset(x(cue.boardMs / 1000.0), y + rowH / 2), Offset(fireX, y + rowH / 2), 3f)
            }
            drawLine(Color.White, Offset(fireX, y + 2f), Offset(fireX, y + rowH - 2f), 3f)
        }

        playheadS?.let { p ->
            if (p >= 0) drawLine(Accent, Offset(x(p), 0f), Offset(x(p), rowH * cues.size), 3f)
        }
    }
}

/** Where the editing timeline sits on screen, so things can be dragged onto it. */
data class TimelineGeometry(
    val canvasLeftInRoot: Float,   // moves as the timeline scrolls sideways
    val visible: Rect,             // on-screen area of the timeline, in root coords
    val minT: Double,
    val pxPerSec: Float,
) {
    fun timeAt(rootX: Float) = minT + (rootX - canvasLeftInRoot) / pxPerSec
}

/**
 * Editing timeline for the show creator. Fills [modifier]; one row per placement on the
 * SHOW clock, with the time ruler pinned along the top. Scrolls both ways when needed.
 *  - tap a bar → [onTapEffect]; tap empty space → [onTapEmpty] (moves the add-cursor)
 *  - long-press a bar and drag sideways → [onMove]; with [snap] on, its start jumps to the
 *    front or back of the nearest other effect (see [Snap])
 *  - [cursorS] = where tap-to-add places things; [dropHintS] = landing spot while
 *    something is dragged in from the effects tray.
 */
@Composable
fun EditableTimeline(
    show: Show,
    pxPerSecDp: Float,
    snap: Boolean,
    cursorS: Double?,
    dropHintS: Double?,
    onTapEffect: (String) -> Unit,
    onTapEmpty: (Double) -> Unit,
    onMove: (String, Double) -> Unit,
    onGeometry: (TimelineGeometry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val effects = show.effects.sortedWith(compareBy({ it.effectTimeS }, { it.box }, { it.channel }))
    val measurer = rememberTextMeasurer()
    val haptic = LocalHapticFeedback.current
    val multiBox = show.rig.boxes > 1
    val rowDp = 40.dp
    val rulerDp = 22.dp
    val lanes = maxOf(1, effects.size)
    val minT = minOf(0.0, effects.minOfOrNull { it.lightTimeS } ?: 0.0)
    val maxT = maxOf(20.0, (effects.maxOfOrNull { it.effectTimeS + it.durationS } ?: 0.0) + 10.0,
                     (cursorS ?: 0.0) + 10.0, (dropHintS ?: 0.0) + 10.0)
    val span = maxT - minT

    var dragId by remember { mutableStateOf<String?>(null) }
    var dragDeltaS by remember { mutableStateOf(0.0) }
    // Gesture handlers outlive recompositions: always use the latest data and callbacks.
    val currentEffects by rememberUpdatedState(effects)
    val snapOn by rememberUpdatedState(snap)
    val tapEffectCb by rememberUpdatedState(onTapEffect)
    val tapEmptyCb by rememberUpdatedState(onTapEmpty)
    val moveCb by rememberUpdatedState(onMove)
    val geoCb by rememberUpdatedState(onGeometry)
    var visible by remember { mutableStateOf(Rect.Zero) }
    val density = LocalDensity.current
    val snapPx = with(density) { 28.dp.toPx() }

    BoxWithConstraints(modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF15191D))
                           .onGloballyPositioned { visible = it.boundsInRoot() }) {
        val canvasW = maxOf(maxWidth, (span * pxPerSecDp).toFloat().dp)
        val canvasH = maxOf(maxHeight, rulerDp + rowDp * lanes + 8.dp)
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
            Canvas(
                Modifier.width(canvasW).height(canvasH)
                    .onGloballyPositioned { c ->
                        geoCb(TimelineGeometry(c.positionInRoot().x, visible, minT, c.size.width / span.toFloat()))
                    }
                    .pointerInput(lanes, canvasW) {
                        detectTapGestures { pos ->
                            val pxPerSec = size.width / span
                            val t = minT + pos.x / pxPerSec
                            val row = ((pos.y - rulerDp.toPx()) / rowDp.toPx()).toInt()
                            val e = if (pos.y >= rulerDp.toPx()) currentEffects.getOrNull(row) else null
                            // a tap on (or right next to) the bar edits it
                            if (e != null && t >= e.lightTimeS - 0.5 && t <= e.effectTimeS + e.durationS + 1.5) tapEffectCb(e.id)
                            else tapEmptyCb(((t * 10).roundToInt() / 10.0).coerceAtLeast(0.0))
                        }
                    }
                    .pointerInput(lanes, canvasW) {
                        val pxPerSec = size.width / span
                        detectDragGesturesAfterLongPress(
                            onDragStart = { pos ->
                                val row = ((pos.y - rulerDp.toPx()) / rowDp.toPx()).toInt()
                                currentEffects.getOrNull(row)?.let {
                                    dragId = it.id; dragDeltaS = 0.0
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                if (dragId != null) dragDeltaS += amount.x / pxPerSec
                            },
                            onDragEnd = {
                                val e = currentEffects.firstOrNull { it.id == dragId }
                                if (e != null) {
                                    val t = Snap.snap(currentEffects, e.effectTimeS + dragDeltaS, e.id, snapPx / pxPerSec, snapOn)
                                    if (t != e.effectTimeS) moveCb(e.id, t)
                                }
                                dragId = null; dragDeltaS = 0.0
                            },
                            onDragCancel = { dragId = null; dragDeltaS = 0.0 },
                        )
                    },
            ) {
                val rowH = rowDp.toPx()
                val top = rulerDp.toPx()
                val w = size.width
                val bottom = top + rowH * lanes
                val pxPerSec = w / span
                fun x(sec: Double) = ((sec - minT) / span * w).toFloat()

                // ruler + grid
                val step = gridStep(span, w, 56.dp.toPx())
                var t = 0.0
                while (t <= maxT) {
                    val gx = x(t)
                    drawLine(Color(0xFF2A2F35), Offset(gx, top), Offset(gx, size.height), 1f)
                    safeText(measurer, fmtAxis(t), Offset(gx + 3f, 3f), TextStyle(color = Muted, fontSize = 10.sp), minRoom = 24f)
                    t += step
                }
                drawLine(Color(0xFF353C44), Offset(0f, top), Offset(w, top), 1f)
                if (minT < 0) drawLine(Color.White.copy(alpha = 0.5f), Offset(x(0.0), top), Offset(x(0.0), bottom), 2f)
                if (effects.isEmpty()) safeText(measurer, "Drag effects up here, or tap a spot and then tap an effect below",
                                                Offset(10f, top + rowH * 0.3f), TextStyle(color = Muted, fontSize = 12.sp))

                val dragged = effects.firstOrNull { it.id == dragId }
                val dragAt = dragged?.let { Snap.snap(effects, it.effectTimeS + dragDeltaS, it.id, snapPx / pxPerSec, snap) }

                effects.forEachIndexed { row, e ->
                    val y = top + row * rowH
                    if (row % 2 == 1) drawRect(Color.White.copy(alpha = 0.025f), Offset(0f, y), Size(w, rowH))
                    val dragging = e.id == dragId
                    val at = if (dragging) dragAt!! else e.effectTimeS
                    val col = channelColor(e.channel)
                    val lx = x(at - e.builtInDelayS); val sx = x(at); val ex = max(sx + 8f, x(at + e.durationS))
                    val barTop = y + rowH * 0.2f; val barH = rowH * 0.6f
                    // the item's own fuse burning, then the effect itself
                    drawLine(col.copy(alpha = 0.7f), Offset(lx, y + rowH / 2), Offset(sx, y + rowH / 2), 2f,
                             pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f)))
                    drawLine(Color.White.copy(alpha = 0.8f), Offset(lx, barTop), Offset(lx, barTop + barH), 2f)
                    drawRoundRect(col.copy(alpha = if (dragging) 1f else 0.9f), Offset(sx, barTop), Size(ex - sx, barH), CornerRadius(6f, 6f))
                    if (dragging) drawRoundRect(Color.White, Offset(sx, barTop), Size(ex - sx, barH),
                                                CornerRadius(6f, 6f), style = Stroke(2.dp.toPx()))

                    // Name: inside the bar if it fits (dark text), otherwise just after it (white text).
                    val tag = if (multiBox) "B${e.box}·${e.channel}" else "ch ${e.channel}"
                    val nameStyle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    val text = buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                            append(if (dragging) "${Planner.formatTime(at)}  ${e.name}" else e.name)
                        }
                        withStyle(SpanStyle(fontSize = 11.sp, fontWeight = FontWeight.Normal)) { append("   $tag") }
                    }
                    val m = measurer.measure(text, nameStyle, maxLines = 1)
                    val inside = ex - sx >= m.size.width + 14f
                    val tx = if (inside) sx + 7f else ex + 6f
                    val room = w - tx - 4f
                    if (room > 24f) drawText(measurer, text, Offset(tx, barTop + (barH - m.size.height) / 2f),
                        nameStyle.copy(color = if (inside) Color(0xFF101214) else Color.White),
                        overflow = TextOverflow.Ellipsis, maxLines = 1, size = Size(room, barH))
                }

                // snap guide while dragging a bar
                if (dragged != null && snap && dragAt != null && Snap.targets(effects, dragged.id).any { kotlin.math.abs(it - dragAt) < 1e-6 }) {
                    drawLine(Amber, Offset(x(dragAt), top), Offset(x(dragAt), bottom), 2f,
                             pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)))
                }
                cursorS?.let { c ->
                    val cx = x(c)
                    drawLine(Accent, Offset(cx, top), Offset(cx, bottom), 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
                    drawCircle(Accent, 5.dp.toPx(), Offset(cx, top))
                }
                dropHintS?.let { d ->
                    val dx = x(d)
                    drawLine(Amber, Offset(dx, top), Offset(dx, bottom), 4f)
                    safeText(measurer, Planner.formatTime(d), Offset(dx + 4f, top + 2f),
                             TextStyle(color = Amber, fontSize = 12.sp, fontWeight = FontWeight.Bold))
                }
            }
        }
    }
}
