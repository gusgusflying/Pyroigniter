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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.desktop.AppState
import com.gus.pyroigniter.desktop.FileDialogs
import com.gus.pyroigniter.show.Planner
import com.gus.pyroigniter.show.Severity
import com.gus.pyroigniter.show.Show
import java.awt.Desktop
import java.text.SimpleDateFormat
import java.util.Date

@Composable
fun LibraryScreen(state: AppState) {
    if (state.showsPage == com.gus.pyroigniter.desktop.ShowsPage.PRODUCTS) { ProductsScreen(state); return }
    var deleting by remember { mutableStateOf<Show?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) { state.loadCatalogOnce() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 1300.dp).fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            LibraryBanner(state)
            if (state.shows.isEmpty()) {
                Panel {
                    SectionTitle("Start your first show")
                    Text("Make a new show, or import one exported from the phone app (Shows → ⋮ → Export).", color = Muted)
                }
            }
            LazyVerticalGrid(GridCells.Adaptive(300.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
                             verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.weight(1f)) {
                items(state.shows, key = { it.id }) { s -> ShowCard(state, s, onDelete = { deleting = s }) }
            }
            Text("Shows are saved automatically in ${state.storage.showsDir.absolutePath}", color = Muted, fontSize = 11.sp)
        }
    }
    deleting?.let { s ->
        DisposableEffect(Unit) { state.dialogsOpen++; onDispose { state.dialogsOpen-- } }
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete “${s.name}”?") },
            text = { Text("This removes the show file. Products stay in your Effects vault. This can't be undone.") },
            confirmButton = { Button(onClick = { state.deleteShow(s.id); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
            containerColor = CardBg,
        )
    }
}

/** Warm banner: the burst, your numbers, and the main actions. */
@Composable
private fun LibraryBanner(state: AppState) {
    val cues = state.shows.sumOf { s -> s.effects.map { it.box to it.channel }.distinct().size }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF3A1A0C), Color(0xFF2A1430), Color(0xFF14181C))))
            .padding(horizontal = 22.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        androidx.compose.foundation.Canvas(Modifier.size(84.dp)) { drawBurst(1f) }
        Column(Modifier.weight(1f)) {
            Text("Your shows", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text("${state.shows.size} show${if (state.shows.size == 1) "" else "s"} · $cues cues planned · ${state.vault.size} effects · ${state.catalog.size} products in the catalog",
                 color = Color(0xFFE0C9B8), fontSize = 14.sp)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.End) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { importShows(state) }) { Icon(Icons.Filled.FileDownload, null); Spacer(Modifier.width(6.dp)); Text("Import show") }
                Button(onClick = { state.open(state.newShow().id) }, colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color(0xFFFF7A1A), contentColor = Color.Black)) {
                    Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("New show", fontWeight = FontWeight.Bold)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { runCatching { Desktop.getDesktop().open(state.storage.root) } }) { Icon(Icons.Filled.FolderOpen, null); Spacer(Modifier.width(6.dp)); Text("Folder") }
                OutlinedButton(onClick = { state.showsPage = com.gus.pyroigniter.desktop.ShowsPage.PRODUCTS }) { Text("Products and rigging") }
            }
        }
    }
}

@Composable
private fun ShowCard(state: AppState, s: Show, onDelete: () -> Unit) {
    val plan = remember(s) { Planner.plan(s) }
    val errors = plan.issues.count { it.severity == Severity.ERROR }
    val warns = plan.issues.count { it.severity == Severity.WARNING }
    val hasMusic = state.extras[s.id]?.musicPath != null
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(CardBg)
            .clickable { state.open(s.id) }.pointerHoverIcon(PointerIcon.Hand),
    ) {
        ShowCover(s, Modifier.fillMaxWidth().height(110.dp))
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(s.name, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${Planner.formatTime(plan.showLengthS)} · ${plan.channelsUsed} cues · ${s.effects.size} effects · ${s.rig.boxes} box${if (s.rig.boxes == 1) "" else "es"} · " + SimpleDateFormat("MMM d").format(Date(s.updatedAt)),
                 color = Muted, fontSize = 12.sp)
            MiniTimeline(s, Modifier.fillMaxWidth().height(26.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusPill(when { errors > 0 -> "$errors error${if (errors == 1) "" else "s"}"; warns > 0 -> "$warns warning${if (warns == 1) "" else "s"}"; else -> "Plan OK" },
                           when { errors > 0 -> Red; warns > 0 -> Amber; else -> Green })
                if (hasMusic) StatusPill("♪ Music", Accent)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { exportShow(state, s) }) { Icon(Icons.Filled.FileUpload, "Export", tint = Muted) }
                IconButton(onClick = { state.duplicateShow(s.id) }) { Icon(Icons.Filled.ContentCopy, "Duplicate", tint = Muted) }
                IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "Delete", tint = Muted) }
            }
        }
    }
}

@Composable
private fun StatusPill(text: String, color: Color) {
    Box(Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.18f)).padding(horizontal = 10.dp, vertical = 3.dp)) {
        Text(text, color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Cover art drawn from the show itself: one burst per product, in its channel colour, on a night sky. */
@Composable
private fun ShowCover(s: Show, modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier) {
        val seed = s.id.hashCode()
        val hue = ((seed ushr 3) % 360).toFloat().let { if (it < 0) it + 360 else it }
        drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.hsv(hue, 0.55f, 0.22f), Color(0xFF0D0F12))))
        val rnd = java.util.Random(seed.toLong())
        repeat(30) { drawCircle(Color.White.copy(alpha = 0.25f + rnd.nextFloat() * 0.4f), 0.8f + rnd.nextFloat(), androidx.compose.ui.geometry.Offset(rnd.nextFloat() * size.width, rnd.nextFloat() * size.height * 0.8f)) }
        val items = s.effects.distinctBy { it.itemId }.take(7).ifEmpty { listOf(com.gus.pyroigniter.show.Effect(channel = 1)) }
        items.forEachIndexed { i, e ->
            val cx = size.width * (0.12f + 0.76f * ((i + 0.5f) / items.size)) + (rnd.nextFloat() - 0.5f) * 30f
            val cy = size.height * (0.30f + rnd.nextFloat() * 0.35f)
            val r = size.height * (0.16f + rnd.nextFloat() * 0.16f)
            val col = channelColor(e.channel)
            drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(col.copy(alpha = 0.35f), Color.Transparent), androidx.compose.ui.geometry.Offset(cx, cy), r * 1.4f), r * 1.4f, androidx.compose.ui.geometry.Offset(cx, cy))
            val n = 14
            for (k in 0 until n) {
                val a = (k * 2 * Math.PI / n) + i
                val dx = Math.cos(a).toFloat(); val dy = Math.sin(a).toFloat()
                drawLine(col.copy(alpha = 0.85f), androidx.compose.ui.geometry.Offset(cx + dx * r * 0.25f, cy + dy * r * 0.25f),
                         androidx.compose.ui.geometry.Offset(cx + dx * r, cy + dy * r), strokeWidth = 1.6f)
                drawCircle(Color.White.copy(alpha = 0.8f), 1.6f, androidx.compose.ui.geometry.Offset(cx + dx * r * 1.05f, cy + dy * r * 1.05f))
            }
            drawCircle(Color.White.copy(alpha = 0.9f), r * 0.10f, androidx.compose.ui.geometry.Offset(cx, cy))
        }
    }
}

@Composable
private fun MiniTimeline(s: Show, modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier.clip(RoundedCornerShape(4.dp)).background(Bg)) {
        val end = (s.effects.maxOfOrNull { it.effectTimeS + it.durationS } ?: 0.0).coerceAtLeast(10.0)
        s.effects.forEach { e ->
            val x0 = (e.effectTimeS / end * size.width).toFloat()
            val w = (e.durationS / end * size.width).toFloat().coerceAtLeast(2f)
            val y = ((e.channel - 1) % 4) * size.height / 4
            drawRect(channelColor(e.channel).copy(alpha = 0.85f), androidx.compose.ui.geometry.Offset(x0, y),
                     androidx.compose.ui.geometry.Size(w, size.height / 4 - 1))
        }
    }
}

fun importShows(state: AppState) {
    val files = FileDialogs.open("Import show (.json)", listOf("json"), multiple = true)
    if (files.isEmpty()) return
    val n = state.importShows(files)
    if (n > 0) state.message = "Imported $n show${if (n == 1) "" else "s"}"
}

fun exportShow(state: AppState, s: Show) {
    FileDialogs.save("Export show for the phone", FileDialogs.safeFileName(s.name) + ".json", "json")?.let { state.exportShow(s.id, it) }
}
