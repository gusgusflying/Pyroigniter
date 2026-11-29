package com.gus.pyroigniter.ui

import androidx.compose.material3.ButtonDefaults

import androidx.compose.foundation.layout.height

import androidx.compose.foundation.background
import com.gus.pyroigniter.show.Snap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.scale
import androidx.compose.material3.Switch
import androidx.compose.foundation.layout.PaddingValues
import com.gus.pyroigniter.show.VaultItem
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.IgniterViewModel
import com.gus.pyroigniter.UiState
import com.gus.pyroigniter.show.ChannelAssigner
import com.gus.pyroigniter.show.Effect
import com.gus.pyroigniter.show.EffectType
import com.gus.pyroigniter.show.Planner
import com.gus.pyroigniter.show.RigSettings
import com.gus.pyroigniter.show.Severity
import com.gus.pyroigniter.show.Show
import com.gus.pyroigniter.show.copiesOf
import com.gus.pyroigniter.show.withEffect
import kotlin.math.roundToInt

@Composable
fun ShowsTab(ui: UiState, vm: IgniterViewModel, onShare: (String, String) -> Unit) {
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val editing = ui.shows.firstOrNull { it.id == editingId }
    if (editing != null) ShowEditor(editing, ui, vm, onBack = { editingId = null })
    else ShowList(ui, vm, onShare, onEdit = { vm.selectShow(it); editingId = it })
}

// ================================================================ list
@Composable
private fun ShowList(ui: UiState, vm: IgniterViewModel, onShare: (String, String) -> Unit, onEdit: (String) -> Unit) {
    var showImport by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<Show?>(null) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Banner: the same warm banner as the desktop's library
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF3A1A0C), Color(0xFF2A1430), Color(0xFF14181C))))
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            androidx.compose.foundation.Canvas(Modifier.size(48.dp)) { drawBurst(1f) }
            Column(Modifier.weight(1f)) {
                Text("Your shows", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("${ui.shows.size} show${if (ui.shows.size == 1) "" else "s"} · ${ui.shows.sumOf { sh -> sh.effects.map { it.box to it.channel }.distinct().size }} cues",
                     color = Color(0xFFE0C9B8), fontSize = 13.sp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { onEdit(vm.newShow().id) }, modifier = Modifier.weight(1f),
                   colors = ButtonDefaults.buttonColors(containerColor = Flame, contentColor = Color.Black)) { Text("+ New show", fontWeight = FontWeight.Bold) }
            OutlinedButton(onClick = { showImport = true }) { Text("Import") }
        }
        if (ui.shows.isEmpty()) {
            Panel { Text("No shows yet. Create one, drop effects on the timeline, and the planner works out " +
                         "cue times, fuse lengths and how many e-matches you need.", color = Muted) }
        }
        ui.shows.forEach { s ->
            val plan = remember(s) { Planner.plan(s) }
            val selected = s.id == ui.selectedShowId
            var menu by remember { mutableStateOf(false) }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(CardBg)
                       .border(if (selected) 2.dp else 0.dp, if (selected) Flame else Color.Transparent, RoundedCornerShape(14.dp))
                       .clickable { onEdit(s.id) }) {
                ShowCover(s, Modifier.fillMaxWidth().height(92.dp))
                Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(s.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1)
                        Text("${Planner.formatTime(plan.showLengthS)} · ${plan.channelsUsed} cues · ${s.effects.size} effects" +
                             (if (s.rig.boxes > 1) " · ${s.rig.boxes} boxes" else ""), color = Muted, fontSize = 12.sp)
                        MiniTimeline(s, Modifier.fillMaxWidth().height(22.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val warns = plan.issues.count { it.severity == com.gus.pyroigniter.show.Severity.WARNING }
                            StatusPill(when { plan.hasErrors -> "Has errors"; warns > 0 -> "$warns warning${if (warns == 1) "" else "s"}"; else -> "Plan OK" },
                                       when { plan.hasErrors -> Red; warns > 0 -> Amber; else -> Green })
                            if (selected) StatusPill("Plan / Play", Flame)
                        }
                    }
                    Box {
                        AppIconButton(AppIcons.More, "Show menu", tint = Muted) { menu = true }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Use for Plan / Play") }, onClick = { vm.selectShow(s.id); menu = false })
                            DropdownMenuItem(text = { Text("Duplicate") }, onClick = { vm.duplicateShow(s.id); menu = false })
                            DropdownMenuItem(text = { Text("Export / share") }, onClick = {
                                vm.exportShow(s.id)?.let { onShare(s.name, it) }; menu = false })
                            DropdownMenuItem(text = { Text("Delete", color = Red) }, onClick = { confirmDelete = s; menu = false })
                        }
                    }
                }
            }
        }
    }

    if (showImport) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showImport = false },
            title = { Text("Import show") },
            text = {
                OutlinedTextField(text, { text = it }, label = { Text("Paste show JSON") },
                                  modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp))
            },
            confirmButton = { TextButton(onClick = { vm.importShow(text); showImport = false }) { Text("Import") } },
            dismissButton = { TextButton(onClick = { showImport = false }) { Text("Cancel") } },
        )
    }
    confirmDelete?.let { s ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete “${s.name}”?") },
            text = { Text("This can't be undone.") },
            confirmButton = { TextButton(onClick = { vm.deleteShow(s.id); confirmDelete = null }) { Text("Delete", color = Red) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

// ============================================================== editor
private val ZOOMS = listOf(6f, 12f, 24f, 48f, 96f)   // dp per second
private enum class EditorPage(val label: String) { EFFECTS("Effects"), TIMELINE("Timeline") }

private fun round1(d: Double) = (d * 10).roundToInt() / 10.0

private fun nextFreeSlot(show: Show): Pair<Int, Int> {
    val used = show.effects.map { it.box to it.channel }.toSet()
    return (1..show.rig.boxes).flatMap { b -> (1..show.rig.boardChannels).map { b to it } }.firstOrNull { it !in used } ?: (1 to 1)
}

private fun defaultCursor(show: Show) = show.effects.maxOfOrNull { round1(it.effectTimeS + it.durationS) } ?: 0.0

@Composable
private fun ShowEditor(show: Show, ui: UiState, vm: IgniterViewModel, onBack: () -> Unit) {
    var pageName by rememberSaveable(show.id) {
        mutableStateOf(if (show.effects.isEmpty() && ui.vault.isEmpty()) EditorPage.EFFECTS.name else EditorPage.TIMELINE.name)
    }
    val page = EditorPage.valueOf(pageName)
    var editRig by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var name by remember(show.id) { mutableStateOf(show.name) }
    var zoomIdx by remember { mutableStateOf(2) }
    var renaming by remember { mutableStateOf(false) }
    var cursor by rememberSaveable(show.id) { mutableStateOf(defaultCursor(show)) }
    var itemSheet by remember { mutableStateOf<VaultItem?>(null) }
    var itemIsNew by remember { mutableStateOf(false) }
    var placementId by remember { mutableStateOf<String?>(null) }
    val history = remember(show.id) { mutableStateListOf<Show>() }

    fun save(s: Show) {
        history.add(show); if (history.size > 30) history.removeAt(0)
        vm.saveShow(s)
    }
    fun undo() { history.removeLastOrNull()?.let { vm.saveShow(it); name = it.name } }
    fun put(e: Effect) = save(show.withEffect(e))
    fun place(item: VaultItem, at: Double) {
        val slot = nextFreeSlot(show)
        val t = round1(at.coerceAtLeast(0.0))
        save(show.copy(effects = show.effects + item.place(t, slot.first, slot.second)))
        cursor = round1(t + item.durationS)
    }

    // ---- drag from the vault tray onto the timeline
    var dragItem by remember { mutableStateOf<VaultItem?>(null) }
    var dragPos by remember { mutableStateOf(Offset.Zero) }          // root coords
    var rootOffset by remember { mutableStateOf(Offset.Zero) }
    val geo = remember { arrayOfNulls<TimelineGeometry>(1) }
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    fun dropTime(): Double? = geo[0]?.takeIf { dragItem != null && it.visible.contains(dragPos) }?.let { g ->
        // snap threshold ≈ 28 dp on screen, whatever the zoom
        val thresholdS = 28f * density / g.pxPerSec
        Snap.snap(show.effects, g.timeAt(dragPos.x), null, thresholdS.toDouble(), ui.snap)
    }
    val dropT = dropTime()

    Box(Modifier.fillMaxSize().onGloballyPositioned { rootOffset = it.positionInRoot() }) {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 4.dp),
               verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // one compact bar: back · show name · page switch · undo · menu
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIconButton(AppIcons.Back, "Back to shows") { onBack() }
                Text(show.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1,
                     overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).clickable { renaming = true })
                AppIconButton(AppIcons.Undo, "Undo", enabled = history.isNotEmpty()) { undo() }
                Box {
                    AppIconButton(AppIcons.More, "Show options") { menu = true }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Rename show") }, onClick = { menu = false; renaming = true })
                        DropdownMenuItem(text = { Text("Rig settings (boxes, fuse, matches)") },
                                         onClick = { menu = false; editRig = true })
                        DropdownMenuItem(
                            text = { Text(if (show.rig.autoChannels) "Pick channels manually" else "Assign channels automatically") },
                            onClick = { menu = false; save(show.copy(rig = show.rig.copy(autoChannels = !show.rig.autoChannels))) },
                        )
                        if (!show.rig.autoChannels) DropdownMenuItem(
                            text = { Text("Auto-assign once (keeps manual mode)") },
                            onClick = { menu = false; save(ChannelAssigner.assign(show)) },
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EditorPage.entries.forEach { p ->
                    val label = if (p == EditorPage.EFFECTS) "${p.label} (${ui.vault.size})" else "${p.label} (${show.effects.size})"
                    Chip(label, page == p) { pageName = p.name }
                }
            }

            when (page) {
                EditorPage.EFFECTS -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                                             verticalArrangement = Arrangement.spacedBy(12.dp)) { EffectsPage(ui, show, vm,
                    onNew = { itemIsNew = true; itemSheet = VaultItem() },
                    onOpen = { itemIsNew = false; itemSheet = it },
                    onAddToTimeline = { place(it, cursor) }); Spacer(Modifier.size(16.dp)) }
                EditorPage.TIMELINE -> TimelinePage(Modifier.weight(1f),
                    ui, show, zoomIdx, cursor, dropT,
                    onZoom = { zoomIdx = it },
                    onTapEffect = { placementId = it },
                    onTapEmpty = { cursor = it },
                    onMove = { id, t -> show.effects.firstOrNull { it.id == id }?.let { put(it.copy(effectTimeS = t)) } },
                    onGeometry = { geo[0] = it },
                    onPlace = { place(it, cursor) },
                    onDragStart = { item, at -> dragItem = item; dragPos = at },
                    onDragMove = { d -> dragPos += d },
                    onDragEnd = {
                        val item = dragItem; val t = dropTime()
                        dragItem = null
                        if (item != null && t != null) place(item, t)
                    },
                    onDragCancel = { dragItem = null },
                    onGoToEffects = { pageName = EditorPage.EFFECTS.name },
                    onSnap = vm::setSnap,
                )
            }
        }

        // the card under your finger while dragging
        dragItem?.let { item ->
            Box(
                Modifier
                    .offset { IntOffset((dragPos.x - rootOffset.x - 50.dp.toPx()).roundToInt(),
                                        (dragPos.y - rootOffset.y - 64.dp.toPx()).roundToInt()) }
                    .clip(RoundedCornerShape(10.dp)).background(if (dropT != null) Amber else Color(0xFF444A50))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(item.name + (dropT?.let { "  @ ${Planner.formatTime(it)}" } ?: "  — drop on the timeline"),
                     color = if (dropT != null) Color.Black else Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }

    itemSheet?.let { item ->
        ItemSheet(
            initial = item, isNew = itemIsNew, uses = if (itemIsNew) 0 else vm.usesOf(item.id),
            onDismiss = { itemSheet = null },
            onSave = { vm.saveVaultItem(it); itemSheet = null },
            onDelete = { vm.deleteVaultItem(item.id); itemSheet = null },
        )
    }
    placementId?.let { id ->
        val e = show.effects.firstOrNull { it.id == id }
        if (e != null) PlacementSheet(
            e = e, show = show,
            onDismiss = { placementId = null },
            onSave = { put(it); placementId = null },
            onDelete = { save(show.copy(effects = show.effects.filterNot { it.id == id })); placementId = null },
            onPlaceAnother = { upd ->
                val item = ui.vault.firstOrNull { it.id == upd.itemId } ?: VaultItem.from(upd)
                val slot = nextFreeSlot(show.withEffect(upd))
                save(show.withEffect(upd).let { s -> s.copy(effects = s.effects + item.place(round1(upd.effectTimeS + upd.durationS), slot.first, slot.second)) })
                placementId = null
            },
            onEditItem = {
                placementId = null
                itemIsNew = false
                itemSheet = ui.vault.firstOrNull { it.id == e.itemId } ?: VaultItem.from(e)
            },
        )
    }
    if (renaming) {
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Show name") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = { vm.saveShow(show.copy(name = name.ifBlank { show.name })); renaming = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
    if (editRig) RigDialog(show.rig, onDismiss = { editRig = false }, onSave = { save(show.copy(rig = it)); editRig = false })
}

// ------------------------------------------------------------- effects page
@Composable
private fun EffectsPage(ui: UiState, show: Show, vm: IgniterViewModel,
                        onNew: () -> Unit, onOpen: (VaultItem) -> Unit, onAddToTimeline: (VaultItem) -> Unit) {
    Panel {
        SectionTitle("Your effects")
        Text("Set up each product once: its type, how long its own fuse burns before it goes off, and how long " +
             "it lasts. Then place it on the Timeline as many times as you like. Changing it here changes every " +
             "placement, in every show.", color = Muted, fontSize = 13.sp)
    }
    Button(onClick = onNew, modifier = Modifier.fillMaxWidth()) { Text("+ New effect") }
    if (ui.vault.isEmpty()) Text("Your vault is empty.", color = Muted)
    ui.vault.forEach { item ->
        val here = show.effects.count { it.itemId == item.id }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CardBg).clickable { onOpen(item) }
                .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TypeBadge(item.type)
            HSpace(12.dp)
            Column(Modifier.weight(1f)) {
                Text(item.name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text("${item.type.label} · fuse ${fmtNum(item.builtInDelayS)} s · lasts ${fmtNum(item.durationS)} s",
                     color = Muted, fontSize = 12.sp, maxLines = 1)
                if (here > 0) Text("on this timeline ×$here", color = Accent, fontSize = 11.sp)
            }
            TextButton(onClick = { onAddToTimeline(item) }) { Text("+ Timeline") }
        }
    }
}

@Composable
private fun TypeBadge(type: EffectType, size: androidx.compose.ui.unit.Dp = 36.dp) {
    val (abbr, col) = when (type) {
        EffectType.CAKE -> "CK" to Color(0xFFFF7043); EffectType.SHELL -> "SH" to Color(0xFFAB47BC)
        EffectType.FOUNTAIN -> "FT" to Color(0xFFFFCA28); EffectType.MINE -> "MN" to Color(0xFF26C6DA)
        EffectType.COMET -> "CM" to Color(0xFF42A5F5); EffectType.WHEEL -> "WH" to Color(0xFF66BB6A)
        EffectType.OTHER -> "FX" to Color(0xFF90A4AE)
    }
    Box(Modifier.size(size).clip(CircleShape).background(col.copy(alpha = 0.18f))
            .border(1.5.dp, col.copy(alpha = 0.7f), CircleShape), contentAlignment = Alignment.Center) {
        Text(abbr, color = col, fontWeight = FontWeight.Black, fontSize = (size.value * 0.34f).sp)
    }
}

// ------------------------------------------------------------- timeline page
@Composable
private fun TimelinePage(
    modifier: Modifier,
    ui: UiState, show: Show, zoomIdx: Int, cursor: Double, dropT: Double?,
    onZoom: (Int) -> Unit, onTapEffect: (String) -> Unit, onTapEmpty: (Double) -> Unit,
    onMove: (String, Double) -> Unit, onGeometry: (TimelineGeometry) -> Unit,
    onPlace: (VaultItem) -> Unit,
    onDragStart: (VaultItem, Offset) -> Unit, onDragMove: (Offset) -> Unit, onDragEnd: () -> Unit, onDragCancel: () -> Unit,
    onGoToEffects: () -> Unit, onSnap: (Boolean) -> Unit,
) {
    val plan = remember(show) { Planner.plan(show) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // slim toolbar: length · snap · zoom
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${Planner.formatTime(plan.showLengthS)} · ${plan.channelsUsed} cues", color = Muted, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            Text("Snap", color = if (ui.snap) Color.White else Muted, fontSize = 13.sp)
            HSpace(4.dp)
            Switch(checked = ui.snap, onCheckedChange = onSnap, modifier = Modifier.scale(0.8f))
            HSpace(6.dp)
            Chip("−", false, enabled = zoomIdx > 0) { onZoom(zoomIdx - 1) }
            HSpace(4.dp)
            Chip("+", false, enabled = zoomIdx < ZOOMS.lastIndex) { onZoom(zoomIdx + 1) }
        }
        plan.issues.filter { it.severity != Severity.INFO }.let { iss ->
            if (iss.isNotEmpty()) Text((if (iss.any { it.severity == Severity.ERROR }) "⛔ " else "⚠ ") + iss.first().message +
                                       if (iss.size > 1) "  (+${iss.size - 1} more on Plan)" else "",
                                       color = if (iss.any { it.severity == Severity.ERROR }) Red else Amber,
                                       fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }

        EditableTimeline(show, ZOOMS[zoomIdx], ui.snap, cursor, dropT, onTapEffect, onTapEmpty, onMove, onGeometry,
                         modifier = Modifier.weight(1f))

        // effects tray
        if (ui.vault.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("No effects yet.", color = Muted, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = onGoToEffects) { Text("Set up effects") }
            }
        } else {
            Text("Tap to add at the blue cursor · long-press and drag onto the timeline", color = Muted, fontSize = 11.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ui.vault.forEach { item ->
                    VaultCard(item, onTap = { onPlace(item) }, onDragStart = { at -> onDragStart(item, at) },
                              onDragMove = onDragMove, onDragEnd = onDragEnd, onDragCancel = onDragCancel)
                }
            }
        }
    }
}

@Composable
private fun VaultCard(item: VaultItem, onTap: () -> Unit, onDragStart: (Offset) -> Unit,
                      onDragMove: (Offset) -> Unit, onDragEnd: () -> Unit, onDragCancel: () -> Unit) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val start by rememberUpdatedState(onDragStart)
    val move by rememberUpdatedState(onDragMove)
    val end by rememberUpdatedState(onDragEnd)
    val cancel by rememberUpdatedState(onDragCancel)
    Row(
        Modifier.onGloballyPositioned { origin = it.positionInRoot() }
            .clip(RoundedCornerShape(50)).background(Color(0xFF242A30))
            .border(1.dp, Color(0xFF353C44), RoundedCornerShape(50))
            .pointerInput(item.id) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { o -> start(origin + o) },
                    onDrag = { change, amount -> change.consume(); move(amount) },
                    onDragEnd = { end() },
                    onDragCancel = { cancel() },
                )
            }
            .clickable(onClick = onTap)
            .padding(start = 4.dp, end = 14.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TypeBadge(item.type, 30.dp)
        HSpace(6.dp)
        Text(item.name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1)
    }
}

@Composable
private fun EffectRow(show: Show, e: Effect, onOpen: () -> Unit, onNudge: (Double) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CardBg).clickable(onClick = onOpen)
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(channelColor(e.channel)), contentAlignment = Alignment.Center) {
            Text(if (show.rig.boxes > 1) "${e.box}·${e.channel}" else "${e.channel}", color = Color.Black,
                 fontWeight = FontWeight.Bold, fontSize = if (show.rig.boxes > 1) 11.sp else 14.sp)
        }
        HSpace(12.dp)
        Column(Modifier.weight(1f)) {
            Text(e.name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text("${Planner.formatTime(e.effectTimeS)} · ${e.type.label} · ${fmtNum(e.durationS)} s",
                 color = Muted, fontSize = 12.sp, maxLines = 1)
        }
        TextButton(onClick = { onNudge(-1.0) }) { Text("−1s") }
        TextButton(onClick = { onNudge(1.0) }) { Text("+1s") }
    }
}

// ============================================================== sheets
/** Vault item: the product's own settings, shared by every placement. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ItemSheet(initial: VaultItem, isNew: Boolean, uses: Int,
                      onDismiss: () -> Unit, onSave: (VaultItem) -> Unit, onDelete: () -> Unit) {
    var it by remember(initial.id) { mutableStateOf(initial) }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = CardBg) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)
                .navigationBarsPadding().imePadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(if (isNew) "New effect" else "Edit effect", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            if (uses > 0) Text("🔗 Placed $uses× in your shows — changes apply to every one.", color = Accent, fontSize = 13.sp)
            OutlinedTextField(it.name, { v -> it = it.copy(name = v) }, label = { Text("Name / product") },
                              singleLine = true, modifier = Modifier.fillMaxWidth())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                EffectType.entries.forEach { t -> Chip(t.label, it.type == t) { it = it.copy(type = t) } }
            }
            Stepper("Its own fuse (light → effect)", it.builtInDelayS, step = 0.5, min = 0.0,
                    presets = listOf(2.0, 3.0, 5.0, 8.0)) { v -> it = it.copy(builtInDelayS = v) }
            Stepper("Effect lasts", it.durationS, step = 1.0, min = 0.5,
                    presets = listOf(5.0, 10.0, 20.0, 30.0, 60.0)) { v -> it = it.copy(durationS = v) }
            Text("Time the fuse on a spare of the same product — it sets how early the box has to fire.",
                 color = Muted, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!isNew) TextButton(onClick = onDelete) { Text("Remove from vault", color = Red) }
                Spacer(Modifier.weight(1f))
                Button(onClick = { onSave(it) }, enabled = it.name.isNotBlank()) { Text("Save") }
            }
            if (!isNew && uses > 0) Text("Removing it from the vault leaves the placements already in your shows.",
                                         color = Muted, fontSize = 11.sp)
            Spacer(Modifier.size(12.dp))
        }
    }
}

/** One placement on the timeline: when it goes off (and where, in manual mode). */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PlacementSheet(
    e: Effect, show: Show, onDismiss: () -> Unit, onSave: (Effect) -> Unit, onDelete: () -> Unit,
    onPlaceAnother: (Effect) -> Unit, onEditItem: () -> Unit,
) {
    var cur by remember(e.id) { mutableStateOf(e) }
    var timeText by remember(e.id) { mutableStateOf(fmtClock(e.effectTimeS)) }
    val rig = show.rig
    val others = show.effects.filterNot { it.id == e.id }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    fun setTime(t: Double) { val v = round1(t.coerceAtLeast(0.0)); cur = cur.copy(effectTimeS = v); timeText = fmtClock(v) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = CardBg) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)
                .navigationBarsPadding().imePadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TypeBadge(e.type); HSpace(10.dp)
                Column(Modifier.weight(1f)) {
                    Text(e.name, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("${e.type.label} · fuse ${fmtNum(e.builtInDelayS)} s · lasts ${fmtNum(e.durationS)} s",
                         color = Muted, fontSize = 12.sp)
                }
                TextButton(onClick = onEditItem) { Text("Edit effect") }
            }

            SectionTitle("Goes off at")
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(timeText, { timeText = it; parseTime(it)?.let { v -> cur = cur.copy(effectTimeS = v) } },
                                  singleLine = true, isError = parseTime(timeText) == null, modifier = Modifier.width(120.dp))
                HSpace(8.dp)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("−1", false) { setTime(cur.effectTimeS - 1) }
                    Chip("−.1", false) { setTime(cur.effectTimeS - 0.1) }
                    Chip("+.1", false) { setTime(cur.effectTimeS + 0.1) }
                    Chip("+1", false) { setTime(cur.effectTimeS + 1) }
                }
            }
            val prev = others.filter { it.effectTimeS <= cur.effectTimeS }.maxByOrNull { it.effectTimeS }
                ?: others.maxByOrNull { it.effectTimeS }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (prev != null) {
                    Chip("With “${prev.name.take(12)}”", false) { setTime(prev.effectTimeS) }
                    Chip("After it ends", false) { setTime(prev.effectTimeS + prev.durationS) }
                }
                Chip("0:00", false) { setTime(0.0) }
            }

            if (rig.autoChannels) {
                Text("Wired to " + (if (rig.boxes > 1) "Box ${cur.box}, " else "") + "channel ${cur.channel} " +
                     "(automatic — ⋮ menu → Pick channels manually to change).", color = Muted, fontSize = 13.sp)
            } else {
                if (rig.boxes > 1) {
                    SectionTitle("Box")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (1..rig.boxes).forEach { b -> Chip("Box $b", cur.box == b) { cur = cur.copy(box = b) } }
                    }
                }
                SectionTitle("Channel")
                val usedHere = others.filter { it.box == cur.box }.groupBy { it.channel }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    (1..rig.boardChannels).forEach { ch ->
                        val sel = cur.channel == ch
                        val taken = usedHere[ch]
                        Box(
                            Modifier.size(52.dp).clip(RoundedCornerShape(10.dp))
                                .background(if (sel) channelColor(ch) else Color(0xFF242A30))
                                .border(2.dp, if (sel) Color.White else if (taken != null) channelColor(ch).copy(alpha = 0.6f)
                                              else Color(0xFF353C44), RoundedCornerShape(10.dp))
                                .clickable { cur = cur.copy(channel = ch) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("$ch", color = if (sel) Color.Black else Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                                if (taken != null) Text("${taken.size} on", color = if (sel) Color.Black else Muted, fontSize = 9.sp)
                            }
                        }
                    }
                }
                usedHere[cur.channel]?.let { t ->
                    Text("Shares ch ${cur.channel} with ${t.joinToString { "“${it.name}”" }} — the planner chains them with delay fuse.",
                         color = Amber, fontSize = 12.sp)
                }
            }

            val valid = parseTime(timeText) != null
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDelete) { Text("Remove", color = Red) }
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = { onPlaceAnother(cur) }, enabled = valid) { Text("+ Another after") }
                Button(onClick = { onSave(cur) }, enabled = valid) { Text("Save") }
            }
            Spacer(Modifier.size(12.dp))
        }
    }
}

@Composable
private fun Stepper(label: String, value: Double, step: Double, min: Double, presets: List<Double>, onChange: (Double) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Chip("−", false, enabled = value - step >= min) { onChange(maxOf(min, value - step)) }
            Text("${fmtNum(value)} s", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp,
                 modifier = Modifier.padding(horizontal = 10.dp))
            Chip("+", false) { onChange(value + step) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            presets.forEach { p -> Chip("${fmtNum(p)} s", value == p) { onChange(p) } }
        }
    }
}

private fun fmtClock(s: Double): String {
    if (s < 0) return fmtNum(s)
    val m = (s / 60).toInt(); val sec = s - m * 60
    return if (m == 0) fmtNum(s) else "$m:" + (if (sec < 10) "0" else "") + fmtNum(round1(sec))
}

// ============================================================== rig
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RigDialog(initial: RigSettings, onDismiss: () -> Unit, onSave: (RigSettings) -> Unit) {
    var fuseName by remember { mutableStateOf(initial.fuseName) }
    var spi by remember { mutableStateOf(fmtNum(initial.fuseSecondsPerInch)) }
    var splice by remember { mutableStateOf(fmtNum(initial.spliceAllowanceIn)) }
    var spare by remember { mutableStateOf(initial.fuseSparePercent.toString()) }
    var mpc by remember { mutableStateOf(initial.matchesPerCue.toString()) }
    var spareM by remember { mutableStateOf(initial.spareMatches.toString()) }
    var ch by remember { mutableStateOf(initial.boardChannels) }
    var boxes by remember { mutableStateOf(initial.boxes) }

    val spiV = spi.toDoubleOrNull()?.takeIf { it > 0 }
    val spliceV = splice.toDoubleOrNull()?.takeIf { it >= 0 }
    val spareV = spare.toIntOrNull()?.takeIf { it in 0..200 }
    val mpcV = mpc.toIntOrNull()?.takeIf { it in 1..4 }
    val spareMV = spareM.toIntOrNull()?.takeIf { it in 0..100 }
    val valid = spiV != null && spliceV != null && spareV != null && mpcV != null && spareMV != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rig settings") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Firing boxes in this show", color = Muted, fontSize = 12.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..6).forEach { n -> Chip("$n", boxes == n) { boxes = n } }
                }
                Text("Channels per box", color = Muted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(8, 16).forEach { n -> Chip("$n", ch == n) { ch = n } }
                }
                OutlinedTextField(fuseName, { fuseName = it }, label = { Text("Delay fuse name") }, singleLine = true,
                                  modifier = Modifier.fillMaxWidth())
                NumberField("Burn rate", spi, { spi = it }, Modifier.fillMaxWidth(), suffix = "s / inch", isError = spiV == null)
                spiV?.let { Text("= ${fmtNum(it * 12)} s per foot. Burn-test 12 in of YOUR roll — rates vary by batch, " +
                                 "humidity and temperature.", color = Muted, fontSize = 12.sp) }
                NumberField("Splice allowance per chain", splice, { splice = it }, Modifier.fillMaxWidth(), suffix = "in", isError = spliceV == null)
                NumberField("Spare fuse", spare, { spare = it }, Modifier.fillMaxWidth(), suffix = "%", isError = spareV == null)
                NumberField("E-matches per cue (1–4)", mpc, { mpc = it }, Modifier.fillMaxWidth(), isError = mpcV == null)
                NumberField("Spare e-matches", spareM, { spareM = it }, Modifier.fillMaxWidth(), isError = spareMV == null)
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                onSave(RigSettings(fuseName.ifBlank { "Fuse" }, spiV!!, spliceV!!, spareV!!, mpcV!!, spareMV!!, ch, boxes,
                                   autoChannels = initial.autoChannels))
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}


/** Cover art drawn from the show itself (same as the desktop): one burst per product, in its channel colour. */
@Composable
private fun ShowCover(s: Show, modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier) {
        val seed = s.id.hashCode()
        val hue = ((seed ushr 3) % 360).toFloat().let { if (it < 0) it + 360 else it }
        drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.hsv(hue, 0.55f, 0.22f), Color(0xFF0D0F12))))
        val rnd = java.util.Random(seed.toLong())
        repeat(26) { drawCircle(Color.White.copy(alpha = 0.25f + rnd.nextFloat() * 0.4f), 0.8f + rnd.nextFloat() * 1.5f, Offset(rnd.nextFloat() * size.width, rnd.nextFloat() * size.height * 0.8f)) }
        val items = s.effects.distinctBy { it.itemId }.take(6).ifEmpty { listOf(Effect(channel = 1)) }
        items.forEachIndexed { i, e ->
            val cx = size.width * (0.12f + 0.76f * ((i + 0.5f) / items.size)) + (rnd.nextFloat() - 0.5f) * 40f
            val cy = size.height * (0.30f + rnd.nextFloat() * 0.35f)
            val r = size.height * (0.16f + rnd.nextFloat() * 0.16f)
            val col = channelColor(e.channel)
            drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(col.copy(alpha = 0.35f), Color.Transparent), Offset(cx, cy), r * 1.4f), r * 1.4f, Offset(cx, cy))
            for (k in 0 until 14) {
                val a = (k * 2 * Math.PI / 14) + i
                val dx = Math.cos(a).toFloat(); val dy = Math.sin(a).toFloat()
                drawLine(col.copy(alpha = 0.85f), Offset(cx + dx * r * 0.25f, cy + dy * r * 0.25f), Offset(cx + dx * r, cy + dy * r), strokeWidth = 3f)
                drawCircle(Color.White.copy(alpha = 0.8f), 3f, Offset(cx + dx * r * 1.05f, cy + dy * r * 1.05f))
            }
            drawCircle(Color.White.copy(alpha = 0.9f), r * 0.10f, Offset(cx, cy))
        }
    }
}

@Composable
private fun MiniTimeline(s: Show, modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier.clip(RoundedCornerShape(4.dp)).background(Bg)) {
        val end = (s.effects.maxOfOrNull { it.effectTimeS + it.durationS } ?: 0.0).coerceAtLeast(10.0)
        s.effects.forEach { e ->
            val x0 = (e.effectTimeS / end * size.width).toFloat()
            val w = (e.durationS / end * size.width).toFloat().coerceAtLeast(3f)
            val y = ((e.channel - 1) % 4) * size.height / 4
            drawRect(channelColor(e.channel).copy(alpha = 0.85f), Offset(x0, y), androidx.compose.ui.geometry.Size(w, size.height / 4 - 1))
        }
    }
}
