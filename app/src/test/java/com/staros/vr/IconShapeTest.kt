package com.staros.vr

import com.staros.vr.ui.IconShape
import org.junit.Assert.assertEquals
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

    @Test fun aFillingIconCoversTheWholeCircleWithItsCornersOutside() {
        // A 192 x 192 icon in a 76-pixel circle at (38, 38).
        val (s, x, y) = IconShape.cover(192, 192, 76f, 38f, 38f, IconShape.FILL_ZOOM)
        val drawn = 192 * s
        assertEquals(76f * IconShape.FILL_ZOOM, drawn, 0.01f)
        // Centred, and reaching past the circle on every side.
        assertEquals(38f, x + drawn / 2f, 0.01f)
        assertEquals(38f, y + drawn / 2f, 0.01f)
        assertTrue(x < 0f && y < 0f && x + drawn > 76f && y + drawn > 76f)
    }

    @Test fun aWideIconIsCutAtTheSidesNotSquashed() {
        val (s, x, _) = IconShape.cover(300, 150, 100f, 50f, 50f, 1f)
        // The short side fits the circle exactly; the long side is centred and cut.
        assertEquals(100f, 150 * s, 0.01f)
        assertEquals(50f - 100f, x, 0.01f)
    }
}
