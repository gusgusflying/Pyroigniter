package com.gus.pyroigniter

import android.content.Context
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gus.pyroigniter.ui.UpdatePrompt
import com.gus.pyroigniter.ui.UpdateSettingsDialog
import com.gus.pyroigniter.update.AppUpdater

/**
 * GitHub build: the app updates itself from the GitHub repo (latest.json + APK).
 * The Play build has its own StoreHooks with none of this (Play does the updating).
 */
class StoreHooks(context: Context) {
    private val updater = AppUpdater(context.applicationContext)
    private var dialog by mutableStateOf(false)

    /** Every time the app is opened (or brought back), look for a newer version. */
    fun onStart() = updater.check()
    fun onResume() = updater.onResume()               // back from "Install unknown apps"

    @Composable
    fun Prompt(ui: UiState) = UpdatePrompt(ui, updater)

    /** Entries for the ⋮ menu. */
    @Composable
    fun MenuItems(closeMenu: () -> Unit) {
        val u by updater.ui.collectAsStateWithLifecycle()
        DropdownMenuItem(
            text = { Text(if (u.latest != null) "App updates · ${u.latest!!.version} available" else "App updates (${u.current})") },
            onClick = { closeMenu(); dialog = true },
        )
    }

    @Composable
    fun Dialogs(ui: UiState) { if (dialog) UpdateSettingsDialog(ui, updater) { dialog = false } }
}
