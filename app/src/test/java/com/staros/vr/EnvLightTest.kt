package com.staros.vr

import com.staros.vr.env.EnvLight
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class EnvLightTest {
    private fun eq(want: FloatArray, got: FloatArray) = assertArrayEquals(want, got, 1e-4f)

    @Test fun greyOrBlackRoomsChangeNothing() {
        eq(floatArrayOf(1f, 1f, 1f), EnvLight.panels(0.5f, 0.5f, 0.5f))
        eq(floatArrayOf(1f, 1f, 1f), EnvLight.panels(0f, 0f, 0f))
    }

    @Test fun panelsTakeALittleOfTheRoomColour() {
        // Warm room: red stays, blue drops by at most the panel strength.
        val p = EnvLight.panels(1f, 0.5f, 0.25f)
        eq(floatArrayOf(1f, 1f - EnvLight.PANEL * 0.5f, 1f - EnvLight.PANEL * 0.75f), p)
    }

    @Test fun handsTakeMoreAndDarkenInDarkRooms() {
        val bright = EnvLight.hands(1f, 1f, 1f)
        eq(floatArrayOf(1f, 1f, 1f), bright)
        val dark = EnvLight.hands(0.02f, 0.02f, 0.02f)
        assertEquals(EnvLight.DARK_HANDS, dark[0], 0.02f)
        val warm = EnvLight.hands(1f, 0.5f, 0.25f)
        assert(warm[2] < EnvLight.panels(1f, 0.5f, 0.25f)[2])
    }

    @Test fun easesTowardTheTarget() {
        val cur = floatArrayOf(1f, 1f, 1f)
        EnvLight.ease(cur, floatArrayOf(0.5f, 0.5f, 0.5f), 0.1f)
        assert(cur[0] < 1f && cur[0] > 0.5f)
        repeat(100) { EnvLight.ease(cur, floatArrayOf(0.5f, 0.5f, 0.5f), 0.1f) }
        assertEquals(0.5f, cur[0], 1e-3f)
    }
}
