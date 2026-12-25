package com.gus.pyroigniter.desktop.ui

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.desktop.AppState
import com.gus.pyroigniter.desktop.FileDialogs
import com.gus.pyroigniter.desktop.SettingsSection
import com.gus.pyroigniter.desktop.fire.PanelTab
import com.gus.pyroigniter.desktop.firmware.Bundle
import com.gus.pyroigniter.desktop.firmware.DevKind

// ===================================================================== Connect tab
// ===================================================================== Settings tab
@Composable
fun SettingsTab(state: AppState) {
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.width(210.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SettingsSection.entries.forEach { s ->
                val on = state.settingsSection == s
                val badge = when (s) {
                    SettingsSection.FIRMWARE -> state.firmware.updateCount.takeIf { it > 0 }?.let { " ⬆$it" } ?: state.firmware.feed.online?.let { " ⬆" }
                    SettingsSection.APP -> (state.appUpdates.available ?: state.appUpdates.online)?.let { " ⬆" }
                    SettingsSection.TESTING -> if (state.fire.testMode || state.fire.simulated) " ●" else null
                    else -> null
                } ?: ""
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (on) Accent.copy(alpha = 0.2f) else CardBg)
                        .border(1.dp, if (on) Accent else Color.Transparent, RoundedCornerShape(8.dp))
                        .clickable { state.settingsSection = s }.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Text(s.label + badge, color = if (badge.isNotEmpty()) Amber else Color.White, fontSize = 14.sp,
                         fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (state.settingsSection) {
                SettingsSection.FIRMWARE -> FirmwarePanel(state)
                SettingsSection.APP -> AppUpdatePanel(state)
                SettingsSection.RADIO -> RadioPanel(state)
                SettingsSection.FIRING -> FireCheckPanel(state)
                SettingsSection.SOUNDS -> SoundsPanel(state)
                SettingsSection.TESTING -> { TestModePanel(state); DryRunPanel(state) }
                SettingsSection.PLAYER -> PlayerSettingsPanel(state)
            }
        }
    }
}

@Composable
private fun PlayerSettingsPanel(state: AppState) {
    val locked = state.fire.run != null
    Panel {
        SectionTitle("Player")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CommitField(state, state.countdownS.toString(), { v -> v.toIntOrNull()?.let { state.countdownS = it.coerceIn(5, 600); state.saveSettings() } },
                        label = "Countdown", suffix = "s", width = 120, isValid = { (it.toIntOrNull() ?: 0) in 5..600 })
            if (!locked) CommitField(state, state.audioLatencyMs.toString(), { v -> v.toIntOrNull()?.let { state.audioLatencyMs = it.coerceIn(0, 1000); state.saveSettings() } },
                        label = "Speaker delay", suffix = "ms", width = 140, isValid = { (it.toIntOrNull() ?: -1) in 0..1000 })
        }
        if (locked) Text("Speaker delay can't be changed during a show.", color = Amber, fontSize = 12.sp)
    }
}

/** Installing a .pyroupdate: no reinstall, the installed app stays as a fallback. */
@Composable
private fun AppUpdatePanel(state: AppState) {
    val a = state.appUpdates
    val f = state.fire
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Panel {
        SectionTitle("App updates")
        Text("Running PyroIgniter ${a.running}" + if (a.runningUpdate) " (update, installed app is ${a.installed})" else "",
             color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text("Carries box firmware ${Bundle.builtIn.box} and PyroLink firmware ${Bundle.builtIn.link}.", color = Muted, fontSize = 12.sp)
        a.online?.let { u ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("⬆ PyroIgniter ${u.version} is available" + if (u.size > 0) " (%.1f MB)".format(u.size / 1e6) else "",
                         color = Amber, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Button(onClick = { scope.launch(Dispatchers.IO) { a.downloadOnline() } }, enabled = f.run == null && !a.downloading) {
                        Text(if (a.downloading) "Downloading…" else "Download & install")
                    }
                }
                if (a.downloading) {
                    val p = a.downloadProgress
                    if (p == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                }
                if (u.notes.isNotBlank()) Text(u.notes, color = Muted, fontSize = 12.sp)
            }
        }
        a.onlineNeedsInstaller?.let { n ->
            Text("PyroIgniter ${n.version} needs the full installer: ${com.gus.pyroigniter.desktop.update.AppUpdates.REPO_PAGE}",
                 color = Amber, fontSize = 13.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { a.checkOnline() } }, enabled = !a.downloading) { Text("Check now") }
            a.onlineStatus?.let { Text(it, color = Muted, fontSize = 12.sp) }
        }
        a.available?.let { u ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("⬆ Update ${u.version} found: ${u.file.path}", color = Amber, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Button(onClick = { a.install(u.file) }, enabled = f.run == null) { Text("Install ${u.version}") }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = {
                FileDialogs.open("PyroIgniter update file", listOf("pyroupdate")).firstOrNull()?.let { a.install(it) }
            }, enabled = f.run == null) { Text("Install update file…") }
            OutlinedButton(onClick = { a.scanDownloads() }) { Text("Look in Downloads") }
            if (a.runningUpdate || a.pending != null) OutlinedButton(onClick = { a.revert() }, enabled = f.run == null) { Text("Go back to installed ${a.installed}") }
        }
        a.message?.let { Text(it, color = if (it.startsWith("✓")) Green else if (it.startsWith("✗")) Red else Amber, fontSize = 13.sp) }
        if (a.message != null && (a.pending != null || a.message!!.startsWith("Going back"))) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = {
                    if (f.anyLive || f.run != null) { f.say("Disarm everything before restarting"); return@Button }
                    if (a.relaunch()) { state.fire.shutdown(); state.stopPlayback(); state.flush(); kotlin.system.exitProcess(0) }
                    else f.say("Couldn't restart by itself — close PyroIgniter and open it again")
                }, enabled = !f.anyLive && f.run == null) { Text("Restart PyroIgniter now") }
                Text("or it applies the next time you open the app.", color = Muted, fontSize = 12.sp)
            }
        }
    }
}
