package com.gus.pyroigniter.show

import com.gus.pyroigniter.desktop.AppState
import com.gus.pyroigniter.desktop.DesktopExtras
import com.gus.pyroigniter.desktop.Exports
import com.gus.pyroigniter.desktop.Storage
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DesktopLogicTest {

    private fun tmp(): File = Files.createTempDirectory("pyro").toFile()

    /** A show file exactly as the phone (v3.6) writes it. */
    private val phoneJson = """
    {"version":2,"id":"phone-1","name":"Canada Day","notes":"lake","updatedAt":1,
     "rig":{"fuseName":"Visco","fuseSecondsPerInch":2.5,"spliceAllowanceIn":2,"fuseSparePercent":25,
            "matchesPerCue":2,"spareMatches":2,"boardChannels":8,"boxes":2,"autoChannels":false},
     "layout":{"widthM":40,"depthM":30,"minAudienceM":20,"operator":{"x":3,"y":28},
               "boxes":{"1":{"x":10,"y":5}},"effects":{"e1":{"x":12,"y":7}}},
     "effects":[
       {"id":"e1","itemId":"i1","name":"Opener cake","type":"CAKE","box":1,"channel":1,"effectTimeS":0,"builtInDelayS":4,"durationS":20},
       {"id":"e2","itemId":"i2","name":"Fountain","type":"FOUNTAIN","box":1,"channel":1,"effectTimeS":10,"builtInDelayS":3,"durationS":30},
       {"id":"e3","itemId":"i1","name":"Opener cake","type":"CAKE","box":2,"channel":3,"effectTimeS":40,"builtInDelayS":4,"durationS":20}]}
    """.trimIndent()

    @Test fun phoneShowRoundTripsUnchanged() {
        val s = ShowJson.fromJson(JSONObject(phoneJson))
        val back = ShowJson.fromJson(ShowJson.toJson(s))
        assertEquals(s, back)
        assertEquals(false, s.rig.autoChannels)
        assertEquals(Pos(12.0, 7.0), s.layout.effects["e1"])
        // field names the phone reads
        val j = ShowJson.toJson(s)
        listOf("version", "id", "name", "notes", "updatedAt", "rig", "layout", "effects").forEach { assertTrue(j.has(it), it) }
    }

    @Test fun plannerChainsAndShiftsLikeThePhone() {
        val p = Planner.plan(ShowJson.fromJson(JSONObject(phoneJson)))
        // e1 lights at -4, so the board clock shifts +4 s
        assertEquals(4.0, p.offsetS, 1e-9)
        val ch1 = p.cues.first { it.box == 1 && it.channel == 1 }
        assertEquals(0L, ch1.boardMs)
        // e2 lights at 7, 11 s after e1's -4 → 11 / 2.5 + 2 = 6.4 in
        assertEquals(6.4, ch1.effects.first { it.effect.id == "e2" }.delayFuseIn, 1e-9)
        assertEquals(2 * 2 + 2, p.matchesToBring)          // 2 cues × 2 matches + 2 spare
        assertEquals(listOf("SHOW CLEAR", "SHOW ADD 1 0", "SHOW END 1"), p.uploadScript(1))
    }

    @Test fun storageKeepsDesktopExtrasAndExportsPlainPhoneJson() {
        val st = Storage(tmp())
        val s = ShowJson.fromJson(JSONObject(phoneJson))
        st.saveShow(s, DesktopExtras(musicPath = "/music/song.mp3", musicOffsetS = 1.5))
        val (loaded, ex) = st.loadShows().single()
        assertEquals(s, loaded)
        assertEquals("/music/song.mp3", ex.musicPath); assertEquals(1.5, ex.musicOffsetS)
        val exported = JSONObject(st.exportText(s))
        assertTrue(!exported.has("desktop"))
        val imported = st.importText(st.exportText(s))
        assertNotEquals(s.id, imported.id)
        assertEquals(s.effects, imported.effects)
    }

    @Test fun editingPlacingUndoAndVaultCascade() {
        val root = tmp()
        val st = Storage(root)
        st.saveShow(ShowJson.fromJson(JSONObject(phoneJson)), DesktopExtras())
        val app = AppState(st)
        // products used in shows were added to the vault
        assertEquals(setOf("i1", "i2"), app.vault.map { it.id }.toSet())

        val show = app.newShow("Test")
        app.open(show.id)
        val cake = VaultItem(name = "Cake 100", type = EffectType.CAKE, builtInDelayS = 3.0, durationS = 25.0)
        app.addVaultItem(cake)
        app.place(cake, 5.0)
        assertEquals(30.0, app.cursorS, 1e-9)           // cursor jumps to the end of the placement
        app.place(cake, app.cursorS)
        app.place(cake, 0.2)
        val s1 = app.openShow!!
        assertEquals(3, s1.effects.size)
        // auto channels: numbered in firing order
        assertEquals(listOf(0.2, 5.0, 30.0), s1.effects.sortedBy { it.channel }.map { it.effectTimeS })

        app.selection = setOf(s1.effects.first { it.effectTimeS == 0.2 }.id)
        app.nudgeSelected(-1.0)                       // clamps at 0
        assertEquals(0.0, app.openShow!!.effects.minOf { it.effectTimeS })
        app.undo()
        assertEquals(0.2, app.openShow!!.effects.minOf { it.effectTimeS })
        app.redo()
        assertEquals(0.0, app.openShow!!.effects.minOf { it.effectTimeS })

        // editing the product updates every placement, here and in other shows
        app.updateVaultItem(cake.copy(builtInDelayS = 5.0))
        assertTrue(app.openShow!!.effects.all { it.builtInDelayS == 5.0 })

        // with previous / after it ends
        val last = app.openShow!!.effects.maxBy { it.effectTimeS }
        app.withPrevious(last.id)
        assertEquals(5.0, app.openShow!!.effects.first { it.id == last.id }.effectTimeS)
        app.afterPreviousEnds(last.id)
        assertEquals(30.0, app.openShow!!.effects.first { it.id == last.id }.effectTimeS)

        // copy/paste at cursor keeps spacing
        app.selectAll(); app.copySelected(); app.cursorS = 100.0; app.paste()
        val pasted = app.openShow!!.effects.filter { it.effectTimeS >= 100.0 }.map { it.effectTimeS }.sorted()
        assertEquals(listOf(100.0, 105.0, 130.0), pasted)

        // can't delete a product that's still placed
        assertTrue(!app.deleteVaultItem(cake.id))

        app.flush()
        val again = AppState(Storage(root))
        assertEquals(6, again.shows.first { it.id == show.id }.effects.size)
        assertEquals(5.0, again.vault.first { it.id == cake.id }.builtInDelayS)
    }

    @Test fun cueSheetsMentionEveryEffect() {
        val s = ShowJson.fromJson(JSONObject(phoneJson))
        val p = Planner.plan(s)
        val csv = Exports.cueSheetCsv(s, p)
        assertEquals(1 + 3, csv.trim().lines().size)
        val html = Exports.cueSheetHtml(s, p)
        assertTrue("Opener cake" in html && "Box 2" in html && "Fountain" in html)
    }
}
