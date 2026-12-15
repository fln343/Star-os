package com.staros.vr.web

/** Tells "no internet" apart from a site's own problem, for the friendly notice and auto-retry. */
object WebErrors {
    // android.webkit.WebViewClient.ERROR_HOST_LOOKUP / ERROR_CONNECT / ERROR_TIMEOUT.
    private const val HOST_LOOKUP = -2
    private const val CONNECT = -6
    private const val TIMEOUT = -8

    fun isOffline(errorCode: Int, hasNetwork: Boolean): Boolean =
        !hasNetwork || errorCode == HOST_LOOKUP || errorCode == CONNECT || errorCode == TIMEOUT
}
