package com.gus.pyroigniter.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.gus.pyroigniter.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** The newest release on GitHub that has an APK attached. */
data class Release(val version: String, val title: String, val notes: String, val apkUrl: String, val apkName: String, val size: Long)

data class UpdateUi(
    val repo: String = "",
    val checking: Boolean = false,
    val latest: Release? = null,           // newer than this app; null = up to date / unknown
    val lastCheck: String? = null,         // human result of the last check
    val dismissed: Boolean = false,        // "Later" this session
    val downloading: Boolean = false,
    val progress: Float? = null,           // 0..1, null = size unknown
    val downloaded: Long = 0,
    val error: String? = null,
    val needsPermission: Boolean = false,  // waiting for "Install unknown apps"
) {
    val current get() = BuildConfig.VERSION_NAME
}

/**
 * Checks the GitHub repo (latest.json on main, else the newest Release) every time the app is opened,
 * downloads the APK attached to a newer release, checks it's really this app, newer, and signed
 * with the same key, then hands it to Android's package installer.
 * Releases are tagged with the version name: v3.8, 3.9.1 …
 */
class AppUpdater(private val ctx: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = ctx.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val _ui = MutableStateFlow(UpdateUi(repo = prefs.getString("repo", null)?.takeIf { it.isNotBlank() } ?: BuildConfig.UPDATE_REPO))
    val ui: StateFlow<UpdateUi> = _ui
    private var lastCheckAt = 0L
    private var job: Job? = null
    private var readyApk: File? = null

    fun setRepo(repo: String) {
        val r = repo.trim().removePrefix("https://github.com/").removeSuffix("/").removeSuffix(".git")
        prefs.edit().putString("repo", r).apply()
        _ui.update { it.copy(repo = r, latest = null, lastCheck = null, error = null) }
        check(force = true)
    }

    /** On every open; at most once a minute unless [force]. Quiet when offline. */
    fun check(force: Boolean = false) {
        val repo = _ui.value.repo
        if (repo.isBlank() || !repo.contains('/')) { _ui.update { it.copy(lastCheck = "No update source set") }; return }
        if (_ui.value.checking || _ui.value.downloading) return
        if (!force && System.currentTimeMillis() - lastCheckAt < 60_000) return
        lastCheckAt = System.currentTimeMillis()
        _ui.update { it.copy(checking = true, error = null) }
        scope.launch {
            val r = runCatching { fetchLatest(repo) }
            _ui.update { s ->
                r.fold(
                    onSuccess = { rel ->
                        when {
                            rel == null -> s.copy(checking = false, latest = null, lastCheck = "No release with an APK yet in $repo")
                            newer(rel.version, BuildConfig.VERSION_NAME) -> s.copy(checking = false, latest = rel,
                                dismissed = if (force) false else s.dismissed, lastCheck = "Version ${rel.version} is available")
                            else -> s.copy(checking = false, latest = null, lastCheck = "Up to date (${BuildConfig.VERSION_NAME}, newest is ${rel.version})")
                        }
                    },
                    onFailure = { e -> s.copy(checking = false, lastCheck = "Couldn't check: ${e.message ?: e.javaClass.simpleName}") },
                )
            }
        }
    }

    fun later() = _ui.update { it.copy(dismissed = true) }

    /**
     * 1) latest.json on the repo's main branch: {"version":"3.9","notes":"…","apk":"apk/PyroIgniter-v3.9.apk","size":7000000}
     * 2) otherwise the newest GitHub Release with an .apk attached.
     */
    private fun fetchLatest(repo: String): Release? {
        fromManifest(repo)?.let { return it }
        return fromReleases(repo)
    }

    private fun get(url: String, accept: String? = null): Pair<Int, String?> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 6000; c.readTimeout = 8000; c.useCaches = false
        accept?.let { c.setRequestProperty("Accept", it) }
        c.setRequestProperty("User-Agent", "PyroIgniter-Android/${BuildConfig.VERSION_NAME}")
        return try { val code = c.responseCode; code to (if (code == 200) c.inputStream.bufferedReader().readText() else null) } finally { c.disconnect() }
    }

    private fun fromManifest(repo: String): Release? {
        val (code, body) = get("https://raw.githubusercontent.com/$repo/main/latest.json?t=${System.currentTimeMillis() / 60000}")
        if (code == 404 || body == null) return null
        val j = JSONObject(body)
        val apk = j.optString("apk").ifBlank { return null }
        val url = if (apk.startsWith("http")) apk else "https://raw.githubusercontent.com/$repo/main/$apk"
        return Release(version = j.optString("version").trimStart('v', 'V'), title = "PyroIgniter ${j.optString("version")}",
                       notes = j.optString("notes").trim(), apkUrl = url, apkName = url.substringAfterLast('/'), size = j.optLong("size"))
    }

    private fun fromReleases(repo: String): Release? {
        val (code, body) = get("https://api.github.com/repos/$repo/releases/latest", "application/vnd.github+json")
        if (code == 404) return null
        if (code != 200 || body == null) error("GitHub answered $code")
        val j = JSONObject(body)
        val assets = j.optJSONArray("assets") ?: return null
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.optString("name").endsWith(".apk", true) } ?: return null
        val tag = j.optString("tag_name")
        return Release(
            version = tag.trimStart('v', 'V'), title = j.optString("name").ifBlank { tag },
            notes = j.optString("body").trim(), apkUrl = apk.optString("browser_download_url"),
            apkName = apk.optString("name"), size = apk.optLong("size"),
        )
    }

    /** Downloads the APK (progress in [ui]), verifies it, then opens the installer. */
    fun downloadAndInstall() {
        val rel = _ui.value.latest ?: return
        if (_ui.value.downloading) return
        readyApk?.takeIf { it.exists() }?.let { install(it); return }
        _ui.update { it.copy(downloading = true, progress = 0f, downloaded = 0, error = null) }
        job = scope.launch {
            val dir = File(ctx.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
            val out = File(dir, "PyroIgniter-${rel.version}.apk")
            try {
                var url = URL(rel.apkUrl)
                var c: HttpURLConnection
                var hops = 0
                while (true) {                                   // GitHub redirects to its file host
                    c = url.openConnection() as HttpURLConnection
                    c.instanceFollowRedirects = false; c.connectTimeout = 10000; c.readTimeout = 20000
                    c.setRequestProperty("User-Agent", "PyroIgniter-Android/${BuildConfig.VERSION_NAME}")
                    val code = c.responseCode
                    if (code in 300..399 && hops++ < 5) { url = URL(url, c.getHeaderField("Location")); c.disconnect(); continue }
                    if (code != 200) error("download failed (HTTP $code)")
                    break
                }
                val total = c.contentLengthLong.takeIf { it > 0 } ?: rel.size
                c.inputStream.use { ins -> out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024); var got = 0L; var last = 0L
                    while (true) {
                        val n = ins.read(buf); if (n < 0) break
                        o.write(buf, 0, n); got += n
                        if (got - last > 128 * 1024) { last = got
                            _ui.update { it.copy(downloaded = got, progress = if (total > 0) (got.toFloat() / total).coerceIn(0f, 1f) else null) } }
                    }
                    _ui.update { it.copy(downloaded = got, progress = 1f) }
                } }
                c.disconnect()
                verify(out)?.let { error(it) }
                readyApk = out
                _ui.update { it.copy(downloading = false) }
                install(out)
            } catch (e: Exception) {
                out.delete()
                _ui.update { it.copy(downloading = false, progress = null, error = e.message ?: "download failed") }
            }
        }
    }

    fun cancel() { job?.cancel(); _ui.update { it.copy(downloading = false, progress = null) } }

    /** null = fine; otherwise why it must not be installed. */
    @Suppress("DEPRECATION")
    private fun verify(apk: File): String? {
        val pm = ctx.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val info = pm.getPackageArchiveInfo(apk.path, flags) ?: return "the download isn't a valid APK"
        if (info.packageName != ctx.packageName) return "that APK is a different app (${info.packageName})"
        val mine = pm.getPackageInfo(ctx.packageName, flags)
        if (versionCode(info) <= versionCode(mine)) return "that APK isn't newer than the installed app"
        if (signers(info) != signers(mine))
            return "that APK is signed with a different key, so Android won't install it over this app. " +
                   "Export your shows, uninstall PyroIgniter, then install the new APK."
        return null
    }

    @Suppress("DEPRECATION")
    private fun versionCode(p: PackageInfo) = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun signers(p: PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }
                   else p.signatures
        return sigs.orEmpty().map { it.toCharsString() }.toSet()
    }

    /** Android's installer takes it from here (the user taps Install / Update). */
    fun install(apk: File) {
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            _ui.update { it.copy(needsPermission = true) }
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        _ui.update { it.copy(needsPermission = false) }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.updates", apk)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Back from the "Install unknown apps" screen: carry on if it was allowed. */
    fun onResume() {
        if (!_ui.value.needsPermission) return
        val apk = readyApk ?: return
        if (Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()) install(apk)
        else _ui.update { it.copy(needsPermission = false, error = "Allow \"Install unknown apps\" for PyroIgniter to update it") }
    }

    companion object {
        fun newer(a: String, b: String): Boolean {
            val x = a.split('.', '-').map { it.toIntOrNull() ?: 0 }; val y = b.split('.', '-').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(x.size, y.size)) { val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }; if (d != 0) return d > 0 }
            return false
        }
    }
}
