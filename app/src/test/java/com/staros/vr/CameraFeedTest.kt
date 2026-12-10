package com.staros.vr

import com.staros.vr.vr.CameraFeed
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI

class CameraFeedTest {
    @Test fun picksAbout1280Wide16by9() {
        val sizes = listOf(4000 to 3000, 1920 to 1080, 1440 to 1080, 1280 to 720, 640 to 480, 1280 to 960)
        assertEquals(1280 to 720, CameraFeed.choosePreview(sizes))
    }

    @Test fun fallsBackWhenNothingFits() {
        assertEquals(640 to 480, CameraFeed.choosePreview(listOf(640 to 480, 320 to 240)))
        assertEquals(1280 to 720, CameraFeed.choosePreview(emptyList()))
    }

    @Test fun sixteenByNineCropsTheSensorTopAndBottom() {
        // 4:3 sensor 6.4 x 4.8 mm, 4.3 mm lens (a typical phone main camera).
        val (h, v) = CameraFeed.fovFor(6.4f, 4.8f, 4.3f, 16f / 9f)
        assertEquals(73.3, h * 180 / PI, 0.5)
        assertEquals(2 * Math.toDegrees(Math.atan(6.4 * 9 / 16 / 2 / 4.3)), v * 180.0 / PI, 0.05)
    }

    @Test fun uprightTurn() {
        assertEquals(0, CameraFeed.uprightDegrees(90, 90))     // landscape, phone top to the left
        assertEquals(180, CameraFeed.uprightDegrees(90, 270))  // landscape the other way round
        assertEquals(90, CameraFeed.uprightDegrees(90, 0))
    }
}
