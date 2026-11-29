package com.gus.pyroigniter.show

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class EffectType(val label: String) {
    CAKE("Cake"), SHELL("Shell / mortar"), FOUNTAIN("Fountain"), MINE("Mine"),
    COMET("Comet / candle"), WHEEL("Wheel / set piece"), OTHER("Other");
}

/**
 * One firework item in the show.
 *
 * [effectTimeS]   when you want the effect to START (show clock, e.g. synced to music).
 * [builtInDelayS] the item's own safety-fuse time from ignition to effect (measure it!).
 * [box]           which firing box (1, 2, 3 ...) the item is wired to.
 * [channel]       firing channel on that box whose e-match lights this item.
 *
 * Several effects can share a channel: the earliest one is lit directly by the e-match,
 * later ones are chained from it with a delay fuse whose length the planner calculates.
 */
data class Effect(
    val id: String = UUID.randomUUID().toString(),
    /** Copies of the same product share an itemId and always share name/type/fuse/duration. */
    val itemId: String = UUID.randomUUID().toString(),
    val name: String = "New effect",
    val type: EffectType = EffectType.CAKE,
    val box: Int = 1,
    val channel: Int = 1,
    val effectTimeS: Double = 0.0,
    val builtInDelayS: Double = 0.0,
    val durationS: Double = 10.0,
) {
    /** Show-clock time this item's own fuse must be lit. */
    val lightTimeS get() = effectTimeS - builtInDelayS

    /** Same product, so take [src]'s product settings (keeps this copy's id, time, box, channel). */
    fun withItemSettingsOf(src: Effect) = copy(itemId = src.itemId, name = src.name, type = src.type,
                                               builtInDelayS = src.builtInDelayS, durationS = src.durationS)
}

/** Replace [e] in the show and copy its product settings onto every linked copy. */
fun Show.withEffect(e: Effect): Show =
    copy(effects = effects.filterNot { it.id == e.id }.map { if (it.itemId == e.itemId) it.withItemSettingsOf(e) else it } + e)

fun Show.copiesOf(e: Effect) = effects.count { it.itemId == e.itemId }

/** Per-show rigging settings used by the planner. */
data class RigSettings(
    val fuseName: String = "Visco",
    val fuseSecondsPerInch: Double = 2.5,   // ≈30 s/ft — MEASURE your own roll
    val spliceAllowanceIn: Double = 2.0,    // extra fuse per chained connection
    val fuseSparePercent: Int = 25,
    val matchesPerCue: Int = 1,             // 2 = redundant matches on each channel
    val spareMatches: Int = 2,
    val boardChannels: Int = 8,             // channels per box
    val boxes: Int = 1,                     // firing boxes used by this show
    val autoChannels: Boolean = true,       // app picks box + channel for every effect
    // igniters (desktop 2.6+; the phone app doesn't use these yet and drops them if it re-saves the show)
    val matchType: String = "MJG Firewire",
    val firingVolts: Double = 12.0,         // firing battery
    val boxOhms: Double = 2.0,              // series resistance in each box channel (limit resistor + MOSFET)
    val leadOhms: Double = 0.5,             // firing wire, both conductors (meter a loop to know yours)
)

data class Show(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Untitled show",
    val notes: String = "",
    val rig: RigSettings = RigSettings(),
    val effects: List<Effect> = emptyList(),
    val layout: SiteLayout = SiteLayout(),
    val updatedAt: Long = System.currentTimeMillis(),
)

// ------------------------------------------------------------------- JSON
object ShowJson {
    fun toJson(s: Show): JSONObject = JSONObject().apply {
        put("version", 2)
        put("id", s.id); put("name", s.name); put("notes", s.notes); put("updatedAt", s.updatedAt)
        put("rig", JSONObject().apply {
            put("fuseName", s.rig.fuseName)
            put("fuseSecondsPerInch", s.rig.fuseSecondsPerInch)
            put("spliceAllowanceIn", s.rig.spliceAllowanceIn)
            put("fuseSparePercent", s.rig.fuseSparePercent)
            put("matchesPerCue", s.rig.matchesPerCue)
            put("spareMatches", s.rig.spareMatches)
            put("boardChannels", s.rig.boardChannels)
            put("boxes", s.rig.boxes)
            put("autoChannels", s.rig.autoChannels)
            put("matchType", s.rig.matchType); put("firingVolts", s.rig.firingVolts)
            put("boxOhms", s.rig.boxOhms); put("leadOhms", s.rig.leadOhms)
        })
        put("layout", LayoutJson.toJson(s.layout))
        put("effects", JSONArray().apply {
            s.effects.forEach { e ->
                put(JSONObject().apply {
                    put("id", e.id); put("itemId", e.itemId); put("name", e.name); put("type", e.type.name)
                    put("box", e.box); put("channel", e.channel); put("effectTimeS", e.effectTimeS)
                    put("builtInDelayS", e.builtInDelayS); put("durationS", e.durationS)
                })
            }
        })
    }

    fun fromJson(j: JSONObject): Show {
        val r = j.optJSONObject("rig") ?: JSONObject()
        val d = RigSettings()
        val rig = RigSettings(
            fuseName = r.optString("fuseName", d.fuseName),
            fuseSecondsPerInch = r.optDouble("fuseSecondsPerInch", d.fuseSecondsPerInch),
            spliceAllowanceIn = r.optDouble("spliceAllowanceIn", d.spliceAllowanceIn),
            fuseSparePercent = r.optInt("fuseSparePercent", d.fuseSparePercent),
            matchesPerCue = r.optInt("matchesPerCue", d.matchesPerCue),
            spareMatches = r.optInt("spareMatches", d.spareMatches),
            boardChannels = r.optInt("boardChannels", d.boardChannels),
            boxes = r.optInt("boxes", d.boxes).coerceIn(1, 8),
            // shows saved before v3.3 had hand-picked channels: keep them unless told otherwise
            autoChannels = r.optBoolean("autoChannels", false),
            matchType = r.optString("matchType", d.matchType),
            firingVolts = r.optDouble("firingVolts", d.firingVolts),
            boxOhms = r.optDouble("boxOhms", d.boxOhms),
            leadOhms = r.optDouble("leadOhms", d.leadOhms),
        )
        val arr = j.optJSONArray("effects") ?: JSONArray()
        val effects = (0 until arr.length()).map { i ->
            val e = arr.getJSONObject(i)
            Effect(
                id = e.optString("id", UUID.randomUUID().toString()),
                // older shows: effects with the same name count as copies of one item
                itemId = e.optString("itemId", "").ifEmpty { "name:" + e.optString("name", "Effect").trim().lowercase() },
                name = e.optString("name", "Effect"),
                type = runCatching { EffectType.valueOf(e.optString("type")) }.getOrDefault(EffectType.OTHER),
                box = e.optInt("box", 1),
                channel = e.optInt("channel", 1),
                effectTimeS = e.optDouble("effectTimeS", 0.0),
                builtInDelayS = e.optDouble("builtInDelayS", 0.0),
                durationS = e.optDouble("durationS", 10.0),
            )
        }
        return Show(
            id = j.optString("id", UUID.randomUUID().toString()),
            name = j.optString("name", "Imported show"),
            notes = j.optString("notes", ""),
            rig = rig, effects = effects,
            layout = LayoutJson.fromJson(j.optJSONObject("layout")),
            updatedAt = j.optLong("updatedAt", System.currentTimeMillis()),
        )
    }
}
