package com.gus.pyroigniter.show

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * One product in your effects vault: set it up once, place it on any show's timeline
 * as many times as you like. Every placement ([Effect] with the same itemId) shares
 * these settings, so editing the vault item updates all of them.
 */
data class VaultItem(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "New effect",
    val type: EffectType = EffectType.CAKE,
    val builtInDelayS: Double = 3.0,   // light → effect starts (time a spare!)
    val durationS: Double = 10.0,
    val updatedAt: Long = System.currentTimeMillis(),
) {
    /** A new placement of this item at [atS] on the show clock. */
    fun place(atS: Double, box: Int = 1, channel: Int = 1) = Effect(
        itemId = id, name = name, type = type, builtInDelayS = builtInDelayS, durationS = durationS,
        effectTimeS = atS, box = box, channel = channel,
    )

    fun applyTo(e: Effect) = e.copy(name = name, type = type, builtInDelayS = builtInDelayS, durationS = durationS)

    companion object {
        fun from(e: Effect) = VaultItem(e.itemId, e.name, e.type, e.builtInDelayS, e.durationS)
    }
}

object VaultJson {
    fun toJson(items: List<VaultItem>): JSONObject = JSONObject().apply {
        put("version", 1)
        put("items", JSONArray().apply {
            items.forEach { i ->
                put(JSONObject().apply {
                    put("id", i.id); put("name", i.name); put("type", i.type.name)
                    put("builtInDelayS", i.builtInDelayS); put("durationS", i.durationS); put("updatedAt", i.updatedAt)
                })
            }
        })
    }

    fun fromJson(j: JSONObject): List<VaultItem> {
        val arr = j.optJSONArray("items") ?: JSONArray()
        return (0 until arr.length()).map { n ->
            val o = arr.getJSONObject(n)
            VaultItem(
                id = o.optString("id", UUID.randomUUID().toString()),
                name = o.optString("name", "Effect"),
                type = runCatching { EffectType.valueOf(o.optString("type")) }.getOrDefault(EffectType.OTHER),
                builtInDelayS = o.optDouble("builtInDelayS", 3.0),
                durationS = o.optDouble("durationS", 10.0),
                updatedAt = o.optLong("updatedAt", 0L),
            )
        }
    }
}

/** The vault is one JSON file shared by every show. */
class VaultRepository(context: Context) {
    private val file = File(context.filesDir, "vault.json")

    fun load(): List<VaultItem> =
        runCatching { VaultJson.fromJson(JSONObject(file.readText())) }.getOrDefault(emptyList())

    fun save(items: List<VaultItem>) {
        val tmp = File(file.parentFile, "vault.json.tmp")
        tmp.writeText(VaultJson.toJson(items).toString(2))
        tmp.renameTo(file)
    }
}

/** Items used in shows that aren't in the vault yet (older shows, imports). */
fun missingVaultItems(vault: List<VaultItem>, shows: List<Show>): List<VaultItem> {
    val have = vault.map { it.id }.toSet()
    return shows.flatMap { it.effects }.filter { it.itemId !in have }.distinctBy { it.itemId }.map(VaultItem::from)
}
