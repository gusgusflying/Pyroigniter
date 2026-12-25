package com.gus.pyroigniter.desktop.firmware

import com.gus.pyroigniter.desktop.fire.FireState
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FirmwareFeedTest {
    private val web = HashMap<String, ByteArray>()
    private lateinit var server: HttpServer
    private lateinit var dir: File
    private val raw get() = "http://127.0.0.1:${server.address.port}/main"

    @BeforeTest fun up() {
        Bundle.downloaded = null
        dir = Files.createTempDirectory("pyro-feed").toFile()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                val b = web[x.requestURI.path.removePrefix("/main/")]
                if (b == null) x.sendResponseHeaders(404, -1) else { x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.write(b) }
                x.close()
            }
            start()
        }
    }
    @AfterTest fun down() { server.stop(0); dir.deleteRecursively(); Bundle.downloaded = null }

    private fun res(f: String) = Bundle::class.java.getResourceAsStream("/firmware/$f")!!.readBytes().decodeToString()

    /** The app's own sources, re-labelled as another release. */
    private fun sources(box: String, link: String, extra: String = "minDesktop=2.6.5\n") = linkedMapOf(
        "manifest.properties" to "box=$box\nlink=$link\nesp32Core=3.3.13\nu8g2=2.36.19\nradiolib=8.0.0\n$extra",
        "PyroIgniter/PyroIgniter.ino" to res("PyroIgniter/PyroIgniter.ino").replace("FW_RELEASE \"${Bundle.builtIn.box}\"", "FW_RELEASE \"$box\""),
        "PyroIgniter/PyroNet.h" to res("PyroIgniter/PyroNet.h"),
        "PyroLink/PyroLink.ino" to res("PyroLink/PyroLink.ino").replace("FW_RELEASE \"${Bundle.builtIn.link}\"", "FW_RELEASE \"$link\""),
        "PyroLink/PyroNet.h" to res("PyroLink/PyroNet.h"))

    private fun zip(files: Map<String, String>): ByteArray = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z -> files.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
    }.toByteArray()

    private fun publish(box: String, link: String, zip: ByteArray = zip(sources(box, link)), min: String = "2.6.5",
                        sha: String = MessageDigest.getInstance("SHA-256").digest(zip).joinToString("") { "%02x".format(it) },
                        file: String = "firmware-updates/fw.zip") {
        web["firmware-updates/fw.zip"] = zip
        web["firmware-updates/latest.json"] =
            """{"box":"$box","link":"$link","file":"$file","size":${zip.size},"sha256":"$sha","minDesktop":"$min","notes":"n"}""".toByteArray()
    }
    private fun feed(version: String = "2.6.5") = FirmwareFeed(dir, raw, version)

    @Test fun downloadsKeepsAndReloadsNewerFirmware() {
        publish("4.99.0", "1.5.1")
        val f = feed()
        val (p, zip) = f.download(assertNotNull(f.check(), f.status))
        assertEquals("4.99.0" to "1.5.1", p.box to p.link)
        assertNull(feed().load(), "a download alone changes nothing")
        f.save(zip)
        assertEquals("4.99.0", feed().load()?.box)
        assertNull(feed("2.6.4").load(), "an older app doesn't use it")
        f.forget()
        assertNull(feed().load())
    }

    @Test fun offersOnlyNewerFirmwareThisAppCanUse() {
        assertNull(feed().check()); assertTrue(web.isEmpty())                                      // nothing published
        val b = Bundle.builtIn
        publish(b.box, b.link); assertNull(feed().check())
        publish("4.99.0", "1.0.0"); assertNull(feed().check(), "one part older")
        publish("4.99.0", b.link, min = "9.0.0")
        val f = feed(); assertNull(f.check()); assertTrue("needs PyroIgniter 9.0.0" in f.status!!, f.status)
    }

    @Test fun badFeedOrDownloadIsRefused() {
        publish("4.99.0", "1.5.1", sha = "0".repeat(64))
        feed().let { f -> assertFailsWith<BadFirmware> { f.download(f.check()!!) } }
        publish("4.99.0", "1.5.1", zip = zip(sources("4.98.0", "1.5.1")))
        feed().let { f -> assertFailsWith<BadFirmware> { f.download(f.check()!!) } }
        for (file in listOf("https://example.com/fw.zip", "firmware-updates/../fw.zip", "other/fw.zip")) {
            publish("4.99.0", "1.5.1", file = file)
            assertNull(feed().check(), file)
        }
        web["firmware-updates/latest.json"] = "not json".toByteArray()
        assertNull(feed().check())
    }

    @Test fun packageContentsAreChecked() {
        val good = sources("4.99.0", "1.6.0")
        FirmwarePackage.read(zip(good))
        fun refused(why: String, change: MutableMap<String, String>.() -> Unit) {
            val z = zip(LinkedHashMap(good).apply(change))
            val e = assertFailsWith<BadFirmware>(why) { FirmwarePackage.read(z) }
            assertTrue(why in e.message!!, e.message)
        }
        refused("unexpected file") { put("PyroIgniter/PyroConfig.h", "#define PYRO_NET_KEY {}") }
        refused("unexpected file") { put("PyroIgniter/../../evil.h", "") }
        refused("unexpected file") { put("PyroIgniter/run.sh", "") }
        refused("PyroLink/PyroNet.h is missing") { remove("PyroLink/PyroNet.h") }
        refused("manifest.properties is missing") { remove("manifest.properties") }
        refused("says it is") { put("PyroLink/PyroLink.ino", res("PyroLink/PyroLink.ino")) }
        refused("no valid \"esp32Core\"") { put("manifest.properties", good["manifest.properties"]!!.replace("3.3.13", "3.3.13 --x")) }
        refused("this computer's settings") { put("PyroIgniter/PyroNet.h", "// nothing") }
        assertFailsWith<BadFirmware> { FirmwarePackage.read(zip(good).copyOf(5000)) }
    }

    @Test fun damagedSavedPackageFallsBackToBuiltIn() {
        File(dir, "current.zip").writeText("junk")
        val f = feed()
        assertNull(f.load()); assertTrue("built-in" in f.status!!)
    }

    @Test fun builtInPackageExtractsUnchanged() {
        val tmp = Toolchain.tempDir()
        for (k in listOf(DevKind.BOX, DevKind.LINK)) {
            val d = Bundle.extract(k, tmp)
            assertEquals(setOf("${d.name}.ino", "PyroNet.h"), d.list()!!.toSet())
            for (n in d.list()!!) assertContentEquals(res("${d.name}/$n").toByteArray(), File(d, n).readBytes())
        }
        tmp.deleteRecursively()
    }

    /** Through the updater, like the button: refused while a box is armed, used once everything is safe. */
    @Test fun firmwareNeverSwitchesWhileArmed(): Unit = runBlocking {
        suspend fun until(what: String, ok: () -> Boolean) = try { withTimeout(15_000) { while (!withContext(FireState.Ui) { ok() }) delay(50) } }
            catch (e: kotlinx.coroutines.TimeoutCancellationException) { error("never: $what") }
        publish("4.99.0", "1.5.1")
        val fire = withContext(FireState.Ui) { FireState().also { it.setSounds(false, false); it.connectSimulator(1) } }
        val u = withContext(FireState.Ui) { FirmwareUpdater(fire, Toolchain(File(dir, "tc")), feed()) }
        try {
            u.checkFeed()
            until("box online") { fire.box(1)?.let { it.online && it.statusAt > 0 } == true }
            // The simulated key hold-off takes a moment, so keep asking until the box is armed.
            withTimeout(15_000) { while (!withContext(FireState.Ui) { if (!fire.anyLive) { fire.setSafety(false); fire.arm(1) }; fire.anyLive }) delay(500) }
            withContext(FireState.Ui) { u.getOnline() }
            assertNull(Bundle.downloaded); assertTrue("Disarm" in u.feedMessage!!, u.feedMessage)
            withContext(FireState.Ui) { fire.abortAll() }
            until("disarmed") { !fire.anyLive }
            withContext(FireState.Ui) { u.getOnline() }
            until("downloaded") { !u.downloading }
            assertEquals("4.99.0", Bundle.box, u.feedMessage)
            assertNull(u.feed.online)
            withContext(FireState.Ui) { u.useBuiltIn() }
            assertEquals(Bundle.builtIn.box, Bundle.box)
            assertNull(feed().load())
        } finally { withContext(FireState.Ui) { fire.shutdown() } }
    }
}

class ToolchainReadyTest {
    @Test fun readyNeedsTheExactVersions() {
        val root = Files.createTempDirectory("pyro-ready").toFile()
        fun tc(core: String, u8g2: String) = Toolchain(root).also {
            File(root, "bin").mkdirs(); it.config.writeText("")
            File(root, "bin/arduino-cli").apply {
                writeText("#!/bin/sh\ncase \"\$*\" in\n*core*) echo 'ID          Installed Latest Name'; echo 'esp32:esp32 $core   3.3.13 esp32';;\n" +
                    "*lib*) echo 'Name     Installed Available Location Description'; echo 'RadioLib 8.0.0     -         user     -'; echo 'U8g2     $u8g2   -         user     -';;\nesac\n")
                setExecutable(true)
            }
        }
        assertTrue(tc(Bundle.esp32Core, Bundle.builtIn.u8g2).ready())
        assertTrue(!tc(Bundle.esp32Core, "2.35.0").ready(), "older library")
        assertTrue(!tc(Bundle.esp32Core + "1", Bundle.builtIn.u8g2).ready(), "3.3.131 is not 3.3.13")
        root.deleteRecursively()
    }
}
