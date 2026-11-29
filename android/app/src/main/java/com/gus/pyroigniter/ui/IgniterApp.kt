package com.gus.pyroigniter.ui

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
    FIRE("Boxes", AppIcons.Flame), SHOWS("Shows", AppIcons.Sparkle), PLAN("Plan", AppIcons.Plan), PLAY("Play", AppIcons.Play)
}

@Composable
fun IgniterApp(vm: IgniterViewModel, updater: com.gus.pyroigniter.update.AppUpdater, onScan: () -> Unit, onShare: (String, String) -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(Tab.FIRE.ordinal) }

    PyroTheme {
        Column(Modifier.fillMaxSize().background(Bg)) {
            Header(ui, vm, updater, Modifier.statusBarsPadding().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp))
            AnimatedVisibility(ui.dryRun) { DryRunStrip() }
            // While anything is counting down or running, ABORT ALL stays pinned on every tab.
            AnimatedVisibility(ui.anyShowActive, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                LiveBanner(ui, vm::abortAll)
            }
            Crossfade(targetState = Tab.entries[tab], animationSpec = tween(180), label = "tab",
                      modifier = Modifier.weight(1f).fillMaxWidth()) { t ->
                Column(Modifier.fillMaxSize()) {
                    when (t) {
                        Tab.FIRE -> FireTab(ui, vm, onScan)
                        Tab.SHOWS -> ShowsTab(ui, vm, onShare)
                        Tab.PLAN -> PlanTab(ui, vm)
                        Tab.PLAY -> PlayTab(ui, vm)
                    }
                }
            }
            UpdatePrompt(ui, updater)
            StashPrompt(ui, vm)
            HorizontalDivider(color = Color(0xFF22282E))
            NavigationBar(containerColor = Color(0xFF14181C), tonalElevation = 0.dp) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t.ordinal,
                        enabled = !ui.anyShowActive || tab == t.ordinal || t == Tab.PLAY || t == Tab.FIRE,
                        onClick = { tab = t.ordinal },
                        icon = { Icon(t.icon, contentDescription = t.label) },
                        label = { Text(t.label, style = MaterialTheme.typography.labelMedium) },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = Accent.copy(alpha = 0.18f),
                            selectedIconColor = Accent, selectedTextColor = Accent,
                            unselectedIconColor = Muted, unselectedTextColor = Muted,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun DryRunStrip() {
    Row(Modifier.fillMaxWidth().background(DryRunPurple).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("DRY RUN  ·  simulated boxes only — nothing is connected and nothing can fire",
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
                Text("Practise the whole app with pretend boxes. Every checklist passes, " +
                     "shows upload and count down, and channels \"fire\" — all inside the phone.")
                Text("Turning it on disarms and disconnects any real boxes, and scanning is blocked until you turn it off.",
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
private fun Header(ui: UiState, vm: IgniterViewModel, updater: com.gus.pyroigniter.update.AppUpdater, modifier: Modifier) {
    var menu by remember { mutableStateOf(false) }
    var dryDialog by remember { mutableStateOf(false) }
    var updDialog by remember { mutableStateOf(false) }
    val upd by updater.ui.collectAsStateWithLifecycle()
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        LogoMark(32.dp)
        HSpace(10.dp)
        Column(Modifier.weight(1f)) {
            Text("PyroIgniter", style = MaterialTheme.typography.titleLarge, color = Color.White)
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
                    trailingIcon = { Switch(checked = ui.dryRun, onCheckedChange = null) },
                    enabled = !ui.anyShowActive,
                    onClick = { menu = false; dryDialog = true },
                )
                DropdownMenuItem(
                    text = { Text(if (upd.latest != null) "App updates · ${upd.latest!!.version} available" else "App updates (${upd.current})") },
                    onClick = { menu = false; updDialog = true },
                )
            }
        }
    }
    if (dryDialog) DryRunDialog(ui, vm) { dryDialog = false }
    if (updDialog) UpdateSettingsDialog(ui, updater) { updDialog = false }
}
