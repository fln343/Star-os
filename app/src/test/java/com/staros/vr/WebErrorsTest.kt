package com.staros.vr

import com.staros.vr.web.WebErrors
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebErrorsTest {
    // android.webkit.WebViewClient codes, copied so the test runs off the phone.
    private val hostLookup = -2
    private val connect = -6
    private val timeout = -8
    private val badUrl = -12
    private val sslError = -11

    @Test fun noNetworkAtAllIsOffline() {
        assertTrue(WebErrors.isOffline(badUrl, hasNetwork = false))
        assertTrue(WebErrors.isOffline(sslError, hasNetwork = false))
    }

    @Test fun nameNotResolvedOrNoConnectionIsOfflineEvenWithWifiShown() {
        // ERR_NAME_NOT_RESOLVED: Wi-Fi joined but no internet, or data blocked for the app.
        assertTrue(WebErrors.isOffline(hostLookup, hasNetwork = true))
        assertTrue(WebErrors.isOffline(connect, hasNetwork = true))
        assertTrue(WebErrors.isOffline(timeout, hasNetwork = true))
    }

    @Test fun aSiteProblemWithInternetIsNotOffline() {
        assertFalse(WebErrors.isOffline(badUrl, hasNetwork = true))
        assertFalse(WebErrors.isOffline(sslError, hasNetwork = true))
    }
}
