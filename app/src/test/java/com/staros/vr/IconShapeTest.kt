package com.staros.vr

import com.staros.vr.ui.IconShape
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IconShapeTest {
    private val size = 100

    @Test fun aSquareIconWithItsOwnBackgroundFillsTheCircle() {
        // TikTok-like: opaque everywhere (or a rounded square: only the very corners clear).
        assertTrue(IconShape.fillsCircle(size, size) { x, y -> if ((x < 4 || x > 95) && (y < 4 || y > 95)) 0 else 255 })
    }

    @Test fun aLogoOnAClearBackgroundSitsOnWhite() {
        // YouTube-like: a shape in the middle, clear around it.
        assertFalse(IconShape.fillsCircle(size, size) { x, y -> if (x in 25..75 && y in 30..70) 255 else 0 })
    }

    @Test fun anEmptyOrTinyBitmapIsNotTrusted() {
        assertFalse(IconShape.fillsCircle(0, 0) { _, _ -> 255 })
        assertFalse(IconShape.fillsCircle(2, 2) { _, _ -> 255 })
    }
}
