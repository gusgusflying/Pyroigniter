package com.gus.pyroigniter.desktop.firmware

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** Needs fake devices on /tmp/ttyBOXa and /tmp/ttyLNKa (socat ptys); skipped otherwise. */
class ProbeTest {
    @Test fun identifiesBoxAndLink() {
        if (!File("/tmp/ttyBOXa").exists()) return
        val box = Probe.identify(File("/tmp/ttyBOXa").canonicalPath, "fake")
        println(box)
        assertEquals(DevKind.BOX, box.kind); assertEquals("4.1.0", box.release); assertEquals(Board.DEVKIT, box.board)
        assertEquals(3, box.boxNo); assertEquals(false, box.keyIn)
        val link = Probe.identify(File("/tmp/ttyLNKa").canonicalPath, "fake")
        println(link)
        assertEquals(DevKind.LINK, link.kind); assertEquals("1.1.0", link.release); assertEquals(Board.HELTEC, link.board)
    }
}
