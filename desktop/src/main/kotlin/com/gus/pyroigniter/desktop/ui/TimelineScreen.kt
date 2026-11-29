package com.gus.pyroigniter.desktop.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.desktop.AppState
import com.gus.pyroigniter.desktop.FileDialogs
import com.gus.pyroigniter.desktop.RowMode
import com.gus.pyroigniter.show.EffectType
import com.gus.pyroigniter.show.Planner
import com.gus.pyroigniter.show.Snap
import com.gus.pyroigniter.show.VaultItem
import com.gus.pyroigniter.show.copiesOf
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
fun TimelineScreen(state: AppState) {
    val drag = remember { VaultDrag() }
    var rootPos by remember { mutableStateOf(Offset.Zero) }
    var editing by remember { mutableStateOf<VaultItem?>(null) }

    Box(Modifier.fillMaxSize().onGloballyPositioned { rootPos = it.positionInWindow() }) {
        Row(Modifier.fillMaxSize()) {
            VaultPanel(state, drag, onEdit = { editing = it }, modifier = Modifier.width(250.dp).fillMaxHeight())
            Column(Modifier.weight(1f).fillMaxHeight()) {
                TimelineToolbar(state)
                if (state.showSky) SkyPreview(state.openShow!!, state.cursorS, Modifier.fillMaxWidth().height(170.dp))
                TimelineCanvas(state, drag, Modifier.weight(1f).fillMaxWidth())
                ShortcutHint()
            }
            Inspector(state, onEditItem = { editing = it }, modifier = Modifier.width(300.dp).fillMaxHeight())
        }
        // the product being dragged in from the Effects list
        drag.item?.let { item ->
            Box(Modifier.offset { IntOffset((drag.pos.x - rootPos.x + 10).roundToInt(), (drag.pos.y - rootPos.y + 6).roundToInt()) }
                    .clip(RoundedCornerShape(6.dp)).background(typeColor(item.type).copy(alpha = 0.9f))
                    .padding(horizontal = 8.dp, vertical = 4.dp)) {
                Text(item.name + (drag.dropTime?.let { "  →  ${clock(it)}" } ?: ""), color = Color.Black, fontSize = 12.sp)
            }
        }
    }
    editing?.let { item -> VaultItemDialog(state, item, isNew = state.vault.none { it.id == item.id }, onClose = { editing = null }) }
}

@Composable
private fun ShortcutHint() {
    Text("Space play/stop · P place picked product at cursor · Del delete · ←/→ nudge 0.1 s (Shift 1 s) · " +
         "Ctrl+D duplicate · Ctrl+C/V copy/paste at cursor · Ctrl+Z/Y undo/redo · Ctrl+scroll zoom · right-click for more",
         color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
         modifier = Modifier.fillMaxWidth().background(CardBg).padding(horizontal = 10.dp, vertical = 4.dp))
}

// ===================================================================== toolbar
@Composable
private fun TimelineToolbar(state: AppState) {
    Row(
        Modifier.fillMaxWidth().background(CardBg).padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val ib = Modifier.size(34.dp)
        IconButton(onClick = { state.stopPlayback(); state.cursorS = 0.0; state.scrollS = -0.5 }, modifier = ib) { Icon(Icons.Filled.SkipPrevious, "To start", tint = Color.White) }
        IconButton(onClick = { state.togglePlayback() }, modifier = ib) {
            Icon(if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play", tint = if (state.playing) Amber else Green)
        }
        Text(clock(state.cursorS), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(72.dp))
        Text("/ ${clock(state.showEndS())}", color = Muted, fontSize = 12.sp, maxLines = 1)
        Spacer(Modifier.width(6.dp))
        Pill("Snap", state.snapOn) { state.snapOn = !state.snapOn; state.saveSettings() }
        RowMode.entries.forEach { m -> Pill(m.label, state.rowMode == m) { state.rowMode = m; state.saveSettings() } }
        Pill("Sky", state.showSky) { state.showSky = !state.showSky; state.saveSettings() }
        Spacer(Modifier.weight(1f))
        MusicControls(state)
        IconButton(onClick = { state.pxPerS = (state.pxPerS / 1.3f).coerceAtLeast(1.5f) }, modifier = ib) { Icon(Icons.Filled.ZoomOut, "Zoom out", tint = Color.White) }
        IconButton(onClick = { state.pxPerS = (state.pxPerS * 1.3f).coerceAtMost(500f) }, modifier = ib) { Icon(Icons.Filled.ZoomIn, "Zoom in", tint = Color.White) }
        IconButton(onClick = { state.pxPerS = ((state.timelineWidthPx - 90f) / max(20.0, state.showEndS() + 3).toFloat()).coerceIn(1.5f, 500f); state.scrollS = -0.5 }, modifier = ib) {
            Icon(Icons.Filled.FitScreen, "Fit whole show", tint = Color.White)
        }
    }
}

@Composable
private fun MusicControls(state: AppState) {
    val m = state.music
    var open by remember { mutableStateOf(false) }
    Box {
        Pill(if (m == null) "Add music…" else "♪ " + m.file.name.let { if (it.length > 18) it.take(16) + "…" else it }, selected = m != null) {
            if (m == null) FileDialogs.open("Music track (WAV, MP3, AIFF)", listOf("wav", "mp3", "aif", "aiff")).firstOrNull()?.let(state::setMusic)
            else open = true
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp).width(240.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(m?.file?.name ?: "", color = Color.White, fontSize = 13.sp)
                Text("Length ${clock(m?.durationS ?: 0.0)}", color = Muted, fontSize = 12.sp)
                CommitField(state, fmtNum(state.openExtras.musicOffsetS), { parseTime(it)?.let(state::setMusicOffset) },
                            label = "Music starts at show time", suffix = "s", isValid = { parseTime(it) != null })
                Text("Use a negative value if the show starts partway into the song.", color = Muted, fontSize = 11.sp)
            }
            DropdownMenuItem(text = { Text("Replace…") }, onClick = {
                open = false
                FileDialogs.open("Music track (WAV, MP3, AIFF)", listOf("wav", "mp3", "aif", "aiff")).firstOrNull()?.let(state::setMusic)
            })
            DropdownMenuItem(text = { Text("Remove music", color = Red) }, onClick = { open = false; state.setMusic(null) })
        }
    }
}

// ===================================================================== vault
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VaultPanel(state: AppState, drag: VaultDrag, onEdit: (VaultItem) -> Unit, modifier: Modifier) {
    var query by remember { mutableStateOf("") }
    val items = state.vault.filter { query.isBlank() || it.name.contains(query, true) || it.type.label.contains(query, true) }
        .sortedBy { it.name.lowercase() }
    Column(modifier.background(CardBg).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("Effects", Modifier.weight(1f))
            Button(onClick = { onEdit(VaultItem()) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp),
                   modifier = Modifier.height(30.dp)) {
                Icon(Icons.Filled.Add, null, modifier = Modifier.size(16.dp)); Text("New", fontSize = 12.sp)
            }
        }
        Text("Your products, shared by every show. Drag onto the timeline, double-click to add at the cursor, " +
             "or pick one and press P while the music plays.", color = Muted, fontSize = 11.sp)
        CommitField(state, query, { query = it }, modifier = Modifier.fillMaxWidth(), placeholder = "Search products", commitOnType = true)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
            items(items, key = { it.id }) { item ->
                var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
                val picked = state.vaultSelection == item.id
                val placed = state.openShow?.effects?.count { it.itemId == item.id } ?: 0
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .background(if (picked) Accent.copy(alpha = 0.15f) else CardBg2)
                        .border(1.dp, if (picked) Accent else Color.Transparent, RoundedCornerShape(8.dp))
                        .onGloballyPositioned { coords = it }
                        .pointerInput(item) {
                            detectDragGestures(
                                onDragStart = { o -> drag.item = item; drag.pos = coords?.localToWindow(o) ?: o; state.vaultSelection = item.id },
                                onDrag = { ch, d ->
                                    ch.consume(); drag.pos += d
                                    val b = drag.timelineBounds
                                    drag.dropTime = if (b.contains(drag.pos)) {
                                        val raw = max(0.0, drag.xToTime(drag.pos.x - b.left))
                                        Snap.snap(state.openShow?.effects.orEmpty(), raw, null, 14.0 / state.pxPerS, state.snapOn)
                                    } else null
                                },
                                onDragEnd = { drag.dropTime?.let { state.place(item, it) }; drag.item = null; drag.dropTime = null },
                                onDragCancel = { drag.item = null; drag.dropTime = null },
                            )
                        }
                        .combinedClickable(onClick = { state.vaultSelection = if (picked) null else item.id },
                                           onDoubleClick = { state.place(item, state.cursorS) })
                        .padding(start = 8.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(typeColor(item.type)))
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text(item.name, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${item.type.label.substringBefore(" /")} · ${fmtNum(item.builtInDelayS)} s fuse · ${fmtNum(item.durationS)} s long" +
                             if (placed > 0) " · ${placed}×" else "", color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { onEdit(item) }, modifier = Modifier.size(28.dp)) { Icon(Icons.Filled.Edit, "Edit", tint = Muted, modifier = Modifier.size(15.dp)) }
                    IconButton(onClick = { state.place(item, state.cursorS) }, modifier = Modifier.size(28.dp)) { Icon(Icons.Filled.Add, "Add at cursor", tint = Accent, modifier = Modifier.size(17.dp)) }
                }
            }
        }
        if (state.vault.isEmpty()) Text("No products yet. Press New to set one up.", color = Muted, fontSize = 12.sp)
    }
}

@Composable
fun VaultItemDialog(state: AppState, item: VaultItem, isNew: Boolean, onClose: () -> Unit) {
    DisposableEffect(Unit) { state.dialogsOpen++; onDispose { state.dialogsOpen-- } }
    var name by remember { mutableStateOf(if (isNew) "" else item.name) }
    var type by remember { mutableStateOf(item.type) }
    var fuse by remember { mutableStateOf(fmtNum(item.builtInDelayS)) }
    var dur by remember { mutableStateOf(fmtNum(item.durationS)) }
    val fuseV = fuse.toDoubleOrNull()?.takeIf { it >= 0 }
    val durV = dur.toDoubleOrNull()?.takeIf { it > 0 }
    val (uses, inShows) = state.usage(item.id)
    val ok = name.isNotBlank() && fuseV != null && durV != null
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (isNew) "New product" else "Edit product") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.width(420.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Type", color = Muted, fontSize = 12.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    EffectType.entries.forEach { t -> Pill(t.label, type == t, typeColor(t)) { type = t } }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(fuse, { fuse = it }, label = { Text("Built-in fuse (light → effect)") }, suffix = { Text("s") },
                                      isError = fuseV == null, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(dur, { dur = it }, label = { Text("Lasts") }, suffix = { Text("s") },
                                      isError = durV == null, singleLine = true, modifier = Modifier.weight(1f))
                }
                Text("Time the fuse on a spare of the same product: consumer items vary a lot, and every cue time depends on it.",
                     color = Muted, fontSize = 12.sp)
                if (uses > 0) Text("Placed $uses× in $inShows show${if (inShows == 1) "" else "s"}. Saving updates every placement.",
                                   color = Amber, fontSize = 12.sp)
            }
        },
        confirmButton = {
            Button(enabled = ok, onClick = {
                val v = item.copy(name = name.trim(), type = type, builtInDelayS = fuseV!!, durationS = durV!!)
                if (isNew) state.addVaultItem(v) else state.updateVaultItem(v)
                onClose()
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (!isNew) TextButton(onClick = { if (state.deleteVaultItem(item.id)) onClose() }) { Text("Delete", color = Red) }
                TextButton(onClick = onClose) { Text("Cancel") }
            }
        },
        containerColor = CardBg,
    )
}

// ===================================================================== inspector
@Composable
private fun Inspector(state: AppState, onEditItem: (VaultItem) -> Unit, modifier: Modifier) {
    val show = state.openShow ?: return
    val sel = show.effects.filter { it.id in state.selection }
    Column(modifier.background(CardBg).verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when {
            sel.size == 1 -> PlacementInspector(state, sel.first().id, onEditItem)
            sel.size > 1 -> {
                SectionTitle("${sel.size} effects selected")
                Text("From ${clock(sel.minOf { it.effectTimeS })} to ${clock(sel.maxOf { it.effectTimeS + it.durationS })}", color = Muted, fontSize = 12.sp)
                Nudges(state)
                OutlinedButton(onClick = { state.alignSelectedStarts() }, modifier = Modifier.fillMaxWidth()) { Text("Line up starts (go off together)") }
                OutlinedButton(onClick = { state.duplicateSelected() }, modifier = Modifier.fillMaxWidth()) { Text("Duplicate after") }
                OutlinedButton(onClick = { state.deleteSelected() }, modifier = Modifier.fillMaxWidth()) { Text("Delete ${sel.size}", color = Red) }
            }
            else -> ShowSettings(state)
        }
    }
}

@Composable
private fun Nudges(state: AppState) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(-1.0 to "−1 s", -0.1 to "−0.1", 0.1 to "+0.1", 1.0 to "+1 s").forEach { (d, l) ->
            OutlinedButton(onClick = { state.nudgeSelected(d) }, modifier = Modifier.weight(1f).height(32.dp),
                           contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text(l, fontSize = 12.sp) }
        }
    }
}

@Composable
private fun PlacementInspector(state: AppState, id: String, onEditItem: (VaultItem) -> Unit) {
    val show = state.openShow ?: return
    val e = show.effects.find { it.id == id } ?: return
    val plan = state.plan
    val cue = plan?.cues?.find { it.box == e.box && it.channel == e.channel }
    val pe = cue?.effects?.find { it.effect.id == e.id }
    val item = state.vault.find { it.id == e.itemId }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(typeColor(e.type)))
        Text(e.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(start = 8.dp))
    }
    Text("${e.type.label} · placed ${show.copiesOf(e)}× in this show", color = Muted, fontSize = 12.sp)

    CommitField(state, fmtTimeField(e.effectTimeS), { parseTime(it)?.let { t -> state.setStart(id, t) } },
                label = "Effect starts at (show clock, 83.5 or 1:23.5)", isValid = { parseTime(it)?.let { t -> t >= 0 } == true })
    Nudges(state)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = { state.withPrevious(id) }, modifier = Modifier.weight(1f)) { Text("With previous", fontSize = 12.sp) }
        OutlinedButton(onClick = { state.afterPreviousEnds(id) }, modifier = Modifier.weight(1f)) { Text("After it ends", fontSize = 12.sp) }
    }

    HorizontalDivider(color = Line)
    SectionTitle("Rigging")
    Info("Lights at", "${clock(e.lightTimeS)} (fuse ${fmtNum(e.builtInDelayS)} s)")
    Info("Wired to", (if (show.rig.boxes > 1) "Box ${e.box} · " else "") + "CH ${e.channel}" + if (show.rig.autoChannels) "  (auto)" else "")
    if (cue != null) {
        Info("Channel fires", "T+%.2f s".format(cue.actualMs / 1000.0) + if (cue.guardDelayMs > 0) "  (+${cue.guardDelayMs} ms fuse guard)" else "")
        Info("How", if (pe == null || pe.direct) "E-match straight into its fuse"
                    else "Chained ${"%.1f".format(pe.delayFuseS)} s: cut ${Planner.formatLength(pe.delayFuseIn)} ${show.rig.fuseName}")
    }
    show.layout.leadMetres(e)?.let { Info("Lead wire", "≈ %.0f m".format(it)) }
    if (!show.rig.autoChannels) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            if (show.rig.boxes > 1) Stepper("Box", e.box, 1, show.rig.boxes) { state.setBoxChannel(id, it, e.channel) }
            Stepper("Channel", e.channel, 1, show.rig.boardChannels) { state.setBoxChannel(id, e.box, it) }
        }
    } else Text("Channels are picked automatically. Show settings → Pick channels manually once you've rigged.", color = Muted, fontSize = 11.sp)

    HorizontalDivider(color = Line)
    SectionTitle("Product (every placement)")
    Info("Built-in fuse", "${fmtNum(e.builtInDelayS)} s")
    Info("Lasts", "${fmtNum(e.durationS)} s")
    OutlinedButton(onClick = { onEditItem(item ?: VaultItem.from(e)) }, modifier = Modifier.fillMaxWidth()) { Text("Edit product…") }

    HorizontalDivider(color = Line)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = { state.duplicateSelected() }, modifier = Modifier.weight(1f)) { Text("+ Another after", fontSize = 12.sp) }
        OutlinedButton(onClick = { state.deleteSelected() }, modifier = Modifier.weight(1f)) { Text("Remove", color = Red, fontSize = 12.sp) }
    }
}

private fun fmtTimeField(t: Double) = if (t >= 60) clock(t).let { c -> if (t * 10 % 1.0 != 0.0) "%d:%06.3f".format((t / 60).toInt(), t % 60).trimEnd('0').trimEnd('.') else c } else fmtNum(t)

@Composable
private fun Info(label: String, value: String) {
    Row { Text(label, color = Muted, fontSize = 12.sp, modifier = Modifier.width(100.dp)); Text(value, color = Color.White, fontSize = 12.sp) }
}

@Composable
fun Stepper(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    Column {
        Text(label, color = Muted, fontSize = 11.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { if (value > min) onChange(value - 1) }, modifier = Modifier.size(32.dp),
                           contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("−") }
            Text("$value", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.width(36.dp).padding(horizontal = 4.dp),
                 textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            OutlinedButton(onClick = { if (value < max) onChange(value + 1) }, modifier = Modifier.size(32.dp),
                           contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("+") }
        }
    }
}

@Composable
private fun ShowSettings(state: AppState) {
    val show = state.openShow ?: return
    val rig = show.rig
    SectionTitle("Show")
    CommitField(state, show.name, { n -> state.edit { it.copy(name = n.ifBlank { "Untitled show" }) } }, label = "Name")
    CommitField(state, show.notes, { n -> state.edit { it.copy(notes = n) } }, label = "Notes", singleLine = false)

    HorizontalDivider(color = Line)
    SectionTitle("Firing boxes")
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Stepper("Boxes", rig.boxes, 1, 8) { v -> state.edit { it.copy(rig = it.rig.copy(boxes = v)) } }
        Stepper("Channels each", rig.boardChannels, 1, 64) { v -> state.edit { it.copy(rig = it.rig.copy(boardChannels = v)) } }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Pick channels manually", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(!rig.autoChannels, { state.setManualChannels(it) }, colors = SwitchDefaults.colors(checkedTrackColor = Accent))
    }
    Text(if (rig.autoChannels) "Every effect gets its box and channel automatically, in firing order, redone on every change."
         else "Channels stay where you put them. Use this once you've rigged.", color = Muted, fontSize = 11.sp)
    if (!rig.autoChannels) OutlinedButton(onClick = { state.autoAssignOnce() }, modifier = Modifier.fillMaxWidth()) { Text("Auto-assign once") }

    HorizontalDivider(color = Line)
    SectionTitle("Fuse and matches")
    FuseTypePicker(state)
    CommitField(state, rig.fuseName, { v -> state.edit { it.copy(rig = it.rig.copy(fuseName = v.ifBlank { "Visco" })) } }, label = "Delay fuse")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumField(state, "Burn rate", rig.fuseSecondsPerInch, "s/in", Modifier.weight(1f)) { v -> state.edit { it.copy(rig = it.rig.copy(fuseSecondsPerInch = v)) } }
        NumField(state, "Splice allowance", rig.spliceAllowanceIn, "in", Modifier.weight(1f)) { v -> state.edit { it.copy(rig = it.rig.copy(spliceAllowanceIn = v)) } }
    }
    Text("Set the burn rate from a test burn of your own roll. 2.5 s/in is only a typical visco figure.", color = Amber, fontSize = 11.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumField(state, "Fuse spare", rig.fuseSparePercent.toDouble(), "%", Modifier.weight(1f)) { v -> state.edit { it.copy(rig = it.rig.copy(fuseSparePercent = v.roundToInt())) } }
        NumField(state, "Matches / cue", rig.matchesPerCue.toDouble(), "", Modifier.weight(1f)) { v -> state.edit { it.copy(rig = it.rig.copy(matchesPerCue = v.roundToInt().coerceAtLeast(1))) } }
        NumField(state, "Spare", rig.spareMatches.toDouble(), "", Modifier.weight(1f)) { v -> state.edit { it.copy(rig = it.rig.copy(spareMatches = v.roundToInt())) } }
    }
    MatchTypePicker(state)
    Text("Select an effect on the timeline to edit it.", color = Muted, fontSize = 11.sp)
}

/** Pick a fuse type: sets its name and typical burn rate (then time your own roll). */
@Composable
private fun FuseTypePicker(state: AppState) {
    val rig = state.openShow?.rig ?: return
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Fuse type: " + (com.gus.pyroigniter.desktop.catalog.Fuses.byName(rig.fuseName)?.let { "${it.name} · ${it.display}" } ?: "${rig.fuseName} (custom)") + " ▾", fontSize = 12.sp)
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            com.gus.pyroigniter.desktop.catalog.Fuses.all.forEach { t ->
                DropdownMenuItem(text = { Column { Text("${t.name} · ${t.display}"); Text(t.use, color = Muted, fontSize = 11.sp) } }, onClick = {
                    open = false
                    state.edit { it.copy(rig = it.rig.copy(fuseName = t.name, fuseSecondsPerInch = Math.round(t.nominalSPerIn * 1000) / 1000.0)) }
                })
            }
        }
    }
}

/** Pick the igniters this show uses; shows the current each channel gets and whether that's enough. */
@Composable
private fun MatchTypePicker(state: AppState) {
    val rig = state.openShow?.rig ?: return
    var open by remember { mutableStateOf(false) }
    val m = com.gus.pyroigniter.desktop.catalog.Matches.byName(rig.matchType)
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text("Igniters: ${m.name} ▾", fontSize = 12.sp) }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            com.gus.pyroigniter.desktop.catalog.Matches.all.forEach { t ->
                DropdownMenuItem(text = { Column {
                    Text("${t.name} · ${fmtNum(t.ohms)}${if (t.ohmsMax > t.ohms) "–${fmtNum(t.ohmsMax)}" else ""} Ω · all-fire ${fmtNum(t.allFireA)} A")
                    Text(t.note, color = Muted, fontSize = 11.sp)
                } }, onClick = { open = false; state.edit { it.copy(rig = it.rig.copy(matchType = t.name)) } })
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumField(state, "Battery", rig.firingVolts, "V", Modifier.weight(1f)) { v -> state.edit { it.copy(rig = it.rig.copy(firingVolts = v)) } }
        NumField(state, "Box R", rig.boxOhms, "Ω", Modifier.weight(1f)) { v -> state.edit { it.copy(rig = it.rig.copy(boxOhms = v)) } }
        NumField(state, "Leads", rig.leadOhms, "Ω", Modifier.weight(1f)) { v -> state.edit { it.copy(rig = it.rig.copy(leadOhms = v)) } }
    }
    val c = com.gus.pyroigniter.desktop.catalog.Matches.check(m, rig.firingVolts, rig.boxOhms, rig.leadOhms, rig.matchesPerCue)
    Text((if (rig.matchesPerCue > 1) "${rig.matchesPerCue} in series: " else "") + c.text, fontSize = 11.sp,
         color = when (c.verdict) { com.gus.pyroigniter.desktop.catalog.Matches.Verdict.OK -> Green; com.gus.pyroigniter.desktop.catalog.Matches.Verdict.MARGINAL -> Amber; else -> Red })
    Text("Worst case: highest match resistance from the maker's specs. Meter a loop of your firing wire for Leads.", color = Muted, fontSize = 11.sp)
}

@Composable
private fun NumField(state: AppState, label: String, value: Double, suffix: String, modifier: Modifier, onCommit: (Double) -> Unit) =
    CommitField(state, fmtNum(value), { it.toDoubleOrNull()?.let(onCommit) }, modifier = modifier, label = label,
                suffix = suffix.ifEmpty { null }, isValid = { it.toDoubleOrNull()?.let { v -> v >= 0 } == true })
