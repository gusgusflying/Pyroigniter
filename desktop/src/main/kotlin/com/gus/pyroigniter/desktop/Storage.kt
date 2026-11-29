package com.gus.pyroigniter.desktop

import com.gus.pyroigniter.show.Show
import com.gus.pyroigniter.show.ShowJson
import com.gus.pyroigniter.show.VaultItem
import com.gus.pyroigniter.show.VaultJson
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties
import java.util.UUID

/** Desktop-only extras for a show. Kept in the library file under "desktop"; the phone ignores them. */
data class DesktopExtras(
    val musicPath: String? = null,
    val musicOffsetS: Double = 0.0,   // show time at which the music starts
)

/**
 * The show library: one JSON file per show (the same format the Android app stores and
 * exports), plus the shared effects vault. Lives in ~/PyroIgniter unless PYRO_HOME is set.
 */
class Storage(val root: File = defaultRoot()) {
    val showsDir = File(root, "shows")
    private val vaultFile = File(root, "vault.json")
    private val settingsFile = File(root, "desktop-settings.properties")

    init { showsDir.mkdirs() }

    fun loadShows(): List<Pair<Show, DesktopExtras>> =
        showsDir.listFiles { f -> f.extension == "json" }.orEmpty().mapNotNull { f ->
            runCatching {
                val j = JSONObject(f.readText())
                ShowJson.fromJson(j) to extrasFrom(j.optJSONObject("desktop"))
            }.getOrNull()
        }.sortedByDescending { it.first.updatedAt }

    fun saveShow(show: Show, extras: DesktopExtras) {
        val j = ShowJson.toJson(show)
        if (extras != DesktopExtras()) j.put("desktop", JSONObject().apply {
            extras.musicPath?.let { put("musicPath", it) }
            put("musicOffsetS", extras.musicOffsetS)
        })
        atomicWrite(File(showsDir, "${show.id}.json"), j.toString(2))
    }

    fun deleteShow(id: String) { File(showsDir, "$id.json").delete() }

    private val catalogFile = File(root, "catalog.json")
    fun loadCatalog(): List<com.gus.pyroigniter.desktop.catalog.CatalogItem> =
        runCatching { com.gus.pyroigniter.desktop.catalog.CatalogJson.fromJson(org.json.JSONObject(catalogFile.readText())) }.getOrDefault(emptyList())
    fun saveCatalog(items: List<com.gus.pyroigniter.desktop.catalog.CatalogItem>) =
        atomicWrite(catalogFile, com.gus.pyroigniter.desktop.catalog.CatalogJson.toJson(items).toString(1))

    fun loadVault(): List<VaultItem> =
        runCatching { VaultJson.fromJson(JSONObject(vaultFile.readText())) }.getOrDefault(emptyList())

    fun saveVault(items: List<VaultItem>) = atomicWrite(vaultFile, VaultJson.toJson(items).toString(2))

    /** Same text the phone's Export produces, so the phone's Import reads it. */
    fun exportText(show: Show): String = ShowJson.toJson(show).toString(2)

    /** Imported shows get a fresh id (like the phone), so they never overwrite one you have. */
    fun importText(text: String): Show =
        ShowJson.fromJson(JSONObject(text)).copy(id = UUID.randomUUID().toString(), updatedAt = System.currentTimeMillis())

    fun loadSettings(): Properties = Properties().apply {
        runCatching { settingsFile.inputStream().use { load(it) } }
    }

    fun saveSettings(p: Properties) {
        runCatching { settingsFile.outputStream().use { p.store(it, "PyroIgniter Show Creator") } }
    }

    private fun extrasFrom(j: JSONObject?) = if (j == null) DesktopExtras() else DesktopExtras(
        musicPath = j.optString("musicPath", "").ifEmpty { null },
        musicOffsetS = j.optDouble("musicOffsetS", 0.0),
    )

    companion object {
        fun defaultRoot(): File = System.getenv("PYRO_HOME")?.let(::File)
            ?: File(System.getProperty("user.home"), "PyroIgniter")

        fun atomicWrite(target: File, text: String) {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, target.name + ".tmp")
            tmp.writeText(text)
            runCatching { Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE) }
                .recoverCatching { Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING) }
                .getOrThrow()
        }
    }
}
