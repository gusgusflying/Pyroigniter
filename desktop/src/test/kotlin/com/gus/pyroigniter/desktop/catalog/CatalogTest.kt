package com.gus.pyroigniter.desktop.catalog

import com.gus.pyroigniter.show.EffectType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CatalogTest {
    @Test fun finaleStyleCsv() {
        val csv = "Part Number,Description,Type,Prefire,Duration,Manufacturer,Tubes,Fuse Delay\r\n" +
                  "FF7170,\"Draggin' Tail, 72 shot\",500g Cake,4.2,38,Flashing,72,3.1\r\n" +
                  "X1,Red Peony Shell,Shell,3.0,,Acme,,\r\n,,,,,,,\r\n"
        val r = CatalogImport.parse(csv, "wwf")
        assertEquals(2, r.items.size)
        val a = r.items[0]
        assertEquals("Draggin' Tail, 72 shot", a.name); assertEquals("FF7170", a.partNo); assertEquals("Flashing", a.maker)
        assertEquals(EffectType.CAKE, a.type); assertEquals(72, a.shots); assertEquals(4.2, a.fuseDelayS); assertEquals(38.0, a.durationS)
        assertEquals(EffectType.SHELL, r.items[1].type); assertEquals(null, r.items[1].durationS)
        assertTrue(a.matches("dragg flashing")); assertTrue(!a.matches("willow"))
    }

    @Test fun tabsAndMillisecondsAndShotsFromName() {
        val tsv = "Name\tBrand\tLift Time\tDuration\n25 Shot Willow Garden\tMyBrand\t3800\t22000\nGold Fountain\tMyBrand\t2500\t40000\n"
        val r = CatalogImport.parse(tsv, "mine")
        assertEquals(3.8, r.items[0].fuseDelayS); assertEquals(22.0, r.items[0].durationS); assertEquals(25, r.items[0].shots)
        assertEquals(EffectType.FOUNTAIN, r.items[1].type)
    }

    @Test fun refusesFilesWithoutNames() {
        val r = CatalogImport.parse("a,b\n1,2\n", "x")
        assertTrue(r.items.isEmpty() && r.problems.isNotEmpty())
    }

    @Test fun numbers() {
        assertEquals(3.5, CatalogImport.number("3,5 s")); assertEquals(38.0, CatalogImport.number("0:38")); assertEquals(null, CatalogImport.number("n/a"))
    }

    @Test fun igniterCurrent() {
        val fw = Matches.byName("MJG Firewire")
        val ok = Matches.check(fw, 12.0, 2.0, 0.5, 1)
        assertEquals(Matches.Verdict.OK, ok.verdict); assertTrue(ok.amps > 3.0)
        // Talon at its 10 Ω worst case through 2.5 Ω: just under 1 A -> not enough
        assertEquals(Matches.Verdict.NO, Matches.check(Matches.byName("Talon / clip-on"), 12.0, 2.0, 0.5, 1).verdict)
        // 8 Firewires in series on one 12 V channel: 12 / (2.5 + 9.6) ≈ 0.99 A -> recommended 1.0 not met, above all-fire 0.6
        assertEquals(Matches.Verdict.MARGINAL, Matches.check(fw, 12.0, 2.0, 0.5, 8).verdict)
    }

    @Test fun fuseRates() {
        val v = Fuses.byName("Visco (standard)")!!
        assertTrue(v.nominalSPerIn in 2.0..2.6)
        assertTrue(Fuses.all.first { it.name.startsWith("Quickmatch") }.nominalSPerIn < 0.01)
    }
}
