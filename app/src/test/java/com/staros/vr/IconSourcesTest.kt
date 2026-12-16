package com.staros.vr

import com.staros.vr.apps.IconSources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IconSourcesTest {
    @Test fun googleLooksTheSiteUpOverHttps() {
        // The plain domain= form asks over http: web.whatsapp.com then gives a 16-pixel placeholder.
        val g = IconSources.direct("web.whatsapp.com").first { "google.com/s2/favicons" in it }
        assertTrue(g, "domain_url=https://web.whatsapp.com" in g)
        assertTrue(g, "sz=256" in g)
    }

    @Test fun readsTheIconsThePageDeclares() {
        val html = """
            <html><head>
            <link rel="shortcut icon" href="/favicon.ico">
            <link rel='icon' type='image/png' sizes='32x32' href='/i/32.png'>
            <LINK REL="apple-touch-icon" SIZES="180x180" HREF="https://cdn.example.com/touch.png?v=2&amp;x=1">
            <link rel="icon" sizes="192x192 512x512" href="//cdn.example.com/big.png">
            <link rel="mask-icon" href="/pinned.svg" color="#000">
            <link rel="icon" type="image/svg+xml" href="/logo.svg">
            <link rel="icon" href="data:image/png;base64,AAAA">
            <link rel="manifest" href="/site.webmanifest">
            <link rel="stylesheet" href="/a.css">
            </head><body></body></html>
        """.trimIndent()
        val page = IconSources.fromHtml(html, "https://www.example.com/home/")
        val urls = page.icons.map { it.url to it.size }
        assertEquals(
            listOf(
                "https://cdn.example.com/big.png" to 512,
                "https://cdn.example.com/touch.png?v=2&x=1" to 180,
                "https://www.example.com/i/32.png" to 32,
                "https://www.example.com/favicon.ico" to 0,
            ),
            urls,
        )
        assertEquals("https://www.example.com/site.webmanifest", page.manifest)
    }

    @Test fun anAppleTouchIconWithNoSizeCountsAsBig() {
        val page = IconSources.fromHtml("<link rel=apple-touch-icon href=/t.png>", "https://a.com/")
        assertEquals(listOf("https://a.com/t.png" to 180), page.icons.map { it.url to it.size })
        assertNull(page.manifest)
    }

    @Test fun neverPlainHttp() {
        val page = IconSources.fromHtml("<link rel=icon sizes=96x96 href=http://a.com/i.png>", "https://a.com/")
        assertEquals(listOf("https://a.com/i.png" to 96), page.icons.map { it.url to it.size })
    }

    @Test fun readsTheManifestIcons() {
        val json = """{"name":"X","icons":[
            {"src":"icons/192.png","sizes":"192x192","type":"image/png"},
            {"src":"/icons/512.png","sizes":"512x512","type":"image/png","purpose":"maskable"},
            {"src":"/icons/any.png","sizes":"512x512","type":"image/png","purpose":"any maskable"},
            {"src":"/icons/logo.svg","sizes":"any","type":"image/svg+xml"}
        ]}"""
        val icons = IconSources.fromManifest(json, "https://a.com/static/site.webmanifest")
        assertEquals(
            listOf(
                "https://a.com/icons/any.png" to 512,
                "https://a.com/static/icons/192.png" to 192,
                // Only maskable: the logo sits in a padded square, still the real logo, tried last.
                "https://a.com/icons/512.png" to 512,
            ),
            icons.map { it.url to it.size },
        )
    }

    @Test fun badManifestIsNoIcons() {
        assertEquals(emptyList<Any>(), IconSources.fromManifest("not json", "https://a.com/m.json"))
        assertEquals(emptyList<Any>(), IconSources.fromManifest("{}", "https://a.com/m.json"))
    }

    @Test fun aSmallIconIsAskedForAgainNextDay() {
        val day = 24L * 3600 * 1000
        assertTrue(IconSources.keep(width = 180, ageMs = 29 * day))
        assertTrue(!IconSources.keep(width = 180, ageMs = 31 * day))
        assertTrue(IconSources.keep(width = 16, ageMs = day / 2))
        assertTrue(!IconSources.keep(width = 16, ageMs = day + 1))
    }
}
