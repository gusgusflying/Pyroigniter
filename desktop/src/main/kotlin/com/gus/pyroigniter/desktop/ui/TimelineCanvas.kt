package com.gus.pyroigniter.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.desktop.AppState
import com.gus.pyroigniter.desktop.MusicTrack
import com.gus.pyroigniter.desktop.RowMode
import com.gus.pyroigniter.show.Effect
import com.gus.pyroigniter.show.Show
import com.gus.pyroigniter.show.Snap
import com.gus.pyroigniter.show.VaultItem
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** A vault item being dragged from the Effects list (window coordinates). */
class VaultDrag {
    var item by mutableStateOf<VaultItem?>(null)
    var pos by mutableStateOf(Offset.Zero)
    var timelineBounds: Rect = Rect.Zero
    var dropTime by mutableStateOf<Double?>(null)
    var xToTime: (Float) -> Double = { 0.0 }
}

/** Which row each effect sits on. */
data class Rows(val labels: List<String>, val rowOf: Map<String, Int>)

fun computeRows(show: Show, mode: RowMode): Rows = when (mode) {
    RowMode.PACKED -> {
        // Greedy lanes: each effect takes the first row that's free when it starts.
        val ends = mutableListOf<Double>()
        val rowOf = HashMap<String, Int>()
        show.effects.withIndex().sortedWith(compareBy({ it.value.effectTimeS }, { it.index })).forEach { (_, e) ->
            val r = ends.indexOfFirst { it <= e.effectTimeS + 1e-6 }.let { if (it < 0) { ends += 0.0; ends.lastIndex } else it }
            ends[r] = e.effectTimeS + max(e.durationS, 0.05)
            rowOf[e.id] = r
        }
        Rows(List(ends.size) { "" }, rowOf)
    }
    RowMode.CHANNEL -> {
        val keys = show.effects.map { it.box to it.channel }.distinct().sortedWith(compareBy({ it.first }, { it.second }))
        val idx = keys.withIndex().associate { it.value to it.index }
        Rows(keys.map { (b, c) -> if (show.rig.boxes > 1) "B$b · $c" else "CH $c" },
             show.effects.associate { it.id to idx.getValue(it.box to it.channel) })
    }
}

private sealed class Gesture {
    class Move(val primary: String, val orig: Map<String, Double>, val startX: Float, var started: Boolean = false) : Gesture()
    class Marquee(val start: Offset, var cur: Offset, val base: Set<String>) : Gesture()
    data object Scrub : Gesture()
}

@Composable
fun TimelineCanvas(state: AppState, drag: VaultDrag, modifier: Modifier = Modifier) {
    val show = state.openShow ?: return
    val plan = state.plan
    val music = state.music
    val musicOffset = state.openExtras.musicOffsetS
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(cacheSize = 512)
    val focus = LocalFocusManager.current

    val gutter = with(density) { 64.dp.toPx() }
    val rulerH = with(density) { 26.dp.toPx() }
    val waveH = if (music != null) with(density) { 46.dp.toPx() } else 0f
    val rowH = with(density) { 30.dp.toPx() }
    val barH = with(density) { 22.dp.toPx() }
    val top = rulerH + waveH

    val rows = remember(show, state.rowMode) { computeRows(show, state.rowMode) }
    val guard = remember(plan) { plan?.cues?.filter { it.guardDelayMs > 0 }?.associate { (it.box to it.channel) to it.guardDelayMs } ?: emptyMap() }

    var scrollY by remember { mutableStateOf(0f) }
    var viewSize by remember { mutableStateOf(Size.Zero) }
    var gesture by remember { mutableStateOf<Gesture?>(null) }
    var snapLine by remember { mutableStateOf<Double?>(null) }
    var menu by remember { mutableStateOf<Pair<Offset, String?>?>(null) }

    fun tx(t: Double) = gutter + ((t - state.scrollS) * state.pxPerS).toFloat()
    fun xt(x: Float) = state.scrollS + (x - gutter) / state.pxPerS
    fun rowY(r: Int) = top + r * rowH - scrollY
    fun barRect(e: Effect, r: Int): Rect {
        val x0 = tx(e.effectTimeS)
        val x1 = max(tx(e.effectTimeS + e.durationS), x0 + 6f)
        val y = rowY(r) + (rowH - barH) / 2
        return Rect(x0, y, x1, y + barH)
    }
    fun hit(p: Offset): Effect? {
        if (p.y < top || p.x < gutter) return null
        val s = state.openShow ?: return null
        return s.effects.lastOrNull { e -> rows.rowOf[e.id]?.let { barRect(e, it).inflate(2f).contains(p) } == true }
    }
    fun maxScrollY() = max(0f, top + (rows.labels.size + 1) * rowH - viewSize.height)
    fun snapThresholdS() = (14f / state.pxPerS).toDouble()

    // Keep the playhead in view during playback.
    if (state.playing && viewSize.width > 0) {
        val x = tx(state.cursorS)
        if (x > viewSize.width - 40 || x < gutter) state.scrollS = state.cursorS - (viewSize.width - gutter) * 0.2 / state.pxPerS
    }

    // Tell the vault drag where we are, so drops land on the right time.
    drag.xToTime = { x -> xt(x) }
    val dragging = drag.item
    val dropT = drag.dropTime

    Box(modifier.background(Bg).onGloballyPositioned { drag.timelineBounds = it.boundsInWindow() }) {
        Canvas(
            Modifier.fillMaxSize()
                .pointerInput(rows, top) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull() ?: continue
                            val p = ch.position
                            val mods = ev.keyboardModifiers
                            val ctrl = mods.isCtrlPressed || mods.isMetaPressed
                            when (ev.type) {
                                PointerEventType.Scroll -> {
                                    val d = ch.scrollDelta
                                    if (ctrl) {
                                        val t = xt(p.x)
                                        state.pxPerS = (state.pxPerS * if (d.y > 0) 1f / 1.15f else 1.15f).coerceIn(1.5f, 500f)
                                        state.scrollS = max(-1.0, t - (p.x - gutter) / state.pxPerS)
                                    } else if (d.x != 0f || mods.isShiftPressed || maxScrollY() == 0f) {
                                        val amt = if (d.x != 0f) d.x else d.y
                                        state.scrollS = max(-1.0, state.scrollS + amt * 60 / state.pxPerS)
                                    } else {
                                        scrollY = (scrollY + d.y * 40).coerceIn(0f, maxScrollY())
                                    }
                                    ch.consume()
                                }
                                PointerEventType.Press -> {
                                    focus.clearFocus()
                                    val e = hit(p)
                                    if (ev.buttons.isSecondaryPressed) {
                                        if (e != null && e.id !in state.selection) state.selection = setOf(e.id)
                                        menu = p to e?.id
                                    } else if (p.y < rulerH) {
                                        gesture = Gesture.Scrub
                                        state.cursorS = max(0.0, xt(p.x)); if (state.playing) state.stopPlayback()
                                    } else if (e != null) {
                                        if (ctrl || mods.isShiftPressed) {
                                            state.selection = if (e.id in state.selection) state.selection - e.id else state.selection + e.id
                                        } else if (e.id !in state.selection) state.selection = setOf(e.id)
                                        if (e.id in state.selection) {
                                            val s = state.openShow!!
                                            gesture = Gesture.Move(e.id, s.effects.filter { it.id in state.selection }.associate { it.id to it.effectTimeS }, p.x)
                                        }
                                    } else {
                                        gesture = Gesture.Marquee(p, p, if (ctrl || mods.isShiftPressed) state.selection else emptySet())
                                    }
                                    ch.consume()
                                }
                                PointerEventType.Move -> {
                                    val g = gesture
                                    if (g != null && ev.buttons.isPrimaryPressed) {
                                        when (g) {
                                            is Gesture.Scrub -> state.cursorS = max(0.0, xt(p.x))
                                            is Gesture.Move -> {
                                                if (!g.started && abs(p.x - g.startX) > 3f) { g.started = true; state.beginGesture() }
                                                if (g.started) {
                                                    val s = state.openShow!!
                                                    val orig = g.orig.getValue(g.primary)
                                                    val raw = orig + (p.x - g.startX) / state.pxPerS
                                                    val others = s.effects.filter { it.id !in g.orig }
                                                    val snapped = Snap.snap(others, raw, null, snapThresholdS(), state.snapOn)
                                                    snapLine = if (state.snapOn && Snap.targets(others, null).any { abs(it - snapped) < 1e-6 }) snapped else null
                                                    val delta = max(snapped - orig, -g.orig.values.min())
                                                    state.edit(recordUndo = false) { sh ->
                                                        sh.copy(effects = sh.effects.map { ef ->
                                                            g.orig[ef.id]?.let { o -> ef.copy(effectTimeS = AppState.round3(o + delta)) } ?: ef
                                                        })
                                                    }
                                                }
                                            }
                                            is Gesture.Marquee -> {
                                                g.cur = p
                                                val r = Rect(min(g.start.x, p.x), min(g.start.y, p.y), max(g.start.x, p.x), max(g.start.y, p.y))
                                                val s = state.openShow!!
                                                state.selection = g.base + s.effects.filter { e -> rows.rowOf[e.id]?.let { barRect(e, it).overlaps(r) } == true }.map { it.id }
                                                gesture = Gesture.Marquee(g.start, p, g.base)   // redraw the rectangle
                                            }
                                        }
                                        ch.consume()
                                    }
                                }
                                PointerEventType.Release -> {
                                    val g = gesture
                                    if (g is Gesture.Marquee && abs(g.cur.x - g.start.x) < 3 && abs(g.cur.y - g.start.y) < 3) {
                                        // A plain click on empty space: move the cursor there.
                                        state.cursorS = max(0.0, Snap.snap(emptyList(), xt(p.x), null, 0.0, false))
                                        if (g.base.isEmpty()) state.selection = emptySet()
                                    }
                                    gesture = null; snapLine = null
                                }
                            }
                        }
                    }
                },
        ) {
            viewSize = size
            state.timelineWidthPx = size.width
            val w = size.width; val h = size.height
            val t0 = xt(gutter); val t1 = xt(w)

            // rows
            clipRect(0f, top, w, h) {
                for (r in rows.labels.indices) {
                    val y = rowY(r)
                    if (y > h || y + rowH < top) continue
                    if (r % 2 == 1) drawRect(Color(0xFF14171A), Offset(0f, y), Size(w, rowH))
                }
            }

            // grid + ruler
            val step = listOf(0.1, 0.5, 1.0, 2.0, 5.0, 10.0, 15.0, 30.0, 60.0, 120.0, 300.0).first { it * state.pxPerS >= 70 }
            val minor = step / 5
            drawRect(CardBg, Offset.Zero, Size(w, rulerH))
            var t = floor(t0 / minor) * minor
            while (t <= t1) {
                val x = tx(t)
                if (x >= gutter) {
                    val major = abs(t / step - Math.round(t / step)) < 1e-6
                    if (major) {
                        drawLine(Line, Offset(x, rulerH), Offset(x, h), 1f)
                        drawLine(Muted, Offset(x, rulerH - 8), Offset(x, rulerH), 1f)
                        textAt(measurer, clock(t).removeSuffix(".0").let { if (step < 1) clock(t) else it }, Offset(x + 3, 3f),
                                 TextStyle(color = Muted, fontSize = 10.sp))
                    } else drawLine(Line, Offset(x, rulerH - 4), Offset(x, rulerH), 1f)
                }
                t += minor
            }
            drawLine(Line, Offset(0f, rulerH), Offset(w, rulerH), 1f)
            // show time 0
            if (tx(0.0) >= gutter) drawLine(Muted, Offset(tx(0.0), rulerH), Offset(tx(0.0), h), 1.5f)

            // music waveform
            if (music != null) drawWave(music, musicOffset, rulerH, waveH, gutter, w, ::xt, ::tx)

            // bars
            clipRect(gutter, top, w, h) {
                val s = state.openShow ?: return@clipRect
                // left edges of the bars on each row, so labels never run over the next bar
                val starts = s.effects.groupBy { rows.rowOf[it.id] ?: -1 }.mapValues { (_, l) -> l.map { tx(it.effectTimeS) }.sorted() }
                s.effects.forEach { e ->
                    val r = rows.rowOf[e.id] ?: return@forEach
                    val rect = barRect(e, r)
                    if (rect.right < gutter || rect.left > w || rect.bottom < top || rect.top > h) return@forEach
                    val color = channelColor(e.channel)
                    val sel = e.id in state.selection
                    val active = state.playing && state.cursorS >= e.effectTimeS && state.cursorS <= e.effectTimeS + e.durationS
                    // the item's own fuse burning (light → effect)
                    if (e.builtInDelayS > 0) {
                        val lx = tx(e.lightTimeS); val my = rect.center.y
                        drawLine(Muted, Offset(lx, my), Offset(rect.left, my), 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 3f)))
                        drawCircle(Amber, 3f, Offset(lx, my))
                    }
                    drawRoundRect(color.copy(alpha = if (active) 1f else 0.82f), rect.topLeft, rect.size, CornerRadius(5f))
                    if (sel) drawRoundRect(Color.White, rect.topLeft, rect.size, CornerRadius(5f), style = Stroke(2.5f))
                    if (guard.containsKey(e.box to e.channel))
                        drawLine(Amber, Offset(rect.left, rect.bottom + 2), Offset(rect.right, rect.bottom + 2), 3f)
                    val label = measurer.measure(e.name, TextStyle(color = Color.Black, fontSize = 12.sp), maxLines = 1,
                                                 overflow = TextOverflow.Clip)
                    val ly = rect.center.y - label.size.height / 2
                    val nextLeft = starts[r]?.firstOrNull { it > rect.left + 0.5f } ?: Float.MAX_VALUE
                    when {
                        label.size.width + 10 < rect.width -> drawText(label, topLeft = Offset(rect.left + 5, ly))
                        label.size.width + 10 < nextLeft - rect.right -> textAt(measurer, e.name, Offset(rect.right + 4, ly),
                                                                                 TextStyle(color = Color.White, fontSize = 12.sp))
                        rect.width > 26 -> clipRect(rect.left, rect.top, rect.right - 3, rect.bottom) {
                            drawText(label, topLeft = Offset(rect.left + 5, ly))
                        }
                    }
                }
            }

            // gutter (row labels)
            drawRect(CardBg, Offset(0f, top), Size(gutter, h - top))
            drawRect(CardBg, Offset(0f, 0f), Size(gutter, top))
            if (music != null) textAt(measurer, "Music", Offset(8f, rulerH + waveH / 2 - 8), TextStyle(color = Muted, fontSize = 11.sp))
            clipRect(0f, top, gutter, h) {
                rows.labels.forEachIndexed { r, l ->
                    if (l.isEmpty()) return@forEachIndexed
                    val y = rowY(r)
                    val ch = l.substringAfterLast(" ").toIntOrNull() ?: 1
                    drawCircle(channelColor(ch), 4f, Offset(10f, y + rowH / 2))
                    textAt(measurer, l, Offset(18f, y + rowH / 2 - 8), TextStyle(color = Color.White, fontSize = 11.sp))
                }
            }
            drawLine(Line, Offset(gutter, 0f), Offset(gutter, h), 1f)

            // snap guide while dragging a bar
            snapLine?.let { st ->
                val x = tx(st)
                drawLine(Amber, Offset(x, rulerH), Offset(x, h), 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 5f)))
            }

            // drop preview while dragging a product in from the Effects list
            if (dragging != null && dropT != null) {
                val x = tx(dropT)
                drawLine(Amber, Offset(x, rulerH), Offset(x, h), 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 5f)))
                val y = rowY(rows.labels.size) + (rowH - barH) / 2
                drawRoundRect(Amber.copy(alpha = 0.35f), Offset(x, y), Size(max(6f, (dragging.durationS * state.pxPerS).toFloat()), barH), CornerRadius(5f))
                textAt(measurer, "${dragging.name} @ ${clock(dropT)}", Offset(x + 5, y + 3), TextStyle(color = Color.White, fontSize = 12.sp))
            }

            // marquee
            (gesture as? Gesture.Marquee)?.let { g ->
                val r = Rect(min(g.start.x, g.cur.x), min(g.start.y, g.cur.y), max(g.start.x, g.cur.x), max(g.start.y, g.cur.y))
                if (r.width > 3 || r.height > 3) {
                    drawRect(Accent.copy(alpha = 0.12f), r.topLeft, r.size)
                    drawRect(Accent, r.topLeft, r.size, style = Stroke(1f))
                }
            }

            // cursor / playhead
            val cx = tx(state.cursorS)
            if (cx >= gutter) {
                val c = if (state.playing) Color.White else Accent
                drawLine(c, Offset(cx, 0f), Offset(cx, h), 2f)
                drawCircle(c, 5f, Offset(cx, rulerH - 5))
            }

            if (s0Empty(state)) drawText(measurer,
                "Drag products from Effects onto the timeline, or pick one and press +.\n" +
                "Click the ruler to move the cursor · Space plays · Ctrl+scroll zooms.",
                Offset(gutter + 24, top + 24), TextStyle(color = Muted, fontSize = 13.sp))
        }

        // right-click menu
        menu?.let { (p, id) ->
            Box(Modifier.offset(with(density) { p.x.toDp() }, with(density) { p.y.toDp() }).size(1.dp)) {
                DropdownMenu(expanded = true, onDismissRequest = { menu = null }) {
                    if (id != null) {
                        val n = state.selection.size
                        if (n == 1) {
                            DropdownMenuItem(text = { Text("Go off with previous") }, onClick = { state.withPrevious(id); menu = null })
                            DropdownMenuItem(text = { Text("Start after previous ends") }, onClick = { state.afterPreviousEnds(id); menu = null })
                        } else DropdownMenuItem(text = { Text("Line up starts ($n)") }, onClick = { state.alignSelectedStarts(); menu = null })
                        DropdownMenuItem(text = { Text("Duplicate after   Ctrl+D") }, onClick = { state.duplicateSelected(); menu = null })
                        DropdownMenuItem(text = { Text("Copy   Ctrl+C") }, onClick = { state.copySelected(); menu = null })
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text(if (n > 1) "Delete $n" else "Delete", color = Red) }, onClick = { state.deleteSelected(); menu = null })
                    } else {
                        DropdownMenuItem(text = { Text("Move cursor here") }, onClick = { state.cursorS = max(0.0, xt(p.x)); menu = null })
                        DropdownMenuItem(text = { Text("Paste here   Ctrl+V") }, onClick = { state.cursorS = max(0.0, xt(p.x)); state.paste(); menu = null })
                        DropdownMenuItem(text = { Text("Place picked product here") }, onClick = {
                            state.cursorS = max(0.0, xt(p.x)); state.placeSelectedVaultItemAtCursor(); menu = null })
                    }
                }
            }
        }
    }
}

private fun s0Empty(state: AppState) = state.openShow?.effects?.isEmpty() == true

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawWave(
    music: MusicTrack, offsetS: Double, y0: Float, hgt: Float, gutter: Float, w: Float,
    xt: (Float) -> Double, tx: (Double) -> Float,
) {
    drawRect(Color(0xFF0C1A22), Offset(gutter, y0), Size(w - gutter, hgt))
    val mid = y0 + hgt / 2
    val peaks = music.peaks
    var x = max(gutter, tx(offsetS))
    val xEnd = min(w, tx(offsetS + music.durationS))
    while (x < xEnd) {
        val a = ((xt(x) - offsetS) * MusicTrack.PEAK_RATE).toInt().coerceAtLeast(0)
        val b = ceil((xt(x + 2) - offsetS) * MusicTrack.PEAK_RATE).toInt().coerceAtMost(peaks.size)
        var p = 0f
        for (i in a until max(a + 1, b)) if (i < peaks.size) p = max(p, peaks[i])
        val half = p * (hgt / 2 - 3)
        drawLine(Accent.copy(alpha = 0.7f), Offset(x, mid - half), Offset(x, mid + half), 2f)
        x += 2f
    }
    drawLine(Line, Offset(gutter, y0 + hgt), Offset(w, y0 + hgt), 1f)
}
