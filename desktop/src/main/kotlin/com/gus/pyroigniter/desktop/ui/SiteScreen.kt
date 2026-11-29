package com.gus.pyroigniter.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.desktop.AppState
import com.gus.pyroigniter.show.Pos
import com.gus.pyroigniter.show.Show
import com.gus.pyroigniter.show.SiteLayout
import kotlin.math.max
import kotlin.math.min

private const val OP = "op"
private fun boxKey(b: Int) = "box:$b"
private fun boxOf(key: String) = key.removePrefix("box:").toIntOrNull()?.takeIf { key.startsWith("box:") }

private fun posOf(l: SiteLayout, key: String): Pos? = when {
    key == OP -> l.operator
    boxOf(key) != null -> l.boxes[boxOf(key)]
    else -> l.effects[key]
}

private fun withPos(l: SiteLayout, key: String, p: Pos?): SiteLayout = when {
    key == OP -> l.copy(operator = p)
    boxOf(key) != null -> l.copy(boxes = if (p == null) l.boxes - boxOf(key)!! else l.boxes + (boxOf(key)!! to p))
    else -> l.copy(effects = if (p == null) l.effects - key else l.effects + (key to p))
}

private fun label(show: Show, key: String): String = when {
    key == OP -> "You (firing position)"
    boxOf(key) != null -> "Box ${boxOf(key)}"
    else -> show.effects.find { it.id == key }?.let { e ->
        "${e.name} · " + (if (show.rig.boxes > 1) "B${e.box}·" else "CH ") + e.channel
    } ?: "?"
}

@Composable
fun SiteScreen(state: AppState) {
    val show = state.openShow ?: return
    val lay = show.layout
    var placing by remember { mutableStateOf<String?>(null) }

    Row(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxHeight().padding(16.dp)) {
            SiteMap(state, interactive = true, placing = placing, onPlaced = { placing = null }, modifier = Modifier.fillMaxSize())
        }
        Column(Modifier.width(320.dp).fillMaxHeight().background(CardBg).verticalScroll(rememberScrollState()).padding(12.dp),
               verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionTitle("Site")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CommitField(state, fmtNum(lay.widthM), { v -> v.toDoubleOrNull()?.let { w -> state.edit { it.copy(layout = it.layout.copy(widthM = w.coerceIn(5.0, 1000.0))) } } },
                            label = "Width", suffix = "m", modifier = Modifier.weight(1f), isValid = { (it.toDoubleOrNull() ?: 0.0) >= 5 })
                CommitField(state, fmtNum(lay.depthM), { v -> v.toDoubleOrNull()?.let { d -> state.edit { it.copy(layout = it.layout.copy(depthM = d.coerceIn(5.0, 1000.0))) } } },
                            label = "Depth", suffix = "m", modifier = Modifier.weight(1f), isValid = { (it.toDoubleOrNull() ?: 0.0) >= 5 })
            }
            CommitField(state, fmtNum(lay.minAudienceM), { v -> v.toDoubleOrNull()?.let { d -> state.edit { it.copy(layout = it.layout.copy(minAudienceM = d)) } } },
                        label = "Keep-clear distance from the audience", suffix = "m", isValid = { (it.toDoubleOrNull() ?: -1.0) >= 0 })
            Text("Set this from your products' labels and local rules. The audience is along the bottom edge.", color = Muted, fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { state.edit { it.copy(layout = it.layout.autoPlace(it)) } }, modifier = Modifier.weight(1f)) { Text("Auto-place") }
                OutlinedButton(onClick = { state.edit { it.copy(layout = SiteLayout(lay.widthM, lay.depthM, lay.minAudienceM)) }; state.layoutSelection = null },
                               modifier = Modifier.weight(1f)) { Text("Clear map") }
            }

            HorizontalDivider(color = Line)
            val sel = state.layoutSelection
            if (sel != null && posOf(lay, sel) != null) {
                val p = posOf(lay, sel)!!
                SectionTitle(label(show, sel))
                Text("Position %.1f m across, %.1f m from the back".format(p.x, p.y), color = Muted, fontSize = 12.sp)
                val d = lay.audienceDistance(p)
                Text("%.1f m from the audience".format(d), color = if (sel != OP && d < lay.minAudienceM) Red else Color.White, fontSize = 13.sp)
                if (sel == OP) {
                    show.effects.mapNotNull { e -> lay.effects[e.id]?.let { e to it.dist(p) } }.minByOrNull { it.second }?.let { (e, m) ->
                        Text("Nearest effect: ${e.name}, %.1f m".format(m), color = Color.White, fontSize = 13.sp)
                    }
                }
                show.effects.find { it.id == sel }?.let { e ->
                    lay.leadMetres(e)?.let { Text("Lead from box ${e.box}: ≈ %.0f m (+25 %% slack)".format(it), color = Color.White, fontSize = 13.sp) }
                        ?: Text("Put box ${e.box} on the map to get its lead length.", color = Muted, fontSize = 12.sp)
                }
                boxOf(sel)?.let { b ->
                    val leads = show.effects.filter { it.box == b }.mapNotNull { lay.leadMetres(it) }
                    if (leads.isNotEmpty()) Text("${leads.size} leads, ≈ %.0f m of wire".format(leads.sum()), color = Color.White, fontSize = 13.sp)
                }
                OutlinedButton(onClick = { state.edit { it.copy(layout = withPos(it.layout, sel, null)) }; state.layoutSelection = null },
                               modifier = Modifier.fillMaxWidth()) { Text("Take off map") }
            } else Text("Click anything on the map to see its distances. Drag to move it (0.5 m grid).", color = Muted, fontSize = 12.sp)

            HorizontalDivider(color = Line)
            val tray = buildList {
                if (lay.operator == null) add(OP)
                (1..show.rig.boxes).filter { it !in lay.boxes }.forEach { add(boxKey(it)) }
                show.effects.sortedBy { it.effectTimeS }.filter { it.id !in lay.effects }.forEach { add(it.id) }
            }
            SectionTitle("Not on the map (${tray.size})")
            if (tray.isEmpty()) Text("Everything is placed.", color = Muted, fontSize = 12.sp)
            else Text("Click one, then click the map to put it there.", color = Muted, fontSize = 11.sp)
            tray.forEach { k ->
                val on = placing == k
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(if (on) Accent.copy(alpha = 0.2f) else CardBg2)
                        .border(1.dp, if (on) Accent else Color.Transparent, RoundedCornerShape(6.dp))
                        .clickable { placing = if (on) null else k }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    val c = when { k == OP -> Accent; boxOf(k) != null -> Color.White; else -> show.effects.find { it.id == k }?.let { channelColor(it.channel) } ?: Muted }
                    Box(Modifier.size(10.dp).clip(CircleShape).background(c))
                    Text(label(show, k), color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

/** The top-down map. Interactive on the Site tab; a preview on the Plan tab. */
@Composable
fun SiteMap(state: AppState, interactive: Boolean, modifier: Modifier, placing: String? = null, onPlaced: () -> Unit = {}) {
    val show = state.openShow ?: return
    val lay = show.layout
    val measurer = rememberTextMeasurer()
    var drag by remember { mutableStateOf<String?>(null) }
    var moved by remember { mutableStateOf(false) }

    Canvas(modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xFF0E1A12)).let { m ->
        if (!interactive) m else m.pointerInput(placing, show.layout.widthM, show.layout.depthM) {
            awaitPointerEventScope {
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull() ?: continue
                    val l = state.openShow?.layout ?: continue
                    val g = Geo(size.width.toFloat(), size.height.toFloat(), l)
                    when (ev.type) {
                        PointerEventType.Press -> {
                            val m = g.toM(ch.position)
                            if (placing != null) {
                                val p = Pos(SiteLayout.snap(m.x.coerceIn(0.0, l.widthM)), SiteLayout.snap(m.y.coerceIn(0.0, l.depthM)))
                                state.edit { it.copy(layout = withPos(it.layout, placing, p)) }
                                state.layoutSelection = placing; onPlaced()
                            } else {
                                val hit = hitKeys(l).minByOrNull { k -> posOf(l, k)!!.dist(m) }
                                    ?.takeIf { k -> g.toPx(posOf(l, k)!!).minus(ch.position).getDistance() < 14f }
                                state.layoutSelection = hit; drag = hit; moved = false
                            }
                            ch.consume()
                        }
                        PointerEventType.Move -> {
                            val k = drag
                            if (k != null && ev.buttons.isPrimaryPressed) {
                                if (!moved) { moved = true; state.beginGesture() }
                                val m = g.toM(ch.position)
                                val p = Pos(SiteLayout.snap(m.x.coerceIn(0.0, l.widthM)), SiteLayout.snap(m.y.coerceIn(0.0, l.depthM)))
                                if (posOf(l, k) != p) state.edit(recordUndo = false) { it.copy(layout = withPos(it.layout, k, p)) }
                                ch.consume()
                            }
                        }
                        PointerEventType.Release -> drag = null
                    }
                }
            }
        }
    }) {
        val g = Geo(size.width, size.height, lay)
        val origin = g.toPx(Pos(0.0, 0.0)); val far = g.toPx(Pos(lay.widthM, lay.depthM))
        drawRect(Color(0xFF13261A), origin, Size(far.x - origin.x, far.y - origin.y))
        // grid
        val step = if (g.s >= 8) 1.0 else 5.0
        var x = 0.0
        while (x <= lay.widthM + 1e-6) { val a = g.toPx(Pos(x, 0.0)); drawLine(Color(0xFF1E3A27), a, Offset(a.x, far.y), if (x % 5 == 0.0) 1.5f else 0.7f); x += step }
        var y = 0.0
        while (y <= lay.depthM + 1e-6) { val a = g.toPx(Pos(0.0, y)); drawLine(Color(0xFF1E3A27), a, Offset(far.x, a.y), if (y % 5 == 0.0) 1.5f else 0.7f); y += step }
        // keep-clear zone and audience
        val zoneTop = g.toPx(Pos(0.0, max(0.0, lay.depthM - lay.minAudienceM)))
        drawRect(Red.copy(alpha = 0.16f), zoneTop, Size(far.x - origin.x, far.y - zoneTop.y))
        drawLine(Red, zoneTop, Offset(far.x, zoneTop.y), 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f)))
        textAt(measurer, "keep clear ${fmtNum(lay.minAudienceM)} m", Offset(origin.x + 6, zoneTop.y + 4), TextStyle(color = Red, fontSize = 11.sp))
        drawLine(Amber, Offset(origin.x, far.y), Offset(far.x, far.y), 4f)
        textAt(measurer, "AUDIENCE", Offset((origin.x + far.x) / 2 - 30, far.y - 18), TextStyle(color = Amber, fontSize = 11.sp, fontWeight = FontWeight.Bold))
        textAt(measurer, "${fmtNum(lay.widthM)} × ${fmtNum(lay.depthM)} m", Offset(origin.x + 6, origin.y + 4), TextStyle(color = Muted, fontSize = 11.sp))

        // lead wires
        show.effects.forEach { e ->
            val b = lay.boxes[e.box] ?: return@forEach; val p = lay.effects[e.id] ?: return@forEach
            drawLine(channelColor(e.channel).copy(alpha = 0.45f), g.toPx(b), g.toPx(p), 1.2f)
        }
        // effects
        show.effects.forEach { e ->
            val p = lay.effects[e.id] ?: return@forEach
            val c = g.toPx(p)
            val bad = lay.audienceDistance(p) < lay.minAudienceM
            drawCircle(channelColor(e.channel), 9f, c)
            if (bad) drawCircle(Red, 13f, c, style = Stroke(2.5f))
            if (state.layoutSelection == e.id) drawCircle(Color.White, 12f, c, style = Stroke(2f))
            val t = measurer.measure("${e.channel}", TextStyle(color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Bold))
            drawText(t, topLeft = Offset(c.x - t.size.width / 2, c.y - t.size.height / 2))
        }
        // boxes
        lay.boxes.forEach { (b, p) ->
            val c = g.toPx(p)
            drawRect(Color.White, Offset(c.x - 11, c.y - 9), Size(22f, 18f))
            if (state.layoutSelection == boxKey(b)) drawRect(Accent, Offset(c.x - 14, c.y - 12), Size(28f, 24f), style = Stroke(2f))
            val t = measurer.measure("B$b", TextStyle(color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Bold))
            drawText(t, topLeft = Offset(c.x - t.size.width / 2, c.y - t.size.height / 2))
        }
        // operator
        lay.operator?.let { p ->
            val c = g.toPx(p)
            val path = Path().apply { moveTo(c.x, c.y - 11); lineTo(c.x + 10, c.y + 8); lineTo(c.x - 10, c.y + 8); close() }
            drawPath(path, Accent)
            if (state.layoutSelection == OP) drawCircle(Color.White, 15f, c, style = Stroke(2f))
            textAt(measurer, "You", Offset(c.x + 12, c.y - 6), TextStyle(color = Accent, fontSize = 11.sp))
        }
        if (placing != null) textAt(measurer, "Click the map to place: ${label(show, placing)}", Offset(origin.x + 6, origin.y + 20),
                                      TextStyle(color = Accent, fontSize = 12.sp))
    }
}

private fun hitKeys(l: SiteLayout) = buildList {
    if (l.operator != null) add(OP)
    l.boxes.keys.forEach { add(boxKey(it)) }
    addAll(l.effects.keys)
}

/** Metres ↔ pixels, fitting the whole site in the view. */
private class Geo(w: Float, h: Float, l: SiteLayout) {
    val s = min((w - 24) / l.widthM.toFloat(), (h - 24) / l.depthM.toFloat()).coerceAtLeast(0.5f)
    val ox = (w - l.widthM.toFloat() * s) / 2
    val oy = (h - l.depthM.toFloat() * s) / 2
    fun toPx(p: Pos) = Offset(ox + p.x.toFloat() * s, oy + p.y.toFloat() * s)
    fun toM(o: Offset) = Pos(((o.x - ox) / s).toDouble(), ((o.y - oy) / s).toDouble())
}
