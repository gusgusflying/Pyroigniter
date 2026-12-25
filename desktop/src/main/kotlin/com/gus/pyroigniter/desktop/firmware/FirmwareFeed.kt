package com.gus.pyroigniter.desktop.firmware

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipInputStream

/** Something is wrong with a firmware package or its feed. The message is shown to the user. */
class BadFirmware(message: String) : Exception(message)

/**
 * One matched set of box + PyroLink sources with the versions they build with: either the set built
 * into the app or one downloaded from the firmware feed. Immutable once made.
 */
class FirmwarePackage(props: Properties, private val files: Map<String, ByteArray>) {
    val box = version(props, "box")
    val link = version(props, "link")
    val esp32Core = version(props, "esp32Core")
    val u8g2 = version(props, "u8g2")
    val radiolib = version(props, "radiolib")
    /** The oldest desktop app that can use this firmware (null = any). */
    val minDesktop = props.getProperty("minDesktop")?.let { version(props, "minDesktop") }

    init {
        for ((kind, want) in listOf(DevKind.BOX to box, DevKind.LINK to link)) {
            val name = sketchName(kind)
            val ino = files["$name/$name.ino"]?.decodeToString() ?: throw BadFirmware("$name.ino is missing")
            val net = files["$name/PyroNet.h"]?.decodeToString() ?: throw BadFirmware("$name/PyroNet.h is missing")
            val says = Regex("^\\s*#define\\s+FW_RELEASE\\s+\"([^\"]+)\"", RegexOption.MULTILINE).find(ino)?.groupValues?.get(1)
            if (says != want) throw BadFirmware("$name says it is ${says ?: "unversioned"}, not $want")
            // Without this the build would silently ignore the network key, box number and passkey.
            if ("#include \"PyroConfig.h\"" !in net) throw BadFirmware("$name doesn't read this computer's settings")
        }
    }

    fun releaseFor(kind: DevKind) = if (kind == DevKind.LINK) link else box

    /** Same compiler parts as [o]: switching between them needs no compiler install. */
    fun sameTools(o: FirmwarePackage) = esp32Core == o.esp32Core && u8g2 == o.u8g2 && radiolib == o.radiolib

    /** Newer than [o]: at least one part newer and neither part older. */
    fun newerThan(o: FirmwarePackage) = newer(box, link, o)

    /** Copies one sketch into a fresh folder named like the sketch. */
    fun extract(kind: DevKind, into: File): File {
        val name = sketchName(kind)
        val dir = File(into, name).apply { deleteRecursively(); mkdirs() }
        files.filterKeys { it.startsWith("$name/") }.forEach { (path, bytes) -> File(dir, path.substringAfter('/')).writeBytes(bytes) }
        return dir
    }

    companion object {
        const val MANIFEST = "manifest.properties"
        private const val MAX_ENTRY = 2_000_000
        private val VERSION = Regex("\\d{1,4}(\\.\\d{1,4}){1,3}")
        private val SOURCE = Regex("(PyroIgniter/PyroIgniter\\.ino|PyroLink/PyroLink\\.ino|(PyroIgniter|PyroLink)/[A-Za-z0-9_]{1,40}\\.(h|cpp))")

        fun sketchName(kind: DevKind) = if (kind == DevKind.LINK) "PyroLink" else "PyroIgniter"
        fun isVersion(v: String) = VERSION.matches(v)
        fun newer(box: String, link: String, than: FirmwarePackage) =
            Release.compare(box, than.box).let { b -> Release.compare(link, than.link).let { l -> b >= 0 && l >= 0 && (b > 0 || l > 0) } }

        // Versions end up on arduino-cli's command line, so nothing but plain numbers is accepted.
        private fun version(p: Properties, key: String): String =
            p.getProperty(key)?.trim()?.takeIf(::isVersion) ?: throw BadFirmware("no valid \"$key\" version")

        /** Reads and checks a package zip. Throws [BadFirmware] if anything about it is off. */
        fun read(zip: ByteArray): FirmwarePackage {
            val files = HashMap<String, ByteArray>()
            try {
                ZipInputStream(ByteArrayInputStream(zip)).use { z ->
                    while (true) {
                        val e = z.nextEntry ?: break
                        val config = e.name.substringAfterLast('/').equals("PyroConfig.h", ignoreCase = true)
                        if (e.name != MANIFEST && (config || !SOURCE.matches(e.name))) throw BadFirmware("unexpected file ${e.name.take(80)}")
                        val bytes = z.readNBytes(MAX_ENTRY + 1)
                        if (bytes.size > MAX_ENTRY) throw BadFirmware("${e.name} is too big")
                        if (files.put(e.name, bytes) != null) throw BadFirmware("${e.name} is in there twice")
                        if (files.size > 60) throw BadFirmware("too many files")
                    }
                }
            } catch (e: java.io.IOException) { throw BadFirmware("the file is damaged") }
            val manifest = files.remove(MANIFEST) ?: throw BadFirmware("$MANIFEST is missing")
            return FirmwarePackage(Properties().apply { load(ByteArrayInputStream(manifest)) }, files)
        }
    }
}

/** What the online feed (firmware-updates/latest.json in the GitHub repo) says is newest. */
data class OnlineFirmware(val box: String, val link: String, val url: String, val size: Int, val sha256: String,
                          val minDesktop: String?, val notes: String) {
    val label get() = "box $box · PyroLink $link"
}

/**
 * Gets new box + PyroLink firmware from GitHub without updating the app. Only the sources are
 * downloaded: they are compiled here with this computer's own network key, box numbers and passkeys,
 * which never leave it. Trust is the same as for app updates: HTTPS to the project's GitHub repo plus a
 * SHA-256, no signature.
 *
 * Nothing here flashes a board or switches firmware by itself; [FirmwareUpdater] does that, when it's safe.
 */
class FirmwareFeed(
    private val dir: File = File(Toolchain.defaultRoot().parentFile, "firmware"),
    private val repoRaw: String = com.gus.pyroigniter.desktop.update.AppUpdates.REPO_RAW,
    val appVersion: String = Properties().apply {
        FirmwareFeed::class.java.classLoader.getResourceAsStream("app.properties")?.use { load(it) }
    }.getProperty("version", "0"),
) {
    private val saved = File(dir, "current.zip")

    /** Newer firmware found online that this app can use. */
    var online by mutableStateOf<OnlineFirmware?>(null); private set
    var status by mutableStateOf<String?>(null); private set
    var checking by mutableStateOf(false); private set

    /** The firmware downloaded earlier, or null if there is none, it's damaged, or the app's own is as new. */
    fun load(): FirmwarePackage? {
        if (!saved.isFile) return null
        return try {
            FirmwarePackage.read(saved.readBytes()).takeIf { problem(it.minDesktop) == null && it.newerThan(Bundle.builtIn) }
        } catch (e: Exception) { status = "The downloaded firmware can't be used (${e.message}). Using the built-in one."; null }
    }

    private fun problem(minDesktop: String?) =
        if (minDesktop != null && Release.older(appVersion, minDesktop)) "it needs PyroIgniter $minDesktop or newer: update the app first" else null

    /** Asks GitHub for the newest firmware. Quiet when offline. Call off the UI thread. */
    fun check(): OnlineFirmware? {
        checking = true
        try {
            val body = fetch("$repoRaw/firmware-updates/latest.json?t=${System.currentTimeMillis() / 60000}", 64 * 1024)
            if (body == null) { online = null; status = "No separate firmware updates published yet"; return null }
            val f = parse(body.decodeToString())
            val inUse = Bundle.current
            val why = problem(f.minDesktop)
            online = null
            status = when {
                !FirmwarePackage.newer(f.box, f.link, inUse) -> "Firmware is up to date"
                why != null -> "New firmware (${f.label}) is out, but $why"
                else -> { online = f; "New firmware is available" }
            }
            return online
        } catch (e: BadFirmware) { online = null; status = "Couldn't check for firmware: ${e.message}" }
        catch (e: Exception) { status = "Couldn't check for firmware (offline?)" }       // keeps what an earlier check found
        finally { checking = false }
        return null
    }

    private fun parse(text: String): OnlineFirmware {
        val j = runCatching { org.json.JSONObject(text) }.getOrNull() ?: throw BadFirmware("the feed can't be read")
        val file = j.optString("file"); val size = j.optInt("size"); val sha = j.optString("sha256").lowercase()
        val box = j.optString("box"); val link = j.optString("link"); val min = j.optString("minDesktop").ifEmpty { null }
        // Only a file in the feed's own folder: the feed can't point the app at another site.
        val ok = Regex("firmware-updates/[A-Za-z0-9._-]+\\.zip").matches(file) && size in 1..MAX_ZIP && Regex("[0-9a-f]{64}").matches(sha) &&
            FirmwarePackage.isVersion(box) && FirmwarePackage.isVersion(link) && (min == null || FirmwarePackage.isVersion(min))
        if (!ok) throw BadFirmware("the feed can't be read")
        return OnlineFirmware(box, link, "$repoRaw/$file", size, sha, min, j.optString("notes").take(2000))
    }

    /** Downloads [f] and checks its size, SHA-256 and contents. Saves nothing. Call off the UI thread. */
    fun download(f: OnlineFirmware): Pair<FirmwarePackage, ByteArray> {
        val zip = fetch(f.url, f.size) ?: throw BadFirmware("the file isn't on GitHub (yet)")
        val sha = MessageDigest.getInstance("SHA-256").digest(zip).joinToString("") { "%02x".format(it) }
        if (zip.size != f.size || sha != f.sha256) throw BadFirmware("the download is damaged (checksum mismatch), try again")
        val p = FirmwarePackage.read(zip)
        if (p.box != f.box || p.link != f.link) throw BadFirmware("the file holds box ${p.box} · PyroLink ${p.link}, not ${f.label}")
        problem(p.minDesktop)?.let { throw BadFirmware(it) }
        return p to zip
    }

    /** Keeps a checked package for the next starts (works offline). Replaces the old one in one step. */
    fun save(zip: ByteArray) {
        dir.mkdirs()
        val tmp = File(dir, "download.part")
        tmp.writeBytes(zip)
        Files.move(tmp.toPath(), saved.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    /** The package is in use now. */
    fun taken() { online = null; status = "Firmware is up to date" }

    /** Drops the downloaded firmware, so the built-in one is used. */
    fun forget() {
        Files.deleteIfExists(saved.toPath())
        status = null
    }

    /** The body at [url], or null if there's nothing there (404). Never reads more than [max] bytes. */
    private fun fetch(url: String, max: Int): ByteArray? {
        val c = URI(url).toURL().openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 15000; c.useCaches = false
        c.setRequestProperty("User-Agent", "PyroIgniter-Desktop/$appVersion")
        try {
            if (c.responseCode == 404) return null
            if (c.responseCode != 200) throw BadFirmware("GitHub answered ${c.responseCode}")
            val body = c.inputStream.use { it.readNBytes(max + 1) }
            if (body.size > max) throw BadFirmware("the file is bigger than it should be")
            return body
        } finally { c.disconnect() }
    }

    private companion object { const val MAX_ZIP = 2_000_000 }
}
