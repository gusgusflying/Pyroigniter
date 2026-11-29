package com.gus.pyroigniter.show

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkedItemsTest {
    @Test fun editingOneCopy_updatesAllCopies_butKeepsTheirTimesAndChannels() {
        val a = Effect(itemId = "cake", name = "Cake", builtInDelayS = 3.0, durationS = 10.0, effectTimeS = 0.0, channel = 1)
        val b = a.copy(id = "b", effectTimeS = 20.0, channel = 2)
        val other = Effect(itemId = "fountain", name = "Fountain", builtInDelayS = 2.0, channel = 3)
        val show = Show(effects = listOf(a, b, other))

        val edited = show.withEffect(a.copy(name = "Big Cake", builtInDelayS = 4.5, durationS = 25.0))
        val bb = edited.effects.first { it.id == "b" }
        assertEquals("Big Cake", bb.name); assertEquals(4.5, bb.builtInDelayS, 0.0); assertEquals(25.0, bb.durationS, 0.0)
        assertEquals(20.0, bb.effectTimeS, 0.0); assertEquals(2, bb.channel)        // instance fields untouched
        assertEquals("Fountain", edited.effects.first { it.itemId == "fountain" }.name)  // other items untouched
        assertEquals(2, edited.copiesOf(a))
    }

    @Test fun movingOneCopy_changesOnlyThatCopy() {
        val a = Effect(itemId = "x", name = "X", effectTimeS = 0.0)
        val b = a.copy(id = "b", effectTimeS = 10.0)
        val moved = Show(effects = listOf(a, b)).withEffect(b.copy(effectTimeS = 15.0))
        assertEquals(0.0, moved.effects.first { it.id == a.id }.effectTimeS, 0.0)
        assertEquals(15.0, moved.effects.first { it.id == "b" }.effectTimeS, 0.0)
    }

    @Test fun legacyShows_sameNameMeansSameItem() {
        val j = org.json.JSONObject("""{"effects":[{"id":"1","name":"Mine "},{"id":"2","name":"mine"},{"id":"3","name":"Comet"}]}""")
        val s = ShowJson.fromJson(j)
        assertEquals(s.effects[0].itemId, s.effects[1].itemId)
        assertTrue(s.effects[2].itemId != s.effects[0].itemId)
        assertEquals(s.effects[0].itemId, ShowJson.fromJson(ShowJson.toJson(s)).effects[0].itemId)   // round-trips
    }
}

class VaultTest {
    @Test fun placementsCarryTheItemsSettings() {
        val item = VaultItem(id = "v1", name = "Comet", type = EffectType.COMET, builtInDelayS = 2.5, durationS = 4.0)
        val e = item.place(12.0, box = 2, channel = 5)
        org.junit.Assert.assertEquals("v1", e.itemId)
        org.junit.Assert.assertEquals(2.5, e.builtInDelayS, 0.0)
        org.junit.Assert.assertEquals(9.5, e.lightTimeS, 1e-9)
        org.junit.Assert.assertEquals(2, e.box); org.junit.Assert.assertEquals(5, e.channel)
    }

    @Test fun missingItemsAreCollectedFromShows() {
        val a = Effect(itemId = "a", name = "A"); val b = Effect(itemId = "b", name = "B")
        val shows = listOf(Show(effects = listOf(a, a.copy(id = "a2"), b)))
        val miss = missingVaultItems(listOf(VaultItem(id = "a")), shows)
        org.junit.Assert.assertEquals(listOf("b"), miss.map { it.id })
    }

    @Test fun vaultJsonRoundTrip() {
        val v = listOf(VaultItem(id = "x", name = "Mine", type = EffectType.MINE, builtInDelayS = 1.5, durationS = 2.0))
        org.junit.Assert.assertEquals(v.map { it.copy(updatedAt = 0) },
                                      VaultJson.fromJson(VaultJson.toJson(v)).map { it.copy(updatedAt = 0) })
    }
}

class SnapTest {
    private val a = Effect(id = "a", effectTimeS = 10.0, durationS = 4.0)
    private val b = Effect(id = "b", effectTimeS = 30.0, durationS = 2.0)

    @Test fun snapsToFrontOfNearest() =
        org.junit.Assert.assertEquals(10.0, Snap.snap(listOf(a, b), 10.6, "x", 1.0, true), 1e-9)

    @Test fun snapsToBackOfNearest() =
        org.junit.Assert.assertEquals(14.0, Snap.snap(listOf(a, b), 13.3, "x", 1.0, true), 1e-9)

    @Test fun outsideThreshold_landsOnTenth() =
        org.junit.Assert.assertEquals(20.3, Snap.snap(listOf(a, b), 20.27, "x", 1.0, true), 1e-9)

    @Test fun ignoresItself() =
        org.junit.Assert.assertEquals(10.4, Snap.snap(listOf(a), 10.4, "a", 1.0, true), 1e-9)

    @Test fun offMeansFree() =
        org.junit.Assert.assertEquals(10.6, Snap.snap(listOf(a, b), 10.6, "x", 1.0, false), 1e-9)
}

class LayoutTest {
    @Test fun autoPlace_putsEverythingOutsideTheKeepClearZone() {
        val show = Show(rig = RigSettings(boxes = 2), effects = (1..5).map { Effect(id = "e$it", name = "E$it", effectTimeS = it * 5.0) })
        val lay = SiteLayout(widthM = 40.0, depthM = 30.0, minAudienceM = 20.0).autoPlace(show)
        org.junit.Assert.assertEquals(5, lay.effects.size); org.junit.Assert.assertEquals(2, lay.boxes.size)
        org.junit.Assert.assertNotNull(lay.operator)
        org.junit.Assert.assertTrue(lay.effects.values.all { lay.audienceDistance(it) >= 20.0 })
        org.junit.Assert.assertTrue(Planner.plan(show.copy(layout = lay)).issues.none { "from the audience" in it.message })
    }

    @Test fun tooCloseIsAWarning() {
        val e = Effect(id = "a", name = "Close one", builtInDelayS = 3.0)
        val show = Show(effects = listOf(e), layout = SiteLayout(depthM = 30.0, minAudienceM = 20.0, effects = mapOf("a" to Pos(10.0, 25.0))))
        org.junit.Assert.assertTrue(Planner.plan(show).issues.any { it.severity == Severity.WARNING && "Close one" in it.message })
    }

    @Test fun leadLengthUsesBoxToEffectPlusSlack() {
        val e = Effect(id = "a", box = 1)
        val lay = SiteLayout(boxes = mapOf(1 to Pos(0.0, 0.0)), effects = mapOf("a" to Pos(3.0, 4.0)))
        org.junit.Assert.assertEquals(6.25, lay.leadMetres(e)!!, 1e-9)
    }

    @Test fun layoutJsonRoundTrip() {
        val lay = SiteLayout(50.0, 25.0, 15.0, Pos(1.0, 2.0), mapOf(2 to Pos(3.0, 4.0)), mapOf("x" to Pos(5.5, 6.5)))
        org.junit.Assert.assertEquals(lay, LayoutJson.fromJson(LayoutJson.toJson(lay)))
    }
}
