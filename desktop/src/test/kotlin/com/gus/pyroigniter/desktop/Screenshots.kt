package com.gus.pyroigniter.desktop

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.gus.pyroigniter.desktop.fire.FireState
import com.gus.pyroigniter.desktop.fire.PanelTab
import com.gus.pyroigniter.desktop.ui.App
import com.gus.pyroigniter.desktop.ui.PyroTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import java.io.File

/** Dev check: offscreen shots of the fire panel, the settings and the firing overlay. */
fun main(args: Array<String>) { runBlocking {
    val out = File(args.getOrElse(0) { "build/screens" }).apply { mkdirs() }
    val state = withContext(FireState.Ui) { AppState(Storage(File(out, "data").apply { deleteRecursively() })).also { it.fire.setSounds(false, false) } }
    val f = state.fire
    suspend fun shot(name: String) = withContext(FireState.Ui) {
        val tab = f.panelTab
        val scene = ImageComposeScene(1500, 950, Density(1f)) { PyroTheme { App(state) } }
        scene.render(System.nanoTime())
        f.openPanel(tab)                               // App's start-up effect opens Connect; put the tab back
        repeat(4) { scene.render(System.nanoTime() + it * 100_000_000L) }
        val img = scene.render(System.nanoTime() + 1_000_000_000L)
        File(out, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        scene.close()
    }
    withContext(FireState.Ui) { f.connectSimulator(2) }
    delay(2500)
    withContext(FireState.Ui) { f.openPanel(PanelTab.SETTINGS); state.settingsSection = SettingsSection.TESTING }
    shot("settings-testing")
    withContext(FireState.Ui) { state.settingsSection = SettingsSection.SOUNDS }
    shot("settings-sounds")
    withContext(FireState.Ui) { f.openPanel(PanelTab.FIRE); f.setSafety(false); f.arm(1) }
    delay(1500)
    shot("fire-armed")
    withContext(FireState.Ui) { f.selectToFire(1, 3); f.toggleTarget(1, 5) }
    shot("overlay")
    withContext(FireState.Ui) { f.fireConfirmed() }
    delay(300)
    shot("overlay-firing")
    delay(1500)
    shot("after-fire")
    withContext(FireState.Ui) { f.panelOpen = false; val n = state.newShow("Backyard 4th"); state.open(n.id); state.phone.dialogOpen = true }
    shot("send-to-phone")
    withContext(FireState.Ui) { f.shutdown() }
    }
    kotlin.system.exitProcess(0)
}
