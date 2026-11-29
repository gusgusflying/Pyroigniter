package com.gus.pyroigniter.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.desktop.AppState
import com.gus.pyroigniter.desktop.FileDialogs
import com.gus.pyroigniter.desktop.ShowsPage
import com.gus.pyroigniter.desktop.catalog.CatalogItem
import com.gus.pyroigniter.desktop.catalog.Fuses
import com.gus.pyroigniter.desktop.catalog.Matches
import com.gus.pyroigniter.show.EffectType

/** Shows tab → Products and rigging: the searchable product catalog, fuse types and igniters. */
@Composable
fun ProductsScreen(state: AppState) {
    LaunchedEffect(Unit) { state.loadCatalogOnce() }
    var query by remember { mutableStateOf("") }
    var type by remember { mutableStateOf<EffectType?>(null) }
    var timing by remember { mutableStateOf<CatalogItem?>(null) }
    var imported by remember { mutableStateOf<String?>(null) }
    val list = remember(state.catalog, query, type) {
        state.catalog.filter { (type == null || it.type == type) && it.matches(query) }.sortedWith(compareBy({ !it.timedByYou }, { it.name.lowercase() }))
    }
    Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                IconButton(onClick = { state.showsPage = ShowsPage.LIBRARY }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Shows", tint = Color.White) }
                Text("Products", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = {
                    FileDialogs.open("Import a product list (CSV or tab-separated text)", listOf("csv", "txt", "tsv"), multiple = true).forEach { f ->
                        val r = state.importCatalog(f)
                        imported = "${f.name}: ${r.items.size} products" + (if (r.skipped > 0) ", ${r.skipped} rows skipped" else "") +
                            ". Columns used: " + r.columns.entries.joinToString { "${it.key} ← \"${it.value}\"" } +
                            (if (r.problems.isNotEmpty()) "\n" + r.problems.joinToString("\n") else "")
                    }
                }) { Icon(Icons.Filled.FileDownload, null); Spacer(Modifier.width(6.dp)); Text("Import list (CSV)") }
            }
            OutlinedTextField(query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                              placeholder = { Text("Search: name, maker, part number, size") })
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Pill("All", selected = type == null, color = FlameColor) { type = null }
                EffectType.entries.forEach { t -> Pill(t.label, selected = type == t, color = FlameColor) { type = if (type == t) null else t } }
            }
            imported?.let { Text(it, color = Accent, fontSize = 12.sp) }
            if (state.catalog.isEmpty()) Panel {
                SectionTitle("Bring in your product lists")
                Text("Import a supplier's price list or your own spreadsheet (save it from Excel as CSV, or \"Unicode Text\"). Columns are matched by name: " +
                     "Description / Name, Part Number, Manufacturer, Type or Category, Shots or Tubes, Prefire / Fuse Delay / Lift, Duration, Size. " +
                     "Finale 3D inventory exports work as they are.", color = Muted, fontSize = 13.sp)
                Text("No public list of consumer product timings exists: suppliers publish shots and duration, rarely fuse delay. Time a spare of each product " +
                     "(light to first effect) and enter it with Time it; your numbers always win over a list's.", color = Amber, fontSize = 12.sp)
            }
            if (list.isNotEmpty()) Row(Modifier.padding(horizontal = 10.dp)) {
                listOf("Name" to 3f, "Maker · part" to 2f, "Shots" to 0.7f, "Fuse delay" to 1f, "Duration" to 1f, "Source" to 1.6f, "" to 1.6f).forEach { (h, w) ->
                    Text(h, color = Muted, fontSize = 12.sp, modifier = Modifier.weight(w))
                }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(list, key = { it.id }) { c -> ProductRow(state, c, onTime = { timing = c }) }
            }
            if (state.catalog.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${list.size} of ${state.catalog.size} · lists:", color = Muted, fontSize = 12.sp)
                state.catalog.map { it.source }.distinct().filter { it.isNotEmpty() }.forEach { src ->
                    Pill("$src  ✕", color = Muted) { state.deleteCatalogSource(src) }
                }
            }
        }
        Column(Modifier.width(380.dp).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FuseTypesPanel()
            IgnitersPanel(state)
        }
    }
    timing?.let { c -> TimeItDialog(state, c) { timing = null } }
}

private val FlameColor = Color(0xFFFF7A1A)

@Composable
private fun ProductRow(state: AppState, c: CatalogItem, onTime: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(CardBg).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(3f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.width(4.dp).height(26.dp).background(typeColor(c.type)))
            Column {
                Text(c.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(c.type.label + if (c.sizeText.isNotEmpty()) " · ${c.sizeText}" else "", color = Muted, fontSize = 11.sp)
            }
        }
        Text(listOf(c.maker, c.partNo).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "—" }, color = Muted, fontSize = 12.sp, maxLines = 1,
             overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(2f))
        Text(if (c.shots > 0) "${c.shots}" else "—", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(0.7f))
        Text(c.fuseDelayS?.let { "%.1f s".format(it) + if (c.timedByYou) " ✓" else "" } ?: "time it", color = when { c.timedByYou -> Green; c.fuseDelayS == null -> Amber; else -> Color.White },
             fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(c.durationS?.let { "%.0f s".format(it) } ?: "—", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(if (c.timedByYou) "Timed by you" else c.source, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1.6f))
        Row(Modifier.weight(1.6f), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
            TextButton(onClick = onTime) { Text("Time it", fontSize = 12.sp) }
            Button(onClick = { state.addFromCatalog(c) }, colors = ButtonDefaults.buttonColors(containerColor = FlameColor, contentColor = Color.Black),
                   modifier = Modifier.height(32.dp)) { Text(if (state.openShow != null) "Add to show" else "Add", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun TimeItDialog(state: AppState, c: CatalogItem, onClose: () -> Unit) {
    var delay by remember { mutableStateOf(c.fuseDelayS?.let { "%.2f".format(it) } ?: "") }
    var dur by remember { mutableStateOf(c.durationS?.let { "%.1f".format(it) } ?: "") }
    DisposableEffect(Unit) { state.dialogsOpen++; onDispose { state.dialogsOpen = (state.dialogsOpen - 1).coerceAtLeast(0) } }
    val d = delay.replace(',', '.').toDoubleOrNull()
    AlertDialog(onDismissRequest = onClose, title = { Text("Time ${c.name}") }, containerColor = CardBg,
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Light the fuse of a spare and time it to the first effect (lift included). Your numbers replace the list's.", color = Muted, fontSize = 13.sp)
            OutlinedTextField(delay, { delay = it }, singleLine = true, label = { Text("Fuse delay (s)") })
            OutlinedTextField(dur, { dur = it }, singleLine = true, label = { Text("Duration (s)") })
        } },
        confirmButton = { Button(onClick = { state.timeCatalogItem(c.id, d!!, dur.replace(',', '.').toDoubleOrNull()); onClose() }, enabled = d != null && d >= 0) { Text("Save") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } })
}

@Composable
private fun FuseTypesPanel() {
    Panel {
        SectionTitle("Fuse types")
        Fuses.all.forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(f.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(f.use, color = Muted, fontSize = 11.sp)
                }
                Text(f.display, color = FlameColor, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
        Text("Typical rates from makers' listings; they vary roll to roll. Pick the type in each show's rig settings, then time 12 in of your own roll and enter that rate.",
             color = Amber, fontSize = 11.sp)
    }
}

@Composable
private fun IgnitersPanel(state: AppState) {
    val rig = state.openShow?.rig ?: com.gus.pyroigniter.show.RigSettings()
    Panel {
        SectionTitle("Igniters at your box")
        Text("${"%.0f".format(rig.firingVolts)} V battery · ${"%.1f".format(rig.boxOhms)} Ω box · ${"%.1f".format(rig.leadOhms)} Ω leads · ${rig.matchesPerCue} per cue" +
             if (state.openShow == null) " (defaults; open a show to use its rig)" else " (${state.openShow?.name})", color = Muted, fontSize = 11.sp)
        Matches.all.forEach { m ->
            val c = Matches.check(m, rig.firingVolts, rig.boxOhms, rig.leadOhms, rig.matchesPerCue)
            val col = when (c.verdict) { Matches.Verdict.OK -> Green; Matches.Verdict.MARGINAL -> Amber; Matches.Verdict.NO -> Red }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(CardBg2).padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(m.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Box(Modifier.clip(RoundedCornerShape(50)).background(col.copy(alpha = 0.2f)).padding(horizontal = 8.dp, vertical = 2.dp)) {
                        Text(when (c.verdict) { Matches.Verdict.OK -> "OK"; Matches.Verdict.MARGINAL -> "Marginal"; Matches.Verdict.NO -> "Too little current" }, color = col, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Text("%s Ω · no-fire %s · all-fire %.2f A · recommended %.2f A".format(
                    if (m.ohmsMax > m.ohms) "%.1f–%.1f".format(m.ohms, m.ohmsMax) else "≤%.0f".format(m.ohms).takeIf { m.name.startsWith("Talon") } ?: "%.1f".format(m.ohms),
                    m.noFireA?.let { "%.2f A".format(it) } ?: "—", m.allFireA, m.recommendedA), color = Muted, fontSize = 11.sp)
                Text(c.text, color = col, fontSize = 11.sp)
                Text(m.note, color = Muted, fontSize = 11.sp)
            }
        }
        Text("Worst case: each match at its highest resistance. Figures from the makers' / sellers' spec sheets; check the sheet in your box of matches.",
             color = Muted, fontSize = 11.sp)
    }
}
