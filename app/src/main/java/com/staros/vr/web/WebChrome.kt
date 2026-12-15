package com.staros.vr.web

/** What a web window shows around the page. */
object WebChrome {
    /** The address row is the browser's only. A site opened as an app (YouTube, Netflix, ...) looks like an app. */
    fun showsAddress(browser: Boolean) = browser

    /** An app keeps its own name in the bar; the browser shows the page's title. */
    fun title(appName: String?, pageTitle: String, browserName: String) = appName ?: pageTitle.ifBlank { browserName }
}
