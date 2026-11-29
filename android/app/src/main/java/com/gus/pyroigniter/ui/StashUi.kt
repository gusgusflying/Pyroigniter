package com.gus.pyroigniter.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.IgniterViewModel
import com.gus.pyroigniter.UiState

/**
 * A box is holding a show the desktop app left for the phone (sent over USB, picked up here
 * over Bluetooth). Import / not now / discard, then a name-clash question if needed.
 * Never shown while anything is armed or a show is running.
 */
@Composable
fun StashPrompt(ui: UiState, vm: IgniterViewModel) {
    if (ui.anyLive || ui.anyShowActive) return
    ui.stashConflict?.let { c ->
        AlertDialog(
            onDismissRequest = { vm.stashResolve(null) },
            title = { Text("You already have “${c.show.name}”") },
            text = { Text("Replace the show on this phone with the one from the desktop, or keep both (the new one gets a number added)?") },
            confirmButton = { TextButton(onClick = { vm.stashResolve(true) }) { Text("Replace") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { vm.stashResolve(null) }) { Text("Cancel") }
                    TextButton(onClick = { vm.stashResolve(false) }) { Text("Keep both") }
                }
            },
        )
        return
    }
    val o = ui.stashOffer ?: return
    val p = ui.stashProgress
    AlertDialog(
        onDismissRequest = { if (p == null) vm.stashLater() },
        title = { Text("New show from the desktop") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${o.boxLabel} is holding “${o.name}”, sent from the desktop app. Import it into your shows?")
                if (p != null) {
                    LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                    Text("Copying from ${o.boxLabel}… %.0f %%".format(p * 100), color = Muted, fontSize = 12.sp)
                } else Text("%.1f KB · stays in the box until you import or discard it.".format(o.len / 1024.0), color = Muted, fontSize = 12.sp)
            }
        },
        confirmButton = { TextButton(onClick = { vm.stashImport() }, enabled = p == null) { Text("Import") } },
        dismissButton = {
            if (p == null) Row {
                TextButton(onClick = { vm.stashDiscard() }) { Text("Discard") }
                TextButton(onClick = { vm.stashLater() }) { Text("Not now") }
            }
        },
    )
}
