package com.gus.pyroigniter.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.IgniterViewModel
import com.gus.pyroigniter.show.Effect
import com.gus.pyroigniter.show.Planner
import com.gus.pyroigniter.show.Pos
import com.gus.pyroigniter.show.Show
import com.gus.pyroigniter.show.SiteLayout
import kotlin.math.hypot

// Keys for things on the map: "op", "box:N", "fx:<effect id>"
private const val OP = "op"
private fun boxKey(n: Int) = "box:$n"
private fun fxKey(id: String) = "fx:$id"

private fun SiteLayout.posOf(key: String): Pos? = when {
    key == OP -> operator
    key.startsWith("box:") -> boxes[key.removePrefix("box:").toInt()]
    key.startsWith("fx:") -> effects[key.removePrefix("fx:")]
    else -> null
}

private fun SiteLayout.with(key: String, p: Pos?): SiteLayout = when {
    key == OP -> copy(operator = p)
    key.startsWith("box:") -> key.removePrefix("box:").toInt().let { n -> copy(boxes = if (p == null) boxes - n else boxes + (n to p)) }
    else -> key.removePrefix("fx:").let { id -> copy(effects = if (p == null) effects - id else effects + (id to p)) }
}

private fun SiteLayout.allKeys(show: Show) =
    listOfNotNull(operator?.let { OP }) + boxes.keys.map(::boxKey) + show.effects.filter { it.id in effects }.map { fxKey(it.id) }

/** Draws the site map into a box of [w]×[h] px starting at [origin]. Shared by the preview and the designer. */
private fun DrawScope.drawSite(
    m: TextMeasurer, show: Show, lay: SiteLayout, origin: Offset, scale: Float, selected: String?, labels: Boolean,
) {
    val w = (lay.widthM * scale).toFloat(); val h = (lay.depthM * scale).toFloat()
    fun at(p: Pos) = Offset(origin.x + (p.x * scale).toFloat(), origin.y + (p.y * scale).toFloat())

    drawRect(Color(0xFF16231B), origin, Size(w, h))
    // grid: 1 m faint, 5 m stronger
    var gx = 0.0
    while (gx <= lay.widthM + 1e-6) {
        val x = origin.x + (gx * scale).toFloat()
        drawLine(Color.White.copy(alpha = if (gx % 5.0 == 0.0) 0.13f else 0.04f), Offset(x, origin.y), Offset(x, origin.y + h), 1f)
        gx += 1.0
    }
    var gy = 0.0
    while (gy <= lay.depthM + 1e-6) {
        val y = origin.y + (gy * scale).toFloat()
        drawLine(Color.White.copy(alpha = if (gy % 5.0 == 0.0) 0.13f else 0.04f), Offset(origin.x, y), Offset(origin.x + w, y), 1f)
        gy += 1.0
    }
    // audience edge + keep-clear zone
    val zoneY = origin.y + ((lay.depthM - lay.minAudienceM).coerceAtLeast(0.0) * scale).toFloat()
    drawRect(Red.copy(alpha = 0.13f), Offset(origin.x, zoneY), Size(w, origin.y + h - zoneY))
    drawLine(Red, Offset(origin.x, zoneY), Offset(origin.x + w, zoneY), 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
    drawLine(Red, Offset(origin.x, origin.y + h), Offset(origin.x + w, origin.y + h), 5f)
    if (labels) {
        label(m, "AUDIENCE ↓", Offset(origin.x + 6f, origin.y + h - 18f), Red, 11)
        label(m, "${fmtNum(lay.minAudienceM)} m keep-clear", Offset(origin.x + 6f, zoneY + 3f), Red.copy(alpha = 0.9f), 10)
        label(m, "${fmtNum(lay.widthM)} × ${fmtNum(lay.depthM)} m · grid 1 m", Offset(origin.x + 6f, origin.y + 4f), Muted, 10)
    }

    // lead wires: box → each of its placed effects
    show.effects.forEach { e ->
        val b = lay.boxes[e.box]; val p = lay.effects[e.id]
        if (b != null && p != null) drawLine(channelColor(e.channel).copy(alpha = 0.35f), at(b), at(p), 1.5f)
    }
    // effects
    val r = 8.dp.toPx()
    show.effects.forEach { e ->
        val p = lay.effects[e.id] ?: return@forEach
        val c = at(p)
        val tooClose = lay.audienceDistance(p) < lay.minAudienceM
        drawCircle(channelColor(e.channel), r, c)
        if (tooClose) drawCircle(Red, r + 3f, c, style = Stroke(3f))
        if (fxKey(e.id) == selected) drawCircle(Color.White, r + 6f, c, style = Stroke(2.5f))
        if (labels) label(m, e.name, Offset(c.x - 30f, c.y + r + 2f), Color.White, 10, maxW = 120f)
    }
    // boxes
    val bs = 11.dp.toPx()
    lay.boxes.forEach { (n, p) ->
        val c = at(p)
        drawRect(Accent, Offset(c.x - bs, c.y - bs), Size(bs * 2, bs * 2))
        if (boxKey(n) == selected) drawRect(Color.White, Offset(c.x - bs - 4f, c.y - bs - 4f), Size(bs * 2 + 8f, bs * 2 + 8f), style = Stroke(2.5f))
        label(m, "B$n", Offset(c.x - bs + 3f, c.y - 8f), Color.Black, 12, bold = true)
    }
    // operator
    lay.operator?.let { p ->
        val c = at(p)
        drawCircle(Color.White, 11.dp.toPx(), c)
        if (selected == OP) drawCircle(Amber, 15.dp.toPx(), c, style = Stroke(2.5f))
        label(m, "YOU", Offset(c.x - 13f, c.y - 8f), Color.Black, 10, bold = true)
    }
}

private fun DrawScope.label(m: TextMeasurer, t: String, at: Offset, c: Color, sp: Int, bold: Boolean = false, maxW: Float = 400f) {
    val room = minOf(maxW, size.width - at.x - 2f)
    if (at.x < 0 || at.y < 0 || room < 16f || size.height - at.y < 10f) return
    drawText(m, t, at, TextStyle(color = c, fontSize = sp.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal),
             overflow = TextOverflow.Ellipsis, maxLines = 1, size = Size(room, size.height - at.y))
}

/** Small read-only map for the Plan tab. */
@Composable
fun LayoutPreview(show: Show, modifier: Modifier = Modifier) {
    val m = rememberTextMeasurer()
    val lay = show.layout
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val hDp = maxWidth * (lay.depthM / lay.widthM).toFloat().coerceIn(0.3f, 1.2f)
        Canvas(Modifier.fillMaxWidth().height(hDp)) {
            val scale = minOf(size.width / lay.widthM, size.height / lay.depthM).toFloat()
            drawSite(m, show, lay, Offset.Zero, scale, null, labels = false)
        }
    }
}

/** Full-screen 2D site designer. */
@Composable
fun LayoutDesigner(show: Show, vm: IgniterViewModel, onClose: () -> Unit) {
    val m = rememberTextMeasurer()
    var lay by remember(show.id) { mutableStateOf(show.layout.cleaned(show)) }
    var selected by remember { mutableStateOf<String?>(null) }
    var placing by remember { mutableStateOf<String?>(null) }
    var sizing by remember { mutableStateOf(false) }
    val showNow by rememberUpdatedState(show)
    val layNow by rememberUpdatedState(lay)
    val placingNow by rememberUpdatedState(placing)

    fun commit(l: SiteLayout) { lay = l; vm.saveShow(showNow.copy(layout = l)) }

    val unplaced = buildList {
        if (lay.operator == null) add(OP to "You (firing spot)")
        (1..show.rig.boxes).filter { it !in lay.boxes }.forEach { add(boxKey(it) to "Box $it") }
        show.effects.sortedBy { it.effectTimeS }.filter { it.id !in lay.effects }
            .forEach { add(fxKey(it.id) to "${it.name} @ ${Planner.formatTime(it.effectTimeS)}") }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIconButton(AppIcons.Back, "Back to plan") { onClose() }
            Text("Site layout", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { commit(lay.autoPlace(show)) }, enabled = unplaced.isNotEmpty()) { Text("Auto-place") }
            TextButton(onClick = { sizing = true }) { Text("Size") }
        }
        // summary
        val placed = show.effects.filter { it.id in lay.effects }
        val closest = placed.minOfOrNull { lay.audienceDistance(lay.effects.getValue(it.id)) }
        val lead = show.effects.mapNotNull { lay.leadMetres(it) }.sum()
        Text("${placed.size}/${show.effects.size} effects placed" +
             (closest?.let { " · closest to audience %.0f m".format(it) } ?: "") +
             (if (lead > 0) " · lead wire ≈ %.0f m".format(lead) else ""),
             color = if (closest != null && closest < lay.minAudienceM) Red else Muted, fontSize = 12.sp)

        // the map
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            Canvas(
                Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures { pos ->
                            val l = layNow
                            val scale = minOf(size.width / l.widthM, size.height / l.depthM)
                            val origin = Offset(((size.width - l.widthM * scale) / 2).toFloat(), 0f)
                            val p = Pos(((pos.x - origin.x) / scale).coerceIn(0.0, l.widthM),
                                        ((pos.y - origin.y) / scale).coerceIn(0.0, l.depthM))
                            val pk = placingNow
                            if (pk != null) {
                                commit(l.with(pk, Pos(SiteLayout.snap(p.x), SiteLayout.snap(p.y))))
                                placing = null; selected = pk
                            } else {
                                selected = l.allKeys(showNow).minByOrNull { k -> l.posOf(k)!!.dist(p) }
                                    ?.takeIf { k -> l.posOf(k)!!.dist(p) * scale < 28.dp.toPx() }
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        var dragKey: String? = null
                        detectDragGestures(
                            onDragStart = { pos ->
                                val l = layNow
                                val scale = minOf(size.width / l.widthM, size.height / l.depthM)
                                val origin = Offset(((size.width - l.widthM * scale) / 2).toFloat(), 0f)
                                val p = Pos((pos.x - origin.x) / scale, (pos.y - origin.y) / scale)
                                dragKey = l.allKeys(showNow).minByOrNull { k -> l.posOf(k)!!.dist(p) }
                                    ?.takeIf { k -> l.posOf(k)!!.dist(p) * scale < 32.dp.toPx() }
                                dragKey?.let { selected = it }
                            },
                            onDrag = { change, amount ->
                                val k = dragKey ?: return@detectDragGestures
                                change.consume()
                                val l = layNow
                                val scale = minOf(size.width / l.widthM, size.height / l.depthM)
                                val p = l.posOf(k) ?: return@detectDragGestures
                                lay = l.with(k, Pos((p.x + amount.x / scale).coerceIn(0.0, l.widthM),
                                                    (p.y + amount.y / scale).coerceIn(0.0, l.depthM)))
                            },
                            onDragEnd = {
                                val k = dragKey
                                if (k != null) layNow.posOf(k)?.let { p -> commit(layNow.with(k, Pos(SiteLayout.snap(p.x), SiteLayout.snap(p.y)))) }
                                dragKey = null
                            },
                            onDragCancel = { dragKey = null },
                        )
                    },
            ) {
                val scale = minOf(size.width / lay.widthM, size.height / lay.depthM).toFloat()
                val origin = Offset((size.width - (lay.widthM * scale).toFloat()) / 2f, 0f)
                drawSite(m, show, lay, origin, scale, selected, labels = true)
            }
        }

        // selection info
        selected?.let { k -> SelectionInfo(k, show, lay, onRemove = { commit(lay.with(k, null)); selected = null }) }

        // tray of things not on the map yet
        if (placing != null) {
            Text("Tap the map to place: ${unplaced.firstOrNull { it.first == placing }?.second ?: ""}", color = Amber, fontSize = 13.sp)
        } else if (unplaced.isNotEmpty()) {
            Text("Not on the map yet — tap one, then tap the map (or Auto-place). Drag anything to move it.", color = Muted, fontSize = 11.sp)
        } else {
            Text("Everything is placed. Drag to move; tap to see distances.", color = Muted, fontSize = 11.sp)
        }
        if (unplaced.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 4.dp),
                                       horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            unplaced.forEach { (k, t) -> Chip(t, placing == k) { placing = if (placing == k) null else k } }
        }
    }

    if (sizing) SizeDialog(lay, onDismiss = { sizing = false }, onSave = { commit(it); sizing = false })
}

@Composable
private fun SelectionInfo(key: String, show: Show, lay: SiteLayout, onRemove: () -> Unit) {
    val p = lay.posOf(key) ?: return
    val (title, lines) = when {
        key == OP -> "Your firing position" to listOfNotNull(
            show.effects.mapNotNull { e -> lay.effects[e.id]?.let { e to it.dist(p) } }.minByOrNull { it.second }
                ?.let { (e, d) -> "Nearest effect: “${e.name}” %.0f m away".format(d) })
        key.startsWith("box:") -> {
            val n = key.removePrefix("box:").toInt()
            val mine = show.effects.filter { it.box == n }
            "Box $n" to listOf("${mine.size} effects wired to it",
                               "Lead wire ≈ %.0f m (placed effects, +25 %% slack)".format(mine.mapNotNull { lay.leadMetres(it) }.sum()))
        }
        else -> {
            val e: Effect = show.effects.first { it.id == key.removePrefix("fx:") }
            val d = lay.audienceDistance(p)
            e.name to listOfNotNull(
                (if (show.rig.boxes > 1) "Box ${e.box} · " else "") + "ch ${e.channel} · goes off at ${Planner.formatTime(e.effectTimeS)}",
                "Audience: %.0f m ".format(d) + if (d < lay.minAudienceM) "⚠ inside your ${fmtNum(lay.minAudienceM)} m minimum" else "✓",
                lay.leadMetres(e)?.let { "Lead from Box ${e.box} ≈ %.0f m".format(it) },
            )
        }
    }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontWeight = FontWeight.Bold)
                lines.forEach { Text(it, color = if ("⚠" in it) Red else Muted, fontSize = 12.sp) }
            }
            TextButton(onClick = onRemove) { Text("Take off map", color = Red) }
        }
    }
}

@Composable
private fun SizeDialog(lay: SiteLayout, onDismiss: () -> Unit, onSave: (SiteLayout) -> Unit) {
    var w by remember { mutableStateOf(fmtNum(lay.widthM)) }
    var d by remember { mutableStateOf(fmtNum(lay.depthM)) }
    var min by remember { mutableStateOf(fmtNum(lay.minAudienceM)) }
    val wv = w.toDoubleOrNull()?.takeIf { it in 5.0..500.0 }
    val dv = d.toDoubleOrNull()?.takeIf { it in 5.0..500.0 }
    val mv = min.toDoubleOrNull()?.takeIf { it >= 0 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Site size") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Width (left → right)", w, { w = it }, Modifier.fillMaxWidth(), suffix = "m", isError = wv == null)
                NumberField("Depth (back → audience)", d, { d = it }, Modifier.fillMaxWidth(), suffix = "m", isError = dv == null)
                NumberField("Keep effects at least this far from the audience", min, { min = it }, Modifier.fillMaxWidth(),
                            suffix = "m", isError = mv == null)
                Text("Use the distance on your products' labels and your local rules — the largest one in the show wins.",
                     color = Muted, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(enabled = wv != null && dv != null && mv != null, onClick = {
                // keep everything inside the new bounds
                fun clamp(p: Pos) = Pos(p.x.coerceIn(0.0, wv!!), p.y.coerceIn(0.0, dv!!))
                onSave(lay.copy(widthM = wv!!, depthM = dv!!, minAudienceM = mv!!,
                                operator = lay.operator?.let(::clamp),
                                boxes = lay.boxes.mapValues { clamp(it.value) },
                                effects = lay.effects.mapValues { clamp(it.value) }))
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
