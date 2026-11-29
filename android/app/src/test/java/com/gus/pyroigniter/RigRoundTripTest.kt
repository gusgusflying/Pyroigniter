package com.gus.pyroigniter

import com.gus.pyroigniter.show.RigSettings
import com.gus.pyroigniter.show.Show
import com.gus.pyroigniter.show.ShowJson
import org.junit.Assert.assertEquals
import org.junit.Test

class RigRoundTripTest {
    @Test fun keepsDesktopIgniterSettings() {
        val s = Show(rig = RigSettings(matchType = "Davey Bickford 2001/2004", firingVolts = 13.2, boxOhms = 1.5, leadOhms = 0.8))
        val back = ShowJson.fromJson(org.json.JSONObject(ShowJson.toJson(s).toString()))
        assertEquals(s.rig.matchType, back.rig.matchType); assertEquals(13.2, back.rig.firingVolts, 1e-9)
        assertEquals(1.5, back.rig.boxOhms, 1e-9); assertEquals(0.8, back.rig.leadOhms, 1e-9)
    }
}
