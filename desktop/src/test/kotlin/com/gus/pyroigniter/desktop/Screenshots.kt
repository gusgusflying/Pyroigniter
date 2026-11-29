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
        val tab = f.panelTab; val wasOpen = f.panelOpen
        val scene = ImageComposeScene(1500, 950, Density(1f)) { PyroTheme { App(state) } }
        scene.render(System.nanoTime())
        f.panelTab = tab; f.panelOpen = wasOpen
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
    // Shows tab: library with a few shows, then Products with a sample list
    withContext(FireState.Ui) {
        state.phone.dialogOpen = false; state.closeShow()
        listOf("New Year finale" to 3, "Lake party" to 5).forEach { (n, k) ->
            val sh = state.newShow(n); state.open(sh.id)
            repeat(k) { i -> state.place(com.gus.pyroigniter.show.VaultItem(name = "Item $i", type = com.gus.pyroigniter.show.EffectType.entries[i % 5]), i * 6.0) }
            state.closeShow()
        }
        val csv = File(out, "WWF 2024.csv").apply { writeText("Part Number,Description,Type,Prefire,Duration,Manufacturer,Tubes\n" +
            "FF7170,Draggin' Tail,500g Cake,4.2,38,Flashing,72\nFF7180,Demon Stinger,500g Cake,3.6,25,Flashing,25\nRR1101,Need For Speed,Cake,,60,Red Rhino,100\n" +
            "SH60,Artillery Shell 60mm,Shell,3.1,4,Generic,\nFT12,Gold Fountain,Fountain,2.5,40,Generic,\n") }
        state.importCatalog(csv)
        state.catalog.firstOrNull { it.name == "Demon Stinger" }?.let { state.timeCatalogItem(it.id, 3.9, 24.0) }
    }
    withContext(FireState.Ui) { f.panelOpen = false }
    shot("shows-library")
    withContext(FireState.Ui) { f.panelOpen = false; state.showsPage = ShowsPage.PRODUCTS }
    shot("shows-products")
    withContext(FireState.Ui) { f.shutdown() }
    }
    kotlin.system.exitProcess(0)
}
