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
    var deleting by remember { mutableStateOf<Show?>(null) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 1200.dp).fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("PyroIgniter", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    Text("Plan shows, fire single channels, and run shows in time with their music. Open a show and use its Player tab, or the Fire panel above.",
                         color = Muted, fontSize = 13.sp)
                }
                OutlinedButton(onClick = { runCatching { Desktop.getDesktop().open(state.storage.root) } }) {
                    Icon(Icons.Filled.FolderOpen, null); Spacer(Modifier.width(6.dp)); Text("Library folder")
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { importShows(state) }) {
                    Icon(Icons.Filled.FileDownload, null); Spacer(Modifier.width(6.dp)); Text("Import show…")
                }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { state.open(state.newShow().id) }) {
                    Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("New show")
                }
            }
            if (state.shows.isEmpty()) {
                Panel {
                    SectionTitle("No shows yet")
                    Text("Start a new show, or import one exported from the PyroIgniter app (Shows → ⋮ → Export on the phone).", color = Muted)
                }
            }
            LazyVerticalGrid(GridCells.Adaptive(330.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                             verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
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

@Composable
private fun ShowCard(state: AppState, s: Show, onDelete: () -> Unit) {
    val plan = remember(s) { Planner.plan(s) }
    val errors = plan.issues.count { it.severity == Severity.ERROR }
    val warns = plan.issues.count { it.severity == Severity.WARNING }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CardBg)
            .clickable { state.open(s.id) }.pointerHoverIcon(PointerIcon.Hand).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(s.name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("${s.effects.size} effects · ${Planner.formatTime(plan.showLengthS)} · ${plan.channelsUsed} cues on ${s.rig.boxes} box${if (s.rig.boxes == 1) "" else "es"}",
             color = Muted, fontSize = 12.sp)
        MiniTimeline(s, Modifier.fillMaxWidth().height(22.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(when { errors > 0 -> "$errors error${if (errors == 1) "" else "s"}"; warns > 0 -> "$warns warning${if (warns == 1) "" else "s"}"; else -> "Plan OK" },
                 color = when { errors > 0 -> Red; warns > 0 -> Amber; else -> Green }, fontSize = 12.sp)
            Text("  ·  " + SimpleDateFormat("MMM d, HH:mm").format(Date(s.updatedAt)), color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            IconButton(onClick = { exportShow(state, s) }) { Icon(Icons.Filled.FileUpload, "Export", tint = Muted) }
            IconButton(onClick = { state.duplicateShow(s.id) }) { Icon(Icons.Filled.ContentCopy, "Duplicate", tint = Muted) }
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "Delete", tint = Muted) }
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
