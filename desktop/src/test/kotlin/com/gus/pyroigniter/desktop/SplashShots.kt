package com.gus.pyroigniter.desktop

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.gus.pyroigniter.desktop.ui.PyroTheme
import com.gus.pyroigniter.desktop.ui.SplashScreen
import org.jetbrains.skia.EncodedImageFormat
import java.io.File

/** Dev check: frames of the start-up splash at set times (ms). */
fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "build/screens" }).apply { mkdirs() }
    val scene = ImageComposeScene(380, 360, Density(1f)) { PyroTheme { SplashScreen(holdMs = 60_000) {} } }
    val t0 = System.nanoTime()
    for (ms in listOf(0, 120, 250, 400, 600, 900, 1300)) {
        val at = t0 + ms * 1_000_000L
        while (System.nanoTime() < at) Thread.sleep(2)
        val img = scene.render(at)
        File(out, "splash-%04d.png".format(ms)).writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }
    scene.close()
    kotlin.system.exitProcess(0)
}
