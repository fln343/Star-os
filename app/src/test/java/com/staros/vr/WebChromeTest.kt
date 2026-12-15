package com.staros.vr

import com.staros.vr.web.WebChrome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebChromeTest {
    @Test fun anAppHasNoAddressBarOnlyTheBrowserDoes() {
        assertFalse(WebChrome.showsAddress(browser = false))
        assertTrue(WebChrome.showsAddress(browser = true))
    }

    @Test fun anAppKeepsItsNameWhateverPageItIsOn() {
        assertEquals("YouTube", WebChrome.title(appName = "YouTube", pageTitle = "(3) Funny cats - YouTube", browserName = "Browser"))
    }

    @Test fun theBrowserShowsThePageTitle() {
        assertEquals("Funny cats", WebChrome.title(appName = null, pageTitle = "Funny cats", browserName = "Browser"))
        assertEquals("Browser", WebChrome.title(appName = null, pageTitle = "", browserName = "Browser"))
    }
}
