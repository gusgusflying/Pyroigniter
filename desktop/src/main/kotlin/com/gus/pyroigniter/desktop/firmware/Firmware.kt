package com.gus.pyroigniter.desktop.firmware

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fazecast.jSerialComm.SerialPort
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.time.Duration
import java.util.Properties
import java.util.concurrent.TimeUnit

/** (fraction 0..1 or null = unknown, phase, detail) */
typealias Progress = (Float?, String, String) -> Unit

internal fun frac(got: Long, total: Long) = if (total > 0) (got.toFloat() / total).coerceIn(0f, 1f) else 0f
internal fun mbOf(got: Long, total: Long) = if (total > 0) "%.0f / %.0f MB".format(got / 1e6, total / 1e6) else "%.1f MB".format(got / 1e6)
internal fun dirSize(f: File): Long = if (!f.exists()) 0 else f.walkTopDown().filter { it.isFile }.sumOf { it.length() }

/** "4.2.0" style releases. null (firmware too old to report one) sorts below everything. */
object Release {
    fun parts(v: String?) = v?.split('.', '-')?.mapNotNull { it.toIntOrNull() } ?: emptyList()
    fun compare(a: String?, b: String?): Int {
        if (a == null || b == null) return if (a == b) 0 else if (a == null) -1 else 1
        val x = parts(a); val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) { val d = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 }); if (d != 0) return d }
        return 0
    }
    fun older(installed: String?, bundled: String) = compare(installed, bundled) < 0
}

enum class DevKind(val label: String) { BOX("PyroIgniter box"), LINK("PyroLink"), UNKNOWN("Unknown ESP32") }

/**
 * The boards the firmware supports, and the Arduino board IDs (FQBN) they build with.
 * FB16 is the custom 16-channel PCB: same Heltec V3, but its own build (panel bus, LCD, charger,
 * cell monitor). That build refuses to arm on any other board, and the perfboard builds don't drive
 * the FB-16's extra hardware, so the board is always picked explicitly.
 */
enum class Board(val wire: String, val label: String, val boxFqbn: String, val linkFqbn: String, val boxOnly: Boolean = false) {
    HELTEC("heltec_v3", "Heltec WiFi LoRa 32 V3", "esp32:esp32:heltec_wifi_lora_32_V3", "esp32:esp32:heltec_wifi_lora_32_V3"),
    // Boxes on a DevKit use the two-slot layout (firmware 4.7+) so they can take updates over the radio.
    DEVKIT("devkit", "ESP32 DevKit (no LoRa)", "esp32:esp32:esp32:PartitionScheme=min_spiffs", "esp32:esp32:esp32"),
    FB16("fb16", "FB-16 PCB (Heltec V3, 16 ch)", "esp32:esp32:heltec_wifi_lora_32_V3", "esp32:esp32:heltec_wifi_lora_32_V3", boxOnly = true);
    fun fqbn(kind: DevKind) = if (kind == DevKind.LINK) linkFqbn else boxFqbn
    /** Channel counts this board's box build allows. */
    val channelChoices: List<Int> get() = when (this) { HELTEC -> listOf(8); FB16 -> listOf(16); DEVKIT -> listOf(8, 16) }
    companion object {
        fun of(wire: String?) = entries.firstOrNull { it.wire == wire }
        fun choices(kind: DevKind) = entries.filter { kind == DevKind.BOX || !it.boxOnly }
    }
}

/** One ESP32 on a USB port, as far as a probe could tell. */
data class UsbDevice(
    val path: String,
    val label: String,
    val kind: DevKind = DevKind.UNKNOWN,
    val release: String? = null,      // null = too old to say (or not identified)
    val board: Board? = null,
    val boxNo: Int? = null,
    val channels: Int? = null,
    val keyIn: Boolean? = null,       // box: arm key position from its status line
    val state: String? = null,        // box: SAFE / ARMED / ...
    val checked: Boolean = false,     // false = not probed yet
    val inUse: Boolean = false,       // the PyroLink this app is connected to
) {
    val name get() = when (kind) { DevKind.BOX -> "Box ${boxNo ?: "?"}"; DevKind.LINK -> "PyroLink"; DevKind.UNKNOWN -> "ESP32" }
}

/**
 * The firmware this app flashes: the set built into the app (src/main/resources/firmware), or a newer
 * one downloaded from the firmware feed. Only [FirmwareUpdater] switches it, while nothing is live or being flashed.
 */
object Bundle {
    val builtIn: FirmwarePackage by lazy {
        fun res(f: String) = Bundle::class.java.getResourceAsStream("/firmware/$f")?.use { it.readBytes() } ?: error("firmware file $f missing from the app")
        val names = listOf("PyroIgniter/PyroIgniter.ino", "PyroIgniter/PyroNet.h", "PyroLink/PyroLink.ino", "PyroLink/PyroNet.h")
        FirmwarePackage(Properties().apply { load(res(FirmwarePackage.MANIFEST).inputStream()) }, names.associateWith(::res))
    }
    var downloaded by mutableStateOf<FirmwarePackage?>(null); internal set
    val current: FirmwarePackage get() = downloaded ?: builtIn

    val box: String get() = current.box
    val link: String get() = current.link
    val esp32Core: String get() = current.esp32Core
    val libs: List<String> get() = current.let { listOf("U8g2@" + it.u8g2, "RadioLib@" + it.radiolib) }
    fun releaseFor(kind: DevKind) = current.releaseFor(kind)
    fun extract(kind: DevKind, into: File): File = current.extract(kind, into)
}

/** What gets baked into a build (PyroConfig.h). Network key + Wi-Fi channel must match on every board. */
data class BuildConfig(val netKeyHex: String, val wifiChannel: Int, val boxNo: Int = 1, val passkey: Int = 482913, val channels: Int = 8,
                       val fb16: Boolean = false) {
    fun problems(kind: DevKind): List<String> = buildList {
        if (!Regex("[0-9a-fA-F]{64}").matches(netKeyHex)) add("Network key must be 64 hex characters (32 bytes)")
        if (wifiChannel !in 1..13) add("Wi-Fi channel must be 1–13")
        if (kind == DevKind.BOX) {
            if (boxNo !in 1..16) add("Box number must be 1–16")
            if (passkey !in 0..999_999) add("Bluetooth passkey must be 6 digits")
            if (channels != 8 && channels != 16) add("Channels must be 8 or 16")
            if (fb16 && channels != 16) add("The FB-16 board has 16 channels")
        }
    }

    fun header(kind: DevKind): String {
        val bytes = netKeyHex.chunked(2).joinToString(", ") { "0x" + it.lowercase() }
        return buildString {
            appendLine("#pragma once")
            appendLine("// Written by the PyroIgniter desktop app's firmware updater. Edit the settings in the app instead.")
            appendLine("#define PYRO_NET_KEY { $bytes }")
            appendLine("#define PYRO_WIFI_CHANNEL $wifiChannel")
            if (kind == DevKind.BOX) {
                appendLine("#define PYRO_BOX_NUMBER $boxNo")
                appendLine("#define PYRO_BLE_PASSKEY $passkey")
                appendLine("#define PYRO_NUM_CHANNELS $channels")
                if (fb16) appendLine("#define PYRO_HW_FB16 1")
            }
        }
    }

    /** This config, built for [board] (FB-16 forces its own build and 16 channels). */
    fun forBoard(board: Board?) = if (board == Board.FB16) copy(fb16 = true, channels = 16)
                                  else copy(fb16 = false, channels = if (board == Board.HELTEC) 8 else channels)

    companion object {
        /** The key in PyroNet.h as shipped. Boards flashed from the Arduino IDE without changing it use this. */
        const val DEFAULT_KEY = "3a915c07e24fb816d36a29f0851ec7529b046de831af725bc0178e43fa26b960"
        fun randomKey(): String = java.security.SecureRandom().let { r -> (1..32).joinToString("") { "%02x".format(r.nextInt(256)) } }
    }
}

/** Finds out what is on a USB port by listening to it (boxes print status + info at 115200; the PyroLink answers INFO at 460800). */
object Probe {
    /** Quick check used at start-up: does a PyroLink answer INFO on [path]? (~1.5 s) */
    fun isLink(path: String): Boolean {
        var found = false
        listen(path, 460800, 1500, send = "INFO") { j -> if (j.optString("t") == "link") { found = true; true } else false }
        return found
    }

    fun identify(path: String, label: String): UsbDevice {
        val base = UsbDevice(path, label, checked = true)
        // 1) a box talks on its own at 115200
        var info: org.json.JSONObject? = null; var status: org.json.JSONObject? = null
        listen(path, 115200, 4000, send = null) { j ->
            when (j.optString("t")) { "info" -> info = j; "status" -> status = j }
            info != null && status != null
        }
        if (info != null || status != null) {
            val i = info; val st = status
            return base.copy(kind = DevKind.BOX, release = i?.optString("ver")?.ifEmpty { null }, board = Board.of(i?.optString("hw")),
                             boxNo = i?.optInt("box")?.takeIf { it > 0 }, channels = (i?.optInt("ch") ?: st?.optInt("ch"))?.takeIf { it > 0 },
                             keyIn = st?.let { it.optInt("key") == 1 }, state = st?.optString("state"))
        }
        // 2) the PyroLink only answers at 460800
        var link: org.json.JSONObject? = null
        listen(path, 460800, 2500, send = "INFO") { j -> if (j.optString("t") == "link") { link = j; true } else false }
        link?.let { l -> return base.copy(kind = DevKind.LINK, release = l.optString("ver").ifEmpty { null }, board = Board.of(l.optString("hw"))) }
        return base
    }

    /** Opens [path] without resetting the board (DTR/RTS low), reads JSON lines until [done] says so or [ms] pass. */
    private fun listen(path: String, baud: Int, ms: Long, send: String?, done: (org.json.JSONObject) -> Boolean) {
        val p = SerialPort.getCommPort(path)
        p.setComPortParameters(baud, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY)
        p.setFlowControl(SerialPort.FLOW_CONTROL_DISABLED)
        p.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING, 200, 200)
        runCatching { p.clearDTR(); p.clearRTS() }
        if (!p.openPort()) return
        try {
            p.clearDTR(); p.clearRTS()
            val t0 = System.currentTimeMillis()
            var lastSend = 0L
            val buf = ByteArray(512); val line = StringBuilder()
            while (System.currentTimeMillis() - t0 < ms) {
                if (send != null && System.currentTimeMillis() - lastSend > 600) {
                    val b = (send + "\n").toByteArray(); p.writeBytes(b, b.size); lastSend = System.currentTimeMillis()
                }
                val n = p.readBytes(buf, buf.size)
                if (n < 0) return
                for (k in 0 until n) {
                    val c = buf[k].toInt().toChar()
                    if (c == '\n') {
                        val s = line.toString().trim(); line.setLength(0)
                        if (s.startsWith("{")) runCatching { org.json.JSONObject(s) }.getOrNull()?.let { if (done(it)) return }
                    } else if (c != '\r' && line.length < 1024) line.append(c)
                }
            }
        } finally { runCatching { p.closePort() } }
    }
}

/**
 * The Arduino command-line compiler, kept in the app's own folder (it never touches an
 * Arduino IDE install): ~/.local/share/pyroigniter-tools/arduino. Uses arduino-cli from PATH if
 * there is one, otherwise downloads it.
 */
class Toolchain(private val root: File = defaultRoot()) {
    val config = File(root, "arduino-cli.yaml")
    val logFile = File(root, "last-job.log")
    private val ownCli = File(root, "bin/arduino-cli")

    val cli: File? get() = ownCli.takeIf { it.canExecute() }
        ?: System.getenv("PATH")?.split(File.pathSeparator)?.map { File(it, "arduino-cli") }?.firstOrNull { it.canExecute() }

    /** Compiler present, and the exact ESP32 core and library versions the current firmware builds with. */
    fun ready(): Boolean {
        val c = cli ?: return false
        if (!config.exists()) return false
        val cores = run(listOf(c.path, "--config-file", config.path, "core", "list"), null).second
        val libs = run(listOf(c.path, "--config-file", config.path, "lib", "list"), null).second
        fun has(list: String, name: String, version: String) =
            Regex("^${Regex.escape(name)}\\s+${Regex.escape(version)}(\\s|$)", RegexOption.MULTILINE).containsMatchIn(list)
        return has(cores, "esp32:esp32", Bundle.esp32Core) &&
            Bundle.libs.all { has(libs, it.substringBefore('@'), it.substringAfter('@')) }
    }

    /** Downloads arduino-cli (if needed), the ESP32 core and the two libraries (~1.2 GB download, ~4 GB on disk, once). */
    fun install(out: (String) -> Unit, prog: Progress = { _, _, _ -> }): Boolean {
        root.mkdirs()
        writeConfig()
        out("Compiler folder: ${root.path}")
        if (cli == null) {
            val arch = when (System.getProperty("os.arch")) { "aarch64", "arm64" -> "Linux_ARM64"; "arm" -> "Linux_ARMv7"; else -> "Linux_64bit" }
            val url = "https://downloads.arduino.cc/arduino-cli/arduino-cli_latest_$arch.tar.gz"
            out("Step 1/5 · Downloading arduino-cli ($arch) from $url")
            prog(0f, "Downloading arduino-cli", "")
            val tgz = File(root, "arduino-cli.tar.gz")
            if (!download(url, tgz, out) { got, total -> prog(0.04f * frac(got, total), "Downloading arduino-cli", mbOf(got, total)) }) {
                out("✗ Couldn't download arduino-cli. Is this computer online?"); return false
            }
            File(root, "bin").mkdirs()
            if (run(listOf("tar", "-xzf", tgz.path, "-C", File(root, "bin").path, "arduino-cli"), out).first != 0) return false
            tgz.delete()
            ownCli.setExecutable(true)
        } else out("Step 1/5 · Using arduino-cli at ${cli?.path}")
        val c = cli ?: return false
        run(listOf(c.path, "version"), out)
        val base = listOf(c.path, "--config-file", config.path)

        out("Step 2/5 · Updating the board list")
        prog(0.04f, "Updating the board list", "")
        if (run(base + listOf("core", "update-index"), out).first != 0) return false

        // Step 3: the ESP32 package. Progress = bytes in the download folder against the sizes in the package index.
        val total = coreDownloadBytes()
        val parts = coreArchiveCount()
        out("Step 3/5 · Installing ESP32 board package ${Bundle.esp32Core}: " +
            (total?.let { "%.0f MB to download in ${parts ?: "?"} parts".format(it / 1e6) } ?: "size unknown"))
        val staging = File(root, "staging")
        var installed = 0
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        val poller = Thread {
            while (!done.get()) {
                val got = dirSize(staging)
                if (installed == 0) prog(if (total != null) 0.06f + 0.70f * frac(got, total) else null, "Downloading the ESP32 package",
                                         if (total != null) mbOf(got, total) else "%.0f MB".format(got / 1e6))
                Thread.sleep(500)
            }
        }.apply { isDaemon = true; start() }
        val coreOk = try {
            run(base + listOf("core", "install", "esp32:esp32@${Bundle.esp32Core}"), { l ->
                out(l)
                if (l.trimEnd().endsWith(" installed") || l.startsWith("Installing ")) {
                    if (l.trimEnd().endsWith(" installed")) installed++
                    val n = (parts ?: 20).coerceAtLeast(1)
                    prog(0.76f + 0.16f * (installed.toFloat() / n).coerceAtMost(1f), "Unpacking the ESP32 package", "$installed of $n parts")
                }
            }, timeoutMin = 120).first == 0
        } finally { done.set(true) }
        if (!coreOk) return false

        out("Step 4/5 · Installing libraries ${Bundle.libs.joinToString()}")
        prog(0.93f, "Installing libraries", Bundle.libs.joinToString())
        if (run(base + listOf("lib", "install") + Bundle.libs, out).first != 0) return false

        out("Step 5/5 · Cleaning up the downloaded archives (%.0f MB)".format(dirSize(staging) / 1e6))
        prog(0.98f, "Cleaning up", "")
        staging.deleteRecursively()
        prog(1f, "Compiler ready", "")
        out("✓ Compiler ready")
        return true
    }

    private val hostKey get() = when (System.getProperty("os.arch")) {
        "aarch64", "arm64" -> "aarch64-linux-gnu"; "arm" -> "arm-linux-gnueabihf"; else -> "x86_64-pc-linux-gnu"
    }

    /** The ESP32 platform + every tool it needs for this computer, from the package index's own sizes. */
    private fun coreParts(): List<Long>? = runCatching {
        val idx = File(root, "data/package_esp32_index.json").takeIf { it.exists() } ?: return null
        val j = org.json.JSONObject(idx.readText())
        val pkgs = j.getJSONArray("packages")
        fun pkg(name: String) = (0 until pkgs.length()).map { pkgs.getJSONObject(it) }.firstOrNull { it.optString("name") == name }
        val esp = pkg("esp32") ?: return null
        val plats = esp.getJSONArray("platforms")
        val pl = (0 until plats.length()).map { plats.getJSONObject(it) }.firstOrNull { it.optString("version") == Bundle.esp32Core } ?: return null
        val sizes = mutableListOf(pl.optString("size").toLongOrNull() ?: 0L)
        val deps = pl.getJSONArray("toolsDependencies")
        for (i in 0 until deps.length()) {
            val d = deps.getJSONObject(i)
            val tools = pkg(d.optString("packager"))?.optJSONArray("tools") ?: continue
            val t = (0 until tools.length()).map { tools.getJSONObject(it) }
                .firstOrNull { it.optString("name") == d.optString("name") && it.optString("version") == d.optString("version") } ?: continue
            val sys = t.getJSONArray("systems")
            (0 until sys.length()).map { sys.getJSONObject(it) }.firstOrNull { it.optString("host") == hostKey }
                ?.optString("size")?.toLongOrNull()?.let { sizes += it }
        }
        sizes
    }.getOrNull()
    fun coreDownloadBytes(): Long? = coreParts()?.sum()?.takeIf { it > 0 }
    private fun coreArchiveCount(): Int? = coreParts()?.size

    /** Java's own HTTP client first (with progress); curl, then wget, if that fails. */
    private fun download(url: String, to: File, out: (String) -> Unit, onBytes: (Long, Long) -> Unit = { _, _ -> }): Boolean {
        to.delete()
        try {
            val http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(20)).build()
            val r = http.send(HttpRequest.newBuilder(URI(url)).GET().build(), HttpResponse.BodyHandlers.ofInputStream())
            if (r.statusCode() == 200) {
                val total = r.headers().firstValueAsLong("content-length").orElse(-1L)
                out("HTTP 200, ${if (total > 0) "%.1f MB".format(total / 1e6) else "size unknown"}")
                var got = 0L; var last = 0L
                r.body().use { ins -> to.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) { val n = ins.read(buf); if (n < 0) break; o.write(buf, 0, n); got += n
                        if (got - last > 256 * 1024) { last = got; onBytes(got, total) } }
                } }
                onBytes(got, total)
                if (got > 1_000_000) { out("Downloaded %.1f MB".format(got / 1e6)); return true }
            }
            out("Download: HTTP ${r.statusCode()}, trying curl/wget…")
        } catch (e: Throwable) { out("Download (Java): ${e.javaClass.simpleName} ${e.message ?: ""} — trying curl/wget…") }
        if (run(listOf("curl", "-fL", "--retry", "3", "-o", to.path, url), out).first == 0 && to.length() > 1_000_000) return true
        if (run(listOf("wget", "-O", to.path, url), out).first == 0 && to.length() > 1_000_000) return true
        return false
    }

    /**
     * Builds [sketch] for [fqbn] into [outDir], verbose (every compiler command goes to the log).
     * Progress: arduino-cli's verbose phases (sketch → libraries → core → link) map to 0..1.
     */
    fun compile(sketch: File, fqbn: String, outDir: File, out: (String) -> Unit, prog: Progress = { _, _, _ -> }): Boolean {
        val c = cli ?: run { out("arduino-cli not installed"); return false }
        var f = 0.02f; var files = 0
        prog(f, "Compiling", "preparing")
        return run(listOf(c.path, "--config-file", config.path, "compile", "-v", "--fqbn", fqbn, "--output-dir", outDir.path, sketch.path), { l ->
            out(l)
            val (nf, phase) = when {
                l.startsWith("Detecting libraries") -> 0.05f to "detecting libraries"
                l.startsWith("Compiling sketch") -> 0.10f to "compiling the sketch"
                l.startsWith("Compiling libraries") -> 0.25f to "compiling libraries"
                l.startsWith("Compiling core") -> 0.55f to "compiling the ESP32 core"
                l.startsWith("Linking everything") -> 0.85f to "linking"
                l.startsWith("Sketch uses") -> 0.97f to l.substringBefore(" of program")
                else -> f to null
            }
            if (Regex("(xtensa|riscv32)-esp.*-g(cc|\\+\\+) ").containsMatchIn(l)) files++
            if (phase != null) { f = nf; prog(f, "Compiling", phase) }
            else if (l.isNotBlank() && files > 0) prog((f + 0.0005f * files).coerceAtMost(f + 0.14f), "Compiling", "$files files")
        }).first == 0
    }

    /**
     * Uploads with esptool (verbose). Progress from esptool's "Writing at 0x… (NN %)" lines; the
     * image is written in 4 regions (bootloader, partitions, boot_app0, firmware).
     */
    fun upload(port: String, fqbn: String, buildDir: File, out: (String) -> Unit, prog: Progress = { _, _, _ -> }): Boolean {
        val c = cli ?: return false
        var region = 0; val regions = 4
        prog(0f, "Uploading", "connecting to the board")
        return run(listOf(c.path, "--config-file", config.path, "upload", "-v", "-p", port, "--fqbn", fqbn, "--input-dir", buildDir.path), { l ->
            out(l)
            val pct = Regex("\\(?(\\d{1,3}(?:\\.\\d+)?)\\s?%").find(l)?.groupValues?.get(1)?.toFloatOrNull()
            when {
                l.contains("Connecting") -> prog(0f, "Uploading", "connecting to the board (hold BOOT/PRG if it hangs here)")
                l.startsWith("Chip is") || l.startsWith("Chip type") || l.contains("Detecting chip") -> prog(0.01f, "Uploading", l.trim())
                l.contains("Writing at") && pct != null ->
                    prog(((region + pct / 100f) / regions).coerceIn(0f, 1f), "Uploading", "region ${region + 1} of $regions · ${pct.toInt()} %")
                l.trimStart().startsWith("Wrote ") -> { region = (region + 1).coerceAtMost(regions); prog(region.toFloat() / regions, "Uploading", l.trim()) }
                l.contains("Hash of data verified") -> prog(region.toFloat() / regions, "Uploading", "verified")
                l.contains("Hard resetting") -> prog(1f, "Uploading", "restarting the board")
            }
        }).first == 0
    }

    private fun writeConfig() {
        config.writeText("""
            board_manager:
              additional_urls:
                - https://espressif.github.io/arduino-esp32/package_esp32_index.json
            directories:
              data: ${File(root, "data").path}
              downloads: ${File(root, "staging").path}
              user: ${File(root, "user").path}
            network:
              connection_timeout: 120s
        """.trimIndent() + "\n")
    }

    companion object {
        fun defaultRoot(): File {
            val xdg = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }?.let(::File) ?: File(System.getProperty("user.home"), ".local/share")
            return File(xdg, "pyroigniter-tools/arduino")      // NOT inside pyroigniter/: the app installer replaces that folder
        }

        /** Runs a command, streaming its output lines to [out]. Returns (exit code, all output). */
        fun run(cmd: List<String>, out: ((String) -> Unit)?, timeoutMin: Long = 60): Pair<Int, String> {
            val all = StringBuilder()
            return try {
                val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
                p.inputStream.bufferedReader().useLines { lines -> lines.forEach { l -> all.appendLine(l); out?.invoke(l) } }
                if (!p.waitFor(timeoutMin, TimeUnit.MINUTES)) { p.destroyForcibly(); out?.invoke("Timed out"); -1 to all.toString() }
                else p.exitValue() to all.toString()
            } catch (e: Exception) { out?.invoke("Couldn't run ${cmd.first()}: ${e.message}"); -1 to all.toString() }
        }

        fun tempDir(): File = Files.createTempDirectory("pyro-fw").toFile()
    }
}
