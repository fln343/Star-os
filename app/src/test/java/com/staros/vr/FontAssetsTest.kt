package com.staros.vr

import com.staros.vr.ui.Fonts
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The app's font is bundled, and its licence ships with it (owner rule 4). */
class FontAssetsTest {
    private val assets = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }

    @Test fun bothFontFilesAreBundledAndAreRealFonts() {
        for (name in listOf(Fonts.REGULAR, Fonts.BOLD)) {
            val f = File(assets, name)
            assertTrue("$name is missing", f.isFile)
            val head = f.readBytes().copyOf(4)
            // TrueType files start with 00 01 00 00.
            assertTrue("$name is not a TrueType font", head.contentEquals(byteArrayOf(0, 1, 0, 0)))
        }
    }

    @Test fun theFontsLicenceShipsWithTheApp() {
        val licences = File(assets, "licenses").listFiles().orEmpty().filter { it.name.endsWith(".txt") }
        val text = licences.joinToString("\n") { it.readText() }
        for (name in listOf(Fonts.REGULAR, Fonts.BOLD)) assertTrue("no licence names $name", text.contains(name))
        assertTrue(text.contains("SIL Open Font License"))
    }
}
