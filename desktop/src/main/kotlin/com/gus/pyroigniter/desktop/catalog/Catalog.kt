package com.gus.pyroigniter.desktop.catalog

import com.gus.pyroigniter.show.EffectType
import com.gus.pyroigniter.show.VaultItem
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * One product from an imported supplier list (or your own): searchable, and added to your
 * Effects vault / the open show in one click.
 *  [fuseDelayS] = ignition → effect (the "prefire": fuse time + lift), what the planner calls the built-in delay.
 *  [timedByYou] = you measured it on a spare (the list's figure is only a starting point).
 */
data class CatalogItem(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val maker: String = "",
    val partNo: String = "",
    val type: EffectType = EffectType.CAKE,
    val shots: Int = 0,
    val fuseDelayS: Double? = null,
    val durationS: Double? = null,
    val sizeText: String = "",
    val source: String = "",
    val timedByYou: Boolean = false,
) {
    fun matches(q: String): Boolean {
        if (q.isBlank()) return true
        val hay = "$name $maker $partNo $sizeText $source ${type.label}".lowercase()
        return q.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }.all { it in hay }
    }

    fun toVault() = VaultItem(name = name, type = type, builtInDelayS = fuseDelayS ?: 3.0, durationS = durationS ?: 10.0)
}

object CatalogJson {
    fun toJson(items: List<CatalogItem>) = JSONObject().put("version", 1).put("items", JSONArray().apply {
        items.forEach { c -> put(JSONObject().put("id", c.id).put("name", c.name).put("maker", c.maker).put("part", c.partNo)
            .put("type", c.type.name).put("shots", c.shots).put("delay", c.fuseDelayS ?: JSONObject.NULL)
            .put("dur", c.durationS ?: JSONObject.NULL).put("size", c.sizeText).put("source", c.source).put("timed", c.timedByYou)) }
    })

    fun fromJson(j: JSONObject): List<CatalogItem> {
        val a = j.optJSONArray("items") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            CatalogItem(o.optString("id", UUID.randomUUID().toString()), o.optString("name"), o.optString("maker"), o.optString("part"),
                runCatching { EffectType.valueOf(o.optString("type")) }.getOrDefault(EffectType.OTHER), o.optInt("shots"),
                if (o.isNull("delay")) null else o.optDouble("delay"), if (o.isNull("dur")) null else o.optDouble("dur"),
                o.optString("size"), o.optString("source"), o.optBoolean("timed"))
        }
    }
}

/**
 * Reads a product list exported from a spreadsheet (CSV, or tab-separated "Unicode Text"),
 * matching columns by name. Understands the column names used by Finale 3D inventory files
 * (Part Number, Description, Type, Category, Prefire, Duration, Manufacturer, Tubes, Fuse Delay)
 * and common supplier ones (Name, Product, Item, Shots, Lift, Delay, Brand, SKU, Size).
 * Times are seconds; a column whose values are mostly over 60 is taken as milliseconds.
 */
object CatalogImport {
    data class Result(val items: List<CatalogItem>, val skipped: Int, val columns: Map<String, String>, val problems: List<String>)

    private val aliases = mapOf(
        "name" to listOf("description", "name", "product", "product name", "item", "item name", "effect", "title"),
        "part" to listOf("part number", "partnumber", "part", "item number", "item #", "sku", "code", "product id", "productid", "catalog number", "no"),
        "maker" to listOf("manufacturer", "brand", "maker", "supplier", "vendor", "importer"),
        "makerPart" to listOf("manufacturer part number", "manufacturerpartnumber", "mfr part", "mfg part number"),
        "type" to listOf("type", "category", "parttype", "subtype", "kind", "class"),
        "shots" to listOf("shots", "tubes", "numtubes", "shot count", "# shots", "number of shots"),
        "delay" to listOf("prefire", "internaldelay", "fuse delay", "fusedelay", "fuse time", "lift time", "lift", "delay", "prefire time", "pft", "breaktime"),
        "duration" to listOf("duration", "duration s", "duration (s)", "time", "length s"),
        "size" to listOf("size", "caliber", "calibre", "weight", "grams", "bore"),
    )

    fun parse(text: String, source: String): Result {
        val rows = splitRows(text.removePrefix("﻿"))
        if (rows.isEmpty()) return Result(emptyList(), 0, emptyMap(), listOf("The file is empty"))
        val header = rows.first().map { it.trim().lowercase() }
        val col = HashMap<String, Int>()
        val used = HashMap<String, String>()
        for ((key, names) in aliases) {
            val i = names.firstNotNullOfOrNull { n -> header.indexOf(n).takeIf { it >= 0 } } ?: continue
            if (key == "delay" && header[i] == "fuse delay" && header.contains("prefire")) continue   // Finale: Prefire is the one we want
            col[key] = i; used[key] = rows.first()[i].trim()
        }
        // Finale files with both: prefire = fuse delay + lift; prefer Prefire
        header.indexOf("prefire").takeIf { it >= 0 }?.let { col["delay"] = it; used["delay"] = rows.first()[it].trim() }
        if ("name" !in col && "part" !in col) return Result(emptyList(), rows.size - 1, used,
            listOf("No name / description or part number column found. Headers seen: " + rows.first().joinToString(", ")))
        val body = rows.drop(1).filter { r -> r.any { it.isNotBlank() } }
        fun cell(r: List<String>, k: String) = col[k]?.let { r.getOrNull(it)?.trim() }.orEmpty()
        val delayMs = looksLikeMs(body.map { cell(it, "delay") })
        val durMs = looksLikeMs(body.map { cell(it, "duration") })
        var skipped = 0
        val items = body.mapNotNull { r ->
            val name = cell(r, "name").ifEmpty { cell(r, "part") }
            if (name.isEmpty()) { skipped++; return@mapNotNull null }
            val typeText = cell(r, "type")
            CatalogItem(
                name = name, maker = cell(r, "maker"),
                partNo = cell(r, "part").ifEmpty { cell(r, "makerPart") },
                type = typeOf(typeText, name), shots = number(cell(r, "shots"))?.toInt() ?: shotsIn(name),
                fuseDelayS = number(cell(r, "delay"))?.let { if (delayMs) it / 1000 else it },
                durationS = number(cell(r, "duration"))?.let { if (durMs) it / 1000 else it },
                sizeText = cell(r, "size"), source = source,
            )
        }
        val problems = buildList {
            if ("delay" !in col) add("No fuse delay / prefire column: time a spare of each product before using it")
            if ("duration" !in col) add("No duration column")
        }
        return Result(items, skipped, used, problems)
    }

    private fun looksLikeMs(vals: List<String>): Boolean {
        val n = vals.mapNotNull { number(it) }
        return n.isNotEmpty() && n.count { it > 60 } * 2 > n.size
    }

    /** "3.5", "3,5", "3.5s", "3.5 sec", "0:38" (m:ss). */
    fun number(s: String): Double? {
        val t = s.trim().lowercase().removeSuffix("seconds").removeSuffix("secs").removeSuffix("sec").removeSuffix("s").removeSuffix("ms").trim()
        if (t.isEmpty()) return null
        Regex("^(\\d+):(\\d{1,2}(?:\\.\\d+)?)$").find(t)?.let { m -> return m.groupValues[1].toDouble() * 60 + m.groupValues[2].toDouble() }
        return t.replace(',', '.').toDoubleOrNull()
    }

    private fun shotsIn(name: String) = Regex("(\\d+)\\s*(?:shot|shots|sh)\\b", RegexOption.IGNORE_CASE).find(name)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    fun typeOf(typeText: String, name: String): EffectType {
        val t = "$typeText $name".lowercase()
        return when {
            listOf("shell", "mortar", "artillery", "canister", "ball").any { it in t } -> EffectType.SHELL
            listOf("fountain", "gerb", "cone").any { it in t } -> EffectType.FOUNTAIN
            "mine" in t -> EffectType.MINE
            listOf("comet", "candle", "single shot", "roman").any { it in t } -> EffectType.COMET
            listOf("wheel", "set piece", "lance", "spinner").any { it in t } -> EffectType.WHEEL
            listOf("cake", "multi", "shot", "repeater", "500g", "350g", "200g", "barrage", "fan").any { it in t } -> EffectType.CAKE
            else -> EffectType.OTHER
        }
    }

    /** CSV (quotes, doubled quotes, newlines in quotes) or tab-separated, whichever the header uses. */
    fun splitRows(text: String): List<List<String>> {
        val first = text.lineSequence().firstOrNull().orEmpty()
        val sep = if (first.count { it == '\t' } > first.count { it == ',' } && first.count { it == '\t' } >= first.count { it == ';' }) '\t'
                  else if (first.count { it == ';' } > first.count { it == ',' }) ';' else ','
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>(); val cell = StringBuilder(); var q = false; var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                q && c == '"' && i + 1 < text.length && text[i + 1] == '"' -> { cell.append('"'); i++ }
                c == '"' && (cell.isEmpty() || q) -> q = !q
                !q && c == sep -> { row.add(cell.toString()); cell.clear() }
                !q && (c == '\n' || c == '\r') -> {
                    if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    row.add(cell.toString()); cell.clear(); rows.add(row); row = ArrayList()
                }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row.add(cell.toString()); rows.add(row) }
        return rows
    }
}

/**
 * Fuse types and typical burn rates (seconds per inch). Typical only: rates vary roll to roll,
 * so the planner uses the rate you set for the show, and you should time a sample of your roll.
 */
data class FuseType(val name: String, val minSPerIn: Double, val maxSPerIn: Double, val display: String, val use: String) {
    val nominalSPerIn get() = (minSPerIn + maxSPerIn) / 2
}

object Fuses {
    val all = listOf(
        FuseType("Visco (standard)", 25.0 / 12, 30.0 / 12, "25–30 s/ft", "Chaining consumer items; the usual delay fuse"),
        FuseType("Slow visco", 35.0 / 12, 38.0 / 12, "35–38 s/ft", "Longer delays with less fuse"),
        FuseType("American visco", 38.0 / 12, 42.0 / 12, "about 40 s/ft", "Slow, consistent safety fuse"),
        FuseType("Quick visco", 0.1 / 12, 0.4 / 12, "0.1–0.4 s/ft", "Near-instant chains between items (not a delay)"),
        FuseType("Time fuse", 2.0, 3.0, "2–3 s/in", "Precise short delays"),
        FuseType("Black match (bare)", 0.9, 1.1, "about 1 in/s", "Slow pass-fire, unconfined"),
        FuseType("Quickmatch (piped)", 1.0 / (20 * 12), 1.0 / (10 * 12), "10–20+ ft/s", "Instant chains: everything fires together"),
    )
    fun byName(n: String) = all.firstOrNull { it.name.equals(n, ignoreCase = true) || it.name.startsWith(n, ignoreCase = true) }
}

/** Electric igniters (e-matches / clip-on igniters) and what they need to fire. */
data class MatchType(
    val name: String, val ohms: Double, val ohmsMax: Double = ohms, val noFireA: Double?, val allFireA: Double,
    val recommendedA: Double, val maxTestA: Double?, val note: String,
)

object Matches {
    val all = listOf(
        MatchType("MJG Firewire", 1.0, 1.2, 0.30, 0.60, 1.00, 0.040, "Consumer-legal e-match; 0.75 A recommended minimum, 1 A nominal"),
        MatchType("MJG J-Tek", 1.0, 1.2, 0.30, 0.75, 1.25, 0.040, "Professional e-match (ATF license)"),
        MatchType("Davey Bickford 2001/2004", 1.6, 1.9, 0.20, 0.60, 1.00, 0.010, "Professional fusehead; under 10 mA test current"),
        MatchType("Generic 12 V igniter", 1.3, 1.85, 0.25, 0.40, 1.00, null, "Imported consumer igniters (1.3–1.7 Ω); check your batch"),
        MatchType("Talon / clip-on", 10.0, 10.0, null, 1.00, 1.00, null, "Clips onto visco, no pyrotechnic; needs at least 12 V and 1 A; one per cue"),
    )
    fun byName(n: String) = all.firstOrNull { it.name == n } ?: all.first()

    enum class Verdict { OK, MARGINAL, NO }
    data class Check(val amps: Double, val verdict: Verdict, val text: String)

    /**
     * Current through [n] matches in series on one channel: V / (box series R + leads + n × match R),
     * using each match's highest resistance. OK at or above the recommended current, MARGINAL
     * between all-fire and recommended, NO below all-fire. Also flags the box's continuity test
     * current against the match's maximum test current.
     */
    fun check(m: MatchType, volts: Double, boxOhms: Double, leadOhms: Double, n: Int, testA: Double = 0.0001): Check {
        val amps = volts / (boxOhms + leadOhms + n * m.ohmsMax)
        val v = when { amps >= m.recommendedA -> Verdict.OK; amps >= m.allFireA -> Verdict.MARGINAL; else -> Verdict.NO }
        val txt = "%.2f A per channel".format(amps) + when (v) {
            Verdict.OK -> " (needs %.2f A)".format(m.recommendedA)
            Verdict.MARGINAL -> ": above all-fire %.2f A but under the recommended %.2f A".format(m.allFireA, m.recommendedA)
            Verdict.NO -> ": UNDER the all-fire current %.2f A".format(m.allFireA)
        } + (m.maxTestA?.takeIf { testA > it }?.let { " · box test current above its %.0f mA limit".format(it * 1000) } ?: "")
        return Check(amps, v, txt)
    }
}
