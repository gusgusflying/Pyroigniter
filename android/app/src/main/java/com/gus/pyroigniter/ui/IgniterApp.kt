package com.gus.pyroigniter.ui

import androidx.compose.runtime.LaunchedEffect

import androidx.compose.ui.text.withStyle

import androidx.compose.foundation.layout.size

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gus.pyroigniter.IgniterViewModel
import com.gus.pyroigniter.UiState

private enum class Tab(val label: String, val icon: ImageVector) {
    FIRE("Fire", AppIcons.Flame), SHOWS("Shows", AppIcons.Sparkle), PLAN("Plan", AppIcons.Plan), PLAY("Play", AppIcons.Play);
    /** Fire is red, the show side is flame orange: the desktop's tab colours. */
    val color get() = if (this == FIRE) Red else Flame
}

@Composable
fun IgniterApp(vm: IgniterViewModel, store: com.gus.pyroigniter.StoreHooks, onScan: () -> Unit, onShare: (String, String) -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(Tab.FIRE.ordinal) }
    var fireOverlayFor by rememberSaveable { mutableStateOf<String?>(null) }

    PyroTheme {
      Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().background(Bg)) {
            Header(ui, vm, store, Modifier
                .background(androidx.compose.ui.graphics.Brush.horizontalGradient(when {
                    ui.anyLive || ui.anyShowActive -> listOf(Color(0xFF4A1515), Color(0xFF1A0D0D))
                    else -> listOf(Color(0xFF1C1410), Color(0xFF0B0D0F))
                }))
                .statusBarsPadding().padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp))
            AnimatedVisibility(ui.dryRun) { DryRunStrip() }
            // While anything is counting down or running, ABORT ALL stays pinned on every tab.
            AnimatedVisibility(ui.anyShowActive, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                LiveBanner(ui, vm::abortAll)
            }
            Crossfade(targetState = Tab.entries[tab], animationSpec = tween(180), label = "tab",
                      modifier = Modifier.weight(1f).fillMaxWidth()) { t ->
                Column(Modifier.fillMaxSize()) {
                    when (t) {
                        Tab.FIRE -> FireTab(ui, vm, onScan, openOverlay = { fireOverlayFor = it })
                        Tab.SHOWS -> ShowsTab(ui, vm, onShare)
                        Tab.PLAN -> PlanTab(ui, vm)
                        Tab.PLAY -> PlayTab(ui, vm)
                    }
                }
            }
            store.Prompt(ui)
            StashPrompt(ui, vm)
            HorizontalDivider(color = Line)
            NavigationBar(containerColor = Color(0xFF0B0D0F), tonalElevation = 0.dp) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t.ordinal,
                        enabled = !ui.anyShowActive || tab == t.ordinal || t == Tab.PLAY || t == Tab.FIRE,
                        onClick = { tab = t.ordinal },
                        icon = { Icon(t.icon, contentDescription = t.label) },
                        label = { Text(t.label, style = MaterialTheme.typography.labelMedium) },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = t.color.copy(alpha = 0.2f),
                            selectedIconColor = t.color, selectedTextColor = t.color,
                            unselectedIconColor = Muted, unselectedTextColor = Muted,
                        ),
                    )
                }
            }
        }
        // Fire overlay: over everything, including the header and the tabs.
        fireOverlayFor?.let { a ->
            val b = ui.boxes.firstOrNull { it.address == a }
            if (b == null || ui.anyShowActive) LaunchedEffect(a) { fireOverlayFor = null }
            else FireOverlay(ui, b, vm, onClose = { fireOverlayFor = null })
        }
      }
    }
}

@Composable
private fun DryRunStrip() {
    Row(Modifier.fillMaxWidth().background(DryRunPurple).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("DRY RUN · simulated boxes",
             color = Color.White, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun DryRunDialog(ui: UiState, vm: IgniterViewModel, onClose: () -> Unit) {
    var boxes by remember { mutableIntStateOf(ui.dryRunBoxes) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Dry run mode") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Pretend boxes inside the phone. Nothing real fires.")
                Text("Disconnects real boxes.",
                     color = Muted, fontSize = 13.sp)
                Text("Simulated boxes", color = Muted, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (1..4).forEach { n -> Chip("$n", boxes == n, enabled = !ui.anyShowActive) { boxes = n } }
                }
            }
        },
        confirmButton = {
            if (ui.dryRun) {
                TextButton(enabled = !ui.anyShowActive, onClick = { vm.setDryRun(true, boxes); onClose() }) { Text("Restart") }
            }
            TextButton(enabled = !ui.anyShowActive, onClick = { vm.setDryRun(!ui.dryRun, boxes); onClose() }) {
                Text(if (ui.dryRun) "Turn off" else "Turn on")
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

@Composable
private fun Header(ui: UiState, vm: IgniterViewModel, store: com.gus.pyroigniter.StoreHooks, modifier: Modifier) {
    var menu by remember { mutableStateOf(false) }
    var dryDialog by remember { mutableStateOf(false) }
    var help by remember { mutableStateOf(false) }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.Canvas(Modifier.size(30.dp)) { drawBurst(1f) }
        HSpace(10.dp)
        Column(Modifier.weight(1f)) {
            Text(androidx.compose.ui.text.buildAnnotatedString {
                withStyle(androidx.compose.ui.text.SpanStyle(color = Color.White)) { append("Pyro") }
                withStyle(androidx.compose.ui.text.SpanStyle(color = Flame)) { append("Igniter") }
            }, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            val c = ui.connectedBoxes
            val (txt, col) = when {
                ui.anyShowActive -> "SHOW LIVE" to Red
                ui.dryRun && c.isNotEmpty() -> "DRY RUN · ${c.size} simulated box(es)" to DryRunLight
                c.isEmpty() && ui.boxes.isNotEmpty() -> "Connecting…" to Amber
                c.isEmpty() -> (if (ui.scanning) "Scanning…" else "No boxes connected") to (if (ui.scanning) Amber else Muted)
                c.any { !it.statusFresh } -> "${c.size} box(es) · NO STATUS from ${c.filter { !it.statusFresh }.joinToString { it.label }}" to Red
                ui.anyLive -> "${c.size} box(es) · ARMED" to Red
                else -> "${c.size} box(es) connected · all SAFE" to Green
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(true, col)
                HSpace(6.dp)
                Text(txt, color = col, style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
        }
        if (ui.dryRun) { Badge("DRY RUN", Amber); HSpace(6.dp) }
        Badge(if (ui.safetyOn) "SAFETY ON" else "SAFETY OFF", if (ui.safetyOn) Green else Red)
        Box {
            AppIconButton(AppIcons.More, "Menu") { menu = true }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("Voice & sounds") },
                    trailingIcon = { Switch(checked = ui.sounds, onCheckedChange = null) },
                    onClick = { vm.setSounds(!ui.sounds) },
                )
                DropdownMenuItem(
                    text = { Text("Advanced mode (music + timing sync)") },
                    trailingIcon = { Switch(checked = ui.advanced, onCheckedChange = null) },
                    enabled = !ui.anyShowActive,
                    onClick = { vm.setAdvanced(!ui.advanced) },
                )
                DropdownMenuItem(
                    text = { Text("Dry run mode") },
                    // On: opens the setup dialog (how many pretend boxes). Off: one tap, straight away.
                    trailingIcon = { Switch(checked = ui.dryRun, enabled = !ui.anyShowActive,
                                            onCheckedChange = { on -> menu = false; if (on) dryDialog = true else vm.setDryRun(false) }) },
                    enabled = !ui.anyShowActive,
                    onClick = { menu = false; dryDialog = true },
                )
                store.MenuItems { menu = false }
                DropdownMenuItem(text = { Text("Help") }, onClick = { menu = false; help = true })
            }
        }
    }
    if (dryDialog) DryRunDialog(ui, vm) { dryDialog = false }
    if (help) HelpScreen { help = false }
    store.Dialogs(ui)
}
