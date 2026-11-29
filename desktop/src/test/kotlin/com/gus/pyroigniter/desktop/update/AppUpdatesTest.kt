package com.gus.pyroigniter.desktop.update

import java.io.File
import kotlin.test.Test

class AppUpdatesTest {
    @Test fun readsUpdateFile() {
        val f = File("/tmp/PyroIgniter-update-2.4.1.pyroupdate")
        if (!f.exists()) return
        val a = AppUpdates()
        val u = a.read(f)
        println("running=${a.running} installed=${a.installed} read=$u problem=${a.problem(u)}")
    }
}
