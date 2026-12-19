package com.staros.vr

import com.staros.vr.InteractionReplay.Rig
import com.staros.vr.InteractionReplay.pose
import com.staros.vr.input.HandResponse
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.roundToInt

class HandProfileTest {
    @Test fun comfortableIsTheSafeDefault() {
        assertEquals(HandResponse.COMFORTABLE, Rig().input.response)
        assertEquals(HandResponse.COMFORTABLE, HandResponse.from(-1))
        assertEquals(HandResponse.COMFORTABLE, HandResponse.from(999))
    }

    @Test fun intentionalPinchesAndInterleavedNoiseAtFiveCameraRates() {
        for (profile in HandResponse.entries) for (hz in listOf(10,15,20,25,30)) {
            val r = Rig()
            r.input.response = profile
            for (i in 0..hz*10) {
                val m = (i*1000f/hz).roundToInt()
                val closed = m%1000 in 300..559 || i%hz == hz-2
                r.frame(m,if (closed) pose(m,gap=.014f,reach=1.47f) else pose(m))
            }
            println("$profile hz=$hz clicks=${r.edges} ups=${r.ups} first=${r.firstDown-300}")
            assertEquals(10,r.edges)
            assertEquals(10,r.ups)
            assertTrue(r.firstDown-300 in 25..105)
        }
    }

    @Test fun noProfilePressesFromBehindOrFromStaleSamples() {
        for (profile in HandResponse.entries) {
            val r = Rig(.41f)
            r.input.response = profile
            for (m in 0..330 step 33) r.frame(m,pose(m,depth=.49f))
            r.frame(363,pose(363,gap=.012f,reach=1.4f))
            for (m in 396..990 step 33) r.frame(m,repeat=true)
            for (m in 1023..1419 step 33) r.frame(m,pose(m,gap=.012f,reach=1.4f))
            assertEquals(0,r.edges)
        }
    }
}
