package com.gus.pyroigniter.desktop.update

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.gus.pyroigniter.boot.Boot
import java.io.File
import java.util.Properties
import java.util.zip.ZipFile

/** One update file: PyroIgniter-update-<version>.pyroupdate (a small jar of the app's own classes). */
data class UpdateFile(val file: File, val version: String, val deps: String)

/** What the online feed says is newest (desktop-updates/latest.json in the GitHub repo). */
data class OnlineUpdate(val version: String, val url: String, val size: Long, val sha256: String, val notes: String, val deps: String)

/**
 * Updating the app without reinstalling it. Pick a .pyroupdate file (or drop it in Downloads,
 * where the app finds it by itself). It's checked, copied next to the app's other tools, and used from
 * the next start (Boot picks it). The installed app stays untouched, so "Go back to the installed version"
 * always works, and an update that fails to start is skipped automatically.
 */
class AppUpdates {
    private val dir = Boot.updatesDir()
    private val base: Properties = Boot.builtIn()

    /** What's running now (the update's own app.properties when an update is running). */
    val running: String = Properties().apply { AppUpdates::class.java.classLoader.getResourceAsStream("app.properties")?.use { load(it) } }
        .getProperty("version", "?")
    val installed: String = base.getProperty("version", "?")
    val runningUpdate: Boolean = System.getProperty("pyro.update.jar") != null

    /** An update newer than what's running, found in Downloads. */
    var available by mutableStateOf<UpdateFile?>(null); private set
    /** Installed and waiting for a restart. */
    var pending by mutableStateOf<String?>(null); private set
    var message by mutableStateOf<String?>(null); private set

    // ---------------------------------------------------------------- online (GitHub)
    /** Newer version found online that this install can take (same libraries). */
    var online by mutableStateOf<OnlineUpdate?>(null); private set
    /** Newer version found online that needs a full installer (different libraries). */
    var onlineNeedsInstaller by mutableStateOf<OnlineUpdate?>(null); private set
    var onlineStatus by mutableStateOf<String?>(null); private set
    var downloading by mutableStateOf(false); private set
    var downloadProgress by mutableStateOf<Float?>(null); private set
    var lastOnlineCheck = 0L; private set

    /** Asks GitHub for the newest desktop version. Quiet when offline. Call off the UI thread. */
    fun checkOnline(): OnlineUpdate? {
        lastOnlineCheck = System.currentTimeMillis()
        return try {
            val c = java.net.URI("$FEED?t=${System.currentTimeMillis() / 60000}").toURL().openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 10000; c.useCaches = false
            c.setRequestProperty("User-Agent", "PyroIgniter-Desktop/$running")
            if (c.responseCode != 200) { onlineStatus = "Couldn't check (GitHub answered ${c.responseCode})"; return null }
            val j = org.json.JSONObject(c.inputStream.bufferedReader().readText())
            val file = j.getString("file")
            val u = OnlineUpdate(j.getString("version"), if (file.startsWith("http")) file else "$REPO_RAW/$file",
                                 j.optLong("size"), j.optString("sha256"), j.optString("notes"), j.optString("deps"))
            when {
                !Boot.newer(u.version, running) || u.version == pending -> { online = null; onlineNeedsInstaller = null; onlineStatus = "Up to date ($running; newest is ${u.version})" }
                u.deps != base.getProperty("deps") -> { online = null; onlineNeedsInstaller = u
                    onlineStatus = "Version ${u.version} is out, but it needs the full installer (newer app libraries)" }
                else -> { online = u; onlineNeedsInstaller = null; onlineStatus = "Version ${u.version} is available" }
            }
            online
        } catch (e: Exception) { onlineStatus = "Couldn't check for updates (offline?)"; null }
    }

    /** Downloads the online update (progress in [downloadProgress]), checks its SHA-256 and contents, installs it. */
    fun downloadOnline(): Boolean {
        val u = online ?: return false
        if (downloading) return false
        downloading = true; downloadProgress = 0f; message = null
        val tmp = File(dir.apply { mkdirs() }, "download.pyroupdate.part")
        try {
            var url = java.net.URI(u.url).toURL(); var hops = 0
            var c: java.net.HttpURLConnection
            while (true) {
                c = url.openConnection() as java.net.HttpURLConnection
                c.instanceFollowRedirects = false; c.connectTimeout = 10000; c.readTimeout = 20000
                c.setRequestProperty("User-Agent", "PyroIgniter-Desktop/$running")
                val code = c.responseCode
                if (code in 300..399 && hops++ < 5) { url = java.net.URL(url, c.getHeaderField("Location")); c.disconnect(); continue }
                if (code != 200) error("download failed (HTTP $code)")
                break
            }
            val total = c.contentLengthLong.takeIf { it > 0 } ?: u.size
            val md = java.security.MessageDigest.getInstance("SHA-256")
            c.inputStream.use { ins -> tmp.outputStream().use { o ->
                val buf = ByteArray(64 * 1024); var got = 0L
                while (true) { val n = ins.read(buf); if (n < 0) break; o.write(buf, 0, n); md.update(buf, 0, n); got += n
                    if (total > 0) downloadProgress = (got.toFloat() / total).coerceIn(0f, 1f) }
            } }
            val sha = md.digest().joinToString("") { "%02x".format(it) }
            if (u.sha256.isNotBlank() && !sha.equals(u.sha256, true)) error("the download is damaged (checksum mismatch) — try again")
            val f = File(dir, "PyroIgniter-update-${u.version}.pyroupdate").also { it.delete(); tmp.renameTo(it) }
            val ok = install(f)
            f.delete()
            if (ok) { online = null; onlineStatus = "Installed ${u.version} — restart to use it" }
            return ok
        } catch (e: Exception) {
            message = "✗ Couldn't download the update: ${e.message}"
            return false
        } finally { tmp.delete(); downloading = false }
    }

    /** Call once the window is up: the update started fine, so it isn't a crash candidate any more. */
    fun markStarted() { runCatching { File(dir, "starting").delete() } }

    fun read(f: File): UpdateFile? = runCatching {
        ZipFile(f).use { z ->
            val e = z.getEntry("app.properties") ?: return null
            if (z.getEntry(Boot.MAIN.replace('.', '/') + ".class") == null) return null
            val p = Properties().apply { z.getInputStream(e).use { load(it) } }
            UpdateFile(f, p.getProperty("version") ?: return null, p.getProperty("deps") ?: "")
        }
    }.getOrNull()

    /** Why [u] can't be installed, or null. */
    fun problem(u: UpdateFile?): String? = when {
        u == null -> "That isn't a PyroIgniter update file"
        u.deps != base.getProperty("deps") ->
            "Update ${u.version} needs newer app libraries than this install has: install the full ${u.version} package once (.deb or Lubuntu installer)"
        !Boot.newer(u.version, running) -> "Update ${u.version} isn't newer than what's running ($running)"
        else -> null
    }

    /** Looks in ~/Downloads (and the desktop) for update files newer than what's running. */
    fun scanDownloads() {
        val home = File(System.getProperty("user.home"))
        val dirs = listOf(xdgDir("DOWNLOAD") ?: File(home, "Downloads"), File(home, "Downloads"), xdgDir("DESKTOP") ?: File(home, "Desktop")).distinct()
        available = dirs.flatMap { d -> d.listFiles { f -> f.name.startsWith("PyroIgniter-update-") && f.name.endsWith(".pyroupdate") }?.toList() ?: emptyList() }
            .mapNotNull { read(it) }.filter { problem(it) == null && it.version != pending }
            .maxWithOrNull { a, b -> if (Boot.newer(a.version, b.version)) 1 else if (a.version == b.version) 0 else -1 }
    }

    /** Copies the update in place; it's used from the next start. */
    fun install(f: File): Boolean {
        val u = read(f)
        problem(u)?.let { message = "✗ $it"; return false }
        u!!
        return runCatching {
            dir.mkdirs()
            val name = "app-${u.version}.jar"
            f.copyTo(File(dir, name), overwrite = true)
            File(dir, "failed-${u.version}").delete()
            File(dir, "current.properties").writeText("version=${u.version}\njar=$name\ndeps=${u.deps}\n")
            // old update jars aren't needed
            dir.listFiles { x -> x.name.startsWith("app-") && x.name.endsWith(".jar") && x.name != name }?.forEach { it.delete() }
            pending = u.version
            if (available?.version == u.version) available = null
            message = "✓ Update ${u.version} installed. Restart the app to use it."
            true
        }.getOrElse { message = "✗ Couldn't install the update: ${it.message}"; false }
    }

    /** Back to the version the .deb / installer put on this computer (from the next start). */
    fun revert() {
        File(dir, "current.properties").delete()
        pending = null
        message = "Going back to the installed version $installed from the next start."
    }

    /** Starts a new copy of the app (the caller then closes this one). False if we can't tell how. */
    fun relaunch(): Boolean {
        val launcher = System.getProperty("jpackage.app-path")?.takeIf { File(it).canExecute() }
            ?: ProcessHandle.current().info().command().orElse(null)?.takeIf { it.endsWith("PyroIgniter") }
            ?: return false
        return runCatching { ProcessBuilder(launcher).inheritIO().start(); true }.getOrDefault(false)
    }

    companion object {
        /** Where updates are published (override with -Dpyro.updateFeed=… for testing). */
        val REPO_RAW: String = System.getProperty("pyro.updateRepoRaw") ?: "https://raw.githubusercontent.com/gusgusflying/pyroigniter/main"
        val FEED: String = System.getProperty("pyro.updateFeed") ?: "$REPO_RAW/desktop-updates/latest.json"
        const val REPO_PAGE = "https://github.com/gusgusflying/pyroigniter"
    }

    private fun xdgDir(kind: String): File? = runCatching {
        val p = ProcessBuilder("xdg-user-dir", kind).redirectErrorStream(true).start()
        p.inputStream.bufferedReader().readText().trim().takeIf { p.waitFor() == 0 && it.isNotEmpty() }?.let(::File)
    }.getOrNull()
}
