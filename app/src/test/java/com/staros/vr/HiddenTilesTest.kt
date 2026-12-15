package com.staros.vr

import com.staros.vr.data.HiddenTiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HiddenTilesTest {
    @Test fun aPhoneAppIsHiddenByItsPackageAndASiteByItsKey() {
        var h = HiddenTiles(emptySet(), emptySet())
        h = h.hide("app:com.whatsapp").hide("web:netflix").hide("chess")
        assertEquals(setOf("com.whatsapp"), h.apps)
        assertEquals(setOf("web:netflix", "chess"), h.tiles)
        assertTrue(h.isHidden("app:com.whatsapp"))
        assertTrue(h.isHidden("web:netflix"))
        assertTrue(h.isHidden("chess"))
        assertFalse(h.isHidden("web:youtube"))
        assertFalse(h.isHidden("app:com.other"))
    }

    @Test fun restoringBringsItBack() {
        val h = HiddenTiles(setOf("com.whatsapp"), setOf("web:netflix")).restore("app:com.whatsapp").restore("web:netflix")
        assertTrue(h.apps.isEmpty())
        assertTrue(h.tiles.isEmpty())
    }

    @Test fun theListInSettingsHasEveryHiddenThingOnce() {
        val h = HiddenTiles(setOf("com.b", "com.a"), setOf("web:x", "chess")).hide("web:x")
        assertEquals(listOf("app:com.a", "app:com.b", "chess", "web:x"), h.keys())
    }

    @Test fun theBrowserTileCannotBeHidden() {
        // It is how you reach every other site; hiding it would leave no way back but Settings.
        assertFalse(HiddenTiles.canHide("browser"))
        assertTrue(HiddenTiles.canHide("web:youtube"))
        assertEquals(HiddenTiles(emptySet(), emptySet()), HiddenTiles(emptySet(), emptySet()).hide("browser"))
    }
}
