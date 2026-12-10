package com.staros.vr

import com.staros.vr.ui.CubeBody
import com.staros.vr.ui.PerfPresets
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CubeBodyTest {
    private fun settle(c: CubeBody, seconds: Float = 8f) {
        var t = 0f
        while (t < seconds) { c.step(1f / 60f); t += 1f / 60f }
    }

    @Test fun restsUntilHit() {
        val c = CubeBody(Vec3(0f, -0.3f, -1f), 0.25f, floorY = -1.6f)
        settle(c, 1f)
        assertEquals(-0.3f, c.pos.y, 1e-5f)
        assertFalse(c.flying)
    }

    @Test fun hitFliesAwayThenRestsOnFloor() {
        val c = CubeBody(Vec3(0f, -0.3f, -1f), 0.25f, floorY = -1.6f)
        c.hit(Vec3(0f, 0f, -1f))
        assertTrue(c.flying)
        c.step(0.1f)
        assertTrue("moves away", c.pos.z < -1f)
        settle(c)
        assertFalse("comes to rest", c.flying)
        assertEquals(-1.6f + 0.125f, c.pos.y, 1e-3f)
        assertTrue("stays in the room", Vec3(c.pos.x, 0f, c.pos.z).length() <= CubeBody.ROOM_RADIUS + 1e-3f)
    }

    @Test fun scaleIsClamped() {
        val c = CubeBody(Vec3(0f, 0f, -1f), 0.25f)
        c.scaleTo(5f); assertEquals(CubeBody.MAX_SIZE, c.size, 1e-6f)
        c.scaleTo(0.001f); assertEquals(CubeBody.MIN_SIZE, c.size, 1e-6f)
    }

    @Test fun rayHitsCubeInFrontOnly() {
        val c = CubeBody(Vec3(0f, 0f, -1f), 0.3f)
        assertNotNull(c.rayHit(Vec3(), Vec3(0f, 0f, -1f)))
        assertNull("behind", c.rayHit(Vec3(), Vec3(0f, 0f, 1f)))
        assertNull("beside", c.rayHit(Vec3(), Vec3(0.6f, 0f, -1f).normalized()))
        assertEquals(0.85f, c.rayHit(Vec3(), Vec3(0f, 0f, -1f))!!, 1e-4f)
    }

    @Test fun autoPresetFollowsPhoneStrength() {
        assertEquals("quality", PerfPresets.autoFor(12f, "Adreno (TM) 650"))   // Galaxy S20 Ultra (Snapdragon)
        assertEquals("quality", PerfPresets.autoFor(12f, "Mali-G77 MP11"))      // Galaxy S20 Ultra (Exynos)
        assertEquals("balanced", PerfPresets.autoFor(4f, "Adreno (TM) 610"))    // budget Motorola
        assertEquals("battery", PerfPresets.autoFor(3f, "PowerVR Rogue GE8320"))
        assertEquals("balanced", PerfPresets.autoFor(8f, ""))
    }
}
