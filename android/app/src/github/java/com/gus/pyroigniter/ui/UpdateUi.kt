package com.gus.pyroigniter.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gus.pyroigniter.UiState
import com.gus.pyroigniter.update.AppUpdater

/**
 * "New version available" prompt. Shown after the check on opening the app, but never while a box
 * is armed or a countdown/show is running (installing leaves the app, which disarms everything).
 */
@Composable
fun UpdatePrompt(ui: UiState, updater: AppUpdater) {
    val u by updater.ui.collectAsStateWithLifecycle()
    val rel = u.latest ?: return
    if (u.dismissed || ui.anyLive || ui.anyShowActive) return
    AlertDialog(
        onDismissRequest = { if (!u.downloading) updater.later() },
        title = { Text("Update available: ${rel.version}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("You have ${u.current}. Version ${rel.version} is ready to download" +
                     (if (rel.size > 0) " (%.1f MB).".format(rel.size / 1e6) else "."))
                if (rel.notes.isNotBlank()) Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                    Text(rel.notes, color = Muted, fontSize = 13.sp)
                }
                if (u.downloading || u.progress == 1f) {
                    val p = u.progress
                    if (p == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                    Text(if (u.downloading) "Downloading… %.1f MB".format(u.downloaded / 1e6) else "Downloaded. Tap Install on the next screen.",
                         color = Muted, fontSize = 12.sp)
                }
                if (u.needsPermission) Text("Allow \"Install unknown apps\" for PyroIgniter, then come back.", color = Amber, fontSize = 13.sp)
                u.error?.let { Text(it, color = Red, fontSize = 13.sp) }
                Text("Installing closes the app for a moment. Your shows and settings are kept.", color = Muted, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = { updater.downloadAndInstall() }, enabled = !u.downloading) {
                Text(if (u.progress == 1f && !u.downloading) "Install" else "Download & install")
            }
        },
        dismissButton = {
            TextButton(onClick = { if (u.downloading) updater.cancel() else updater.later() }) { Text(if (u.downloading) "Cancel" else "Later") }
        },
    )
}

/** ⋮ → App updates: current version, check now, and where updates come from. */
@Composable
fun UpdateSettingsDialog(ui: UiState, updater: AppUpdater, onClose: () -> Unit) {
    val u by updater.ui.collectAsStateWithLifecycle()
    var repo by remember { mutableStateOf(u.repo) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("App updates") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Installed: PyroIgniter ${u.current}")
                Text("The app checks for a newer version every time you open it.", color = Muted, fontSize = 13.sp)
                OutlinedTextField(repo, { repo = it }, singleLine = true, label = { Text("GitHub repo (owner/name)") }, modifier = Modifier.fillMaxWidth())
                if (u.checking) LinearProgressIndicator(Modifier.fillMaxWidth())
                u.lastCheck?.let { Text(it, color = if (it.startsWith("Couldn't") || it.startsWith("No ")) Amber else Muted, fontSize = 13.sp) }
                if (u.latest != null && (ui.anyLive || ui.anyShowActive))
                    Text("Disarm everything to install the update.", color = Amber, fontSize = 13.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (repo.trim() != u.repo) updater.setRepo(repo) else updater.check(force = true)
            }, enabled = !u.checking) { Text("Check now") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}
