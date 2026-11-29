package com.gus.pyroigniter.show

import android.content.Context
import org.json.JSONObject
import java.io.File

/** Shows are stored as one JSON file each in the app's private storage. */
class ShowRepository(context: Context) {
    private val dir = File(context.filesDir, "shows").apply { mkdirs() }

    fun loadAll(): List<Show> =
        dir.listFiles { f -> f.extension == "json" }.orEmpty()
            .mapNotNull { f -> runCatching { ShowJson.fromJson(JSONObject(f.readText())) }.getOrNull() }
            .sortedByDescending { it.updatedAt }

    fun save(show: Show) {
        val tmp = File(dir, "${show.id}.json.tmp")
        tmp.writeText(ShowJson.toJson(show).toString(2))
        tmp.renameTo(File(dir, "${show.id}.json"))
    }

    fun delete(id: String) { File(dir, "$id.json").delete() }

    fun exportText(show: Show): String = ShowJson.toJson(show).toString(2)

    fun importText(text: String): Show =
        ShowJson.fromJson(JSONObject(text)).copy(id = java.util.UUID.randomUUID().toString(),
                                                 updatedAt = System.currentTimeMillis())
}
