package com.gus.pyroigniter.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.desktop.AppState
import com.gus.pyroigniter.desktop.SettingsSection
import com.gus.pyroigniter.desktop.fire.PanelTab

/** Send the open show to the phone through a box on USB (no PyroLink, no network). */
@Composable
fun SendToPhoneDialog(state: AppState) {
    val ph = state.phone
    val show = state.openShow
    DisposableEffect(Unit) { state.dialogsOpen++; onDispose { state.dialogsOpen = (state.dialogsOpen - 1).coerceAtLeast(0) } }
    AlertDialog(
        onDismissRequest = { if (ph.sending == null) ph.dialogOpen = false },
        title = { Text("Send “${show?.name ?: "show"}” to the phone") },
        text = {
            Column(Modifier.width(560.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Plug a PyroIgniter box into this computer by USB and click Send. The show waits inside the box; " +
                     "the next time the phone app connects to that box over Bluetooth, it offers to import it. " +
                     "No internet or network is used, and sending can't arm or fire anything.", color = Muted, fontSize = 13.sp)
                if (ph.boxes.isEmpty()) Text(if (ph.probing) "Checking what's plugged in…" else "No box on USB yet. Plug one in with a data USB cable.",
                                             color = Amber, fontSize = 14.sp)
                ph.boxes.forEach { d ->
                    val block = ph.blocker(d)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("${d.name} · ${d.board?.label ?: "board ?"} · firmware ${d.release ?: "old"}", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(d.path, color = Muted, fontSize = 12.sp)
                        }
                        if (!ph.supports(d)) OutlinedButton(onClick = {
                            ph.dialogOpen = false; state.fire.openPanel(PanelTab.SETTINGS); state.settingsSection = SettingsSection.FIRMWARE
                        }) { Text("Update firmware") }
                        else Button(onClick = { state.sendShowToPhone(d) }, enabled = block == null && show != null) {
                            Text(if (ph.sending == d.path) "Sending…" else "Send")
                        }
                    }
                    if (block != null && ph.sending == null) Text(block, color = Amber, fontSize = 12.sp)
                }
                if (ph.sending != null) LinearProgressIndicator(progress = { ph.progress }, modifier = Modifier.fillMaxWidth())
                ph.result?.let { Text(it, color = if (ph.ok) Green else Red, fontSize = 13.sp) }
                Text("A box holds one show for the phone at a time; sending again replaces it. The phone clears it once imported.",
                     color = Muted, fontSize = 11.sp)
            }
        },
        confirmButton = { TextButton(onClick = { ph.dialogOpen = false }, enabled = ph.sending == null) { Text("Close") } },
    )
}
