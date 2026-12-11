package com.staros.vr

import org.junit.Assert.assertEquals
import org.junit.Test

class UiScaleTest {
    @Test fun sharpPhonesKeepDesignedSize() = assertEquals(1f, StarSystem.autoUiScale(1440), 0f)
    @Test fun fullHdPhonesGetSlightlyBigger() = assertEquals(1.15f, StarSystem.autoUiScale(1080), 0f)
    @Test fun budget720pPhonesGetBigger() = assertEquals(1.3f, StarSystem.autoUiScale(720), 0f)
}
