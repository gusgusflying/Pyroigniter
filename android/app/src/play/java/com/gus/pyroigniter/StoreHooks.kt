package com.gus.pyroigniter

import android.content.Context
import androidx.compose.runtime.Composable

/** Google Play build: Play installs and updates the app, so there's nothing to do here. */
@Suppress("UNUSED_PARAMETER")
class StoreHooks(context: Context) {
    fun onStart() {}
    fun onResume() {}
    @Composable fun Prompt(ui: UiState) {}
    @Composable fun MenuItems(closeMenu: () -> Unit) {}
    @Composable fun Dialogs(ui: UiState) {}
}
