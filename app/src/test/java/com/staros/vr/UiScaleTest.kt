package com.staros.vr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UiScaleTest {
    @Test fun sharpPhonesGetALittleBigger() = assertEquals(1.1f, StarSystem.autoUiScale(1440), 0f)
    @Test fun fullHdPhonesGetBigger() = assertEquals(1.35f, StarSystem.autoUiScale(1080), 0f)
    @Test fun budget720pPhonesGetBiggest() = assertEquals(1.6f, StarSystem.autoUiScale(720), 0f)

    /** 18 sp body text on a window designed at 22.5 dp per degree, in pixels of one eye (90 degrees wide). */
    private fun bodyPx(shortSide: Int, longSide: Int): Float {
        val pxPerDegree = longSide / 2f / 90f
        return 18f / 22.5f * StarSystem.autoUiScale(shortSide) * pxPerDegree
    }

    @Test fun bodyTextIsReadableOnEveryPhoneClass() {
        assertTrue(bodyPx(1440, 3200) >= 14f)  // S20 Ultra at WQHD+
        assertTrue(bodyPx(1080, 2400) >= 14f)  // S20 Ultra default
        assertTrue(bodyPx(720, 1600) >= 11f)   // budget Motorola
    }
}
