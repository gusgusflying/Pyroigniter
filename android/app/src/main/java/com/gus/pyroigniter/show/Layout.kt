package com.gus.pyroigniter.show

import org.json.JSONObject
import kotlin.math.hypot
import kotlin.math.roundToInt

/** A point on the site map, in metres. x = left→right, y = back of the site → audience. */
data class Pos(val x: Double, val y: Double) {
    fun dist(o: Pos) = hypot(x - o.x, y - o.y)
}

/**
 * The show's site layout: a top-down map of the firing area.
 * The audience is along the bottom edge (y = [depthM]); [minAudienceM] is the minimum
 * distance you want between any effect and the audience edge (set it from the product
 * labels and your local rules).
 */
data class SiteLayout(
    val widthM: Double = 40.0,
    val depthM: Double = 30.0,
    val minAudienceM: Double = 20.0,
    val operator: Pos? = null,
    val boxes: Map<Int, Pos> = emptyMap(),          // box number → position
    val effects: Map<String, Pos> = emptyMap(),     // placement (Effect.id) → position
) {
    fun audienceDistance(p: Pos) = depthM - p.y

    /** Rough lead-wire length for one placement: box → item, plus 25 % slack. */
    fun leadMetres(e: Effect): Double? {
        val b = boxes[e.box] ?: return null
        val p = effects[e.id] ?: return null
        return b.dist(p) * 1.25
    }

    /** Drop entries for placements or boxes the show no longer has. */
    fun cleaned(show: Show) = copy(
        boxes = boxes.filterKeys { it in 1..show.rig.boxes },
        effects = effects.filterKeys { id -> show.effects.any { it.id == id } },
    )

    /**
     * Places every unplaced effect on a line across the site, in firing order, at a
     * safe distance from the audience; unplaced boxes go behind them and the operator
     * off to the side. Already placed things are left alone.
     */
    fun autoPlace(show: Show): SiteLayout {
        val todo = show.effects.filter { it.id !in effects }.sortedBy { it.effectTimeS }
        val safeY = (depthM - minAudienceM - 3.0).coerceIn(depthM * 0.1, depthM * 0.9)
        val newEffects = effects.toMutableMap()
        todo.forEachIndexed { i, e ->
            val x = widthM * (i + 1) / (todo.size + 1)
            newEffects[e.id] = Pos(snap(x), snap(safeY - (i % 2) * 1.5))
        }
        val newBoxes = boxes.toMutableMap()
        (1..show.rig.boxes).filter { it !in boxes }.forEach { b ->
            newBoxes[b] = Pos(snap(widthM * b / (show.rig.boxes + 1)), snap((safeY - 6.0).coerceAtLeast(1.0)))
        }
        val op = operator ?: Pos(snap(widthM * 0.08), snap((depthM - 2.0).coerceAtLeast(1.0)))
        return copy(effects = newEffects, boxes = newBoxes, operator = op)
    }

    companion object {
        fun snap(m: Double) = (m * 2).roundToInt() / 2.0   // 0.5 m grid
    }
}

object LayoutJson {
    private fun pos(p: Pos) = JSONObject().put("x", p.x).put("y", p.y)
    private fun pos(o: JSONObject?) = o?.let { Pos(it.optDouble("x", 0.0), it.optDouble("y", 0.0)) }

    fun toJson(l: SiteLayout): JSONObject = JSONObject().apply {
        put("widthM", l.widthM); put("depthM", l.depthM); put("minAudienceM", l.minAudienceM)
        l.operator?.let { put("operator", pos(it)) }
        put("boxes", JSONObject().apply { l.boxes.forEach { (k, v) -> put(k.toString(), pos(v)) } })
        put("effects", JSONObject().apply { l.effects.forEach { (k, v) -> put(k, pos(v)) } })
    }

    fun fromJson(j: JSONObject?): SiteLayout {
        if (j == null) return SiteLayout()
        val d = SiteLayout()
        val boxes = j.optJSONObject("boxes")?.let { o -> o.keys().asSequence().mapNotNull { k -> k.toIntOrNull()?.let { it to pos(o.optJSONObject(k))!! } }.toMap() }
        val effects = j.optJSONObject("effects")?.let { o -> o.keys().asSequence().map { k -> k to pos(o.optJSONObject(k))!! }.toMap() }
        return SiteLayout(
            widthM = j.optDouble("widthM", d.widthM), depthM = j.optDouble("depthM", d.depthM),
            minAudienceM = j.optDouble("minAudienceM", d.minAudienceM),
            operator = pos(j.optJSONObject("operator")),
            boxes = boxes.orEmpty(), effects = effects.orEmpty(),
        )
    }
}
