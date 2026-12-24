package com.gus.pyroigniter.desktop.firmware

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FirmwareTest {
    @Test fun releasesCompare() {
        assertTrue(Release.older(null, "4.2.0"))
        assertTrue(Release.older("4.1.9", "4.2.0"))
        assertTrue(!Release.older("4.2.0", "4.2.0"))
        assertTrue(!Release.older("4.10.0", "4.2.0"))
        assertEquals("4.8.0", Bundle.box); assertEquals("1.5.0", Bundle.link)
    }

    @Test fun configHeaderAndChecks() {
        val c = BuildConfig(BuildConfig.DEFAULT_KEY, 6, boxNo = 3, passkey = 12345, channels = 8)
        assertTrue(c.problems(DevKind.BOX).isEmpty())
        val h = c.header(DevKind.BOX)
        assertTrue("#define PYRO_BOX_NUMBER 3" in h && "#define PYRO_BLE_PASSKEY 12345" in h && "{ 0x3a, 0x91," in h, h)
        assertTrue("PYRO_BOX_NUMBER" !in c.header(DevKind.LINK))
        assertTrue(BuildConfig("abc", 14).problems(DevKind.LINK).size == 2)
        assertEquals(64, BuildConfig.randomKey().length)
    }

    /**
     * The real thing: extract the bundled sketches, write PyroConfig.h, compile with arduino-cli.
     * Runs only where arduino-cli + the ESP32 core are already installed (set PYRO_FW_COMPILE=1).
     */
    @Test fun bundledFirmwareCompilesWithGeneratedConfig() {
        if (System.getenv("PYRO_FW_COMPILE") != "1") return
        val root = File(System.getProperty("java.io.tmpdir"), "pyro-tc-test").apply { mkdirs() }
        File(root, "arduino-cli.yaml").writeText("directories:\n  data: ${System.getProperty("user.home")}/.arduino15\n  user: ${System.getProperty("user.home")}/Arduino\n")
        val tc = Toolchain(root)
        assertTrue(tc.ready(), "toolchain ready")
        val tmp = Toolchain.tempDir()
        val log = StringBuilder()
        for ((kind, board) in listOf(DevKind.BOX to Board.HELTEC, DevKind.BOX to Board.DEVKIT, DevKind.BOX to Board.FB16, DevKind.LINK to Board.HELTEC, DevKind.LINK to Board.DEVKIT)) {
            val sketch = Bundle.extract(kind, File(tmp, "${kind}_$board"))
            val cfg = BuildConfig(BuildConfig.randomKey(), 11, boxNo = 5, passkey = 246810, channels = 8).forBoard(board)
            File(sketch, "PyroConfig.h").writeText(cfg.header(kind))
            val out = File(tmp, "out_${kind}_$board").apply { mkdirs() }
            val ok = tc.compile(sketch, board.fqbn(kind), out, { log.appendLine(it) })
            assertTrue(ok, "compile $kind $board:\n" + log.takeLast(3000))
            assertTrue(out.listFiles()!!.any { it.name.endsWith(".bin") }, "binary for $kind $board")
            println("compiled $kind for $board")
        }
        tmp.deleteRecursively()
    }
}

class Fb16BuildTest {
    @Test fun fb16BuildIsSixteenChannelsAndFlagged() {
        val cfg = BuildConfig(BuildConfig.DEFAULT_KEY, 6, boxNo = 3, channels = 8).forBoard(Board.FB16)
        val h = cfg.header(DevKind.BOX)
        assertTrue("#define PYRO_HW_FB16 1" in h, h)
        assertTrue("#define PYRO_NUM_CHANNELS 16" in h, h)
        assertTrue(cfg.problems(DevKind.BOX).isEmpty())
    }
    @Test fun perfboardBuildsNeverGetTheFb16Flag() {
        for (b in listOf(Board.HELTEC, Board.DEVKIT)) {
            val h = BuildConfig(BuildConfig.DEFAULT_KEY, 6, channels = 16, fb16 = true).forBoard(b).header(DevKind.BOX)
            assertTrue("PYRO_HW_FB16" !in h, "$b: $h")
        }
        assertTrue("#define PYRO_NUM_CHANNELS 8" in BuildConfig(BuildConfig.DEFAULT_KEY, 6, channels = 16).forBoard(Board.HELTEC).header(DevKind.BOX))
    }
    @Test fun fb16IsABoxOnlyBoardAndReportsAsFb16() {
        assertTrue(Board.FB16 !in Board.choices(DevKind.LINK))
        assertTrue(Board.FB16 in Board.choices(DevKind.BOX))
        assertTrue(Board.of("fb16") == Board.FB16)
    }
}

class ToolchainInstallTest {
    /** Full first-time install into an empty folder (downloads arduino-cli + ESP32 core). Set PYRO_FW_INSTALL=1. */
    @Test fun installsFromScratch() {
        if (System.getenv("PYRO_FW_INSTALL_OLD") != "1") return
        if (System.getenv("PYRO_FW_INSTALL") != "1") return
        val root = File("/tmp/pyro-install-test").apply { deleteRecursively(); mkdirs() }
        val tc = Toolchain(root)
        val log = StringBuilder()
        val ok = tc.install({ log.appendLine(it) })
        println(log.lines().filter { it.isNotBlank() }.takeLast(15).joinToString("\n"))
        assertTrue(ok, log.takeLast(3000).toString())
        assertTrue(tc.ready())
        assertTrue(File(root, "bin/arduino-cli").canExecute(), "own arduino-cli used (PATH had none)")
    }
}

class ProgressParsingTest {
    /** A fake arduino-cli that prints what the real one prints (verbose compile, esptool upload). */
    private fun fakeCli(): Toolchain {
        val root = File(System.getProperty("java.io.tmpdir"), "pyro-fake-tc").apply { deleteRecursively(); mkdirs() }
        File(root, "bin").mkdirs()
        val cli = File(root, "bin/arduino-cli")
        cli.writeText("""
            #!/bin/sh
            case "${'$'}*" in
            *compile*) echo "Detecting libraries used..."; echo "Compiling sketch..."
              echo "/x/xtensa-esp32s3-elf-g++ -c a.cpp"; echo "Compiling libraries..."; echo "/x/xtensa-esp32s3-elf-gcc -c b.c"
              echo "Compiling core..."; echo "Linking everything together..."
              echo "Sketch uses 1222019 bytes (36%) of program storage space. Maximum is 3342336 bytes." ;;
            *upload*) echo "esptool v5.1.0"; echo "Connecting...."; echo "Chip type:          ESP32-S3 (QFN56) (revision v0.2)"
              for r in 1 2 3 4; do echo "Writing at 0x00010000 [=====     ]  50.0% 100 bytes..."; echo "Writing at 0x00020000 [==========] 100.0% 200 bytes..."
                echo "Wrote 200 bytes (100 compressed) at 0x00010000 in 0.1 seconds"; done
              echo "Hash of data verified."; echo "Hard resetting via RTS pin..." ;;
            esac
        """.trimIndent() + "\n")
        cli.setExecutable(true)
        File(root, "arduino-cli.yaml").writeText("directories:\n  data: /tmp\n")
        return Toolchain(root)
    }

    @Test fun compileAndUploadReportProgress() {
        val tc = fakeCli()
        val seen = mutableListOf<Pair<Float?, String>>()
        val out = File("/tmp")
        assertTrue(tc.compile(out, "x", out, {}) { f, ph, d -> seen += f to "$ph: $d" })
        assertTrue(seen.any { it.second.contains("compiling libraries") } && seen.any { it.second.contains("linking") })
        assertTrue(seen.mapNotNull { it.first }.zipWithNext().all { (a, b) -> b >= a - 0.0001f }, "compile progress only goes up: $seen")
        val up = mutableListOf<Pair<Float?, String>>()
        assertTrue(tc.upload("/dev/null", "x", out, {}) { f, ph, d -> up += f to "$ph: $d" })
        println(up.joinToString("\n"))
        assertTrue(up.any { it.second.contains("region 1 of 4 · 50 %") })
        assertEquals(1f, up.last().first)
        assertTrue(up.any { it.first == 0.125f }, "region 1 at 50% = 12.5%")
    }
}

class InstallProgressTest {
    /** Real install into an empty folder, printing progress (set PYRO_FW_INSTALL=1). */
    @Test fun installReportsProgress() {
        if (System.getenv("PYRO_FW_INSTALL") != "1") return
        val root = File("/tmp/pyro-install-test2").apply { deleteRecursively(); mkdirs() }
        val tc = Toolchain(root)
        val prog = mutableListOf<String>()
        var lastPct = -1
        val ok = tc.install({}) { f, ph, d ->
            val pct = ((f ?: -0.01f) * 100).toInt()
            if (pct != lastPct) { lastPct = pct; prog += "$pct% $ph $d" }
        }
        println(prog.joinToString("\n"))
        assertTrue(ok)
        assertTrue(prog.any { it.contains("Downloading the ESP32 package") && Regex("\\d+ / \\d+ MB").containsMatchIn(it) })
        assertTrue(prog.any { it.contains("Unpacking") })
        assertTrue(prog.last().startsWith("100%"))
        root.deleteRecursively()
    }
}
