package com.staros.vr

import com.staros.vr.web.MySites
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MySitesTest {
    @Test fun aSiteBecomesAnAppThatOpensAtItsFrontPage() {
        val a = MySites.fromPage("https://www.crunchyroll.com/watch/GRDV0019R/episode-1", "Crunchyroll - Watch Popular Anime")!!
        assertEquals("Crunchyroll", a.nameEn)
        assertEquals("https://www.crunchyroll.com/", a.url)
        assertEquals("www.crunchyroll.com", a.iconDomain)
    }

    @Test fun theNameIsTheSitesOwnNameNotThePageTitle() {
        assertEquals("YouTube", MySites.fromPage("https://m.youtube.com/watch?v=x", "(3) Funny cats - YouTube")!!.nameEn)
        // A title without the brand: the name comes from the address.
        assertEquals("Shahid", MySites.fromPage("https://shahid.mbc.net/ar", "شاهد | مسلسلات")!!.nameEn)
        assertEquals("Tod", MySites.fromPage("https://www.tod.tv/", "")!!.nameEn)
    }

    @Test fun onlyRealWebsites() {
        assertNull(MySites.fromPage("about:blank", "x"))
        assertNull(MySites.fromPage("file:///sdcard/a.html", "x"))
        assertNull(MySites.fromPage("", ""))
    }

    @Test fun newestFirstOneTilePerSite() {
        val a = MySites.fromPage("https://www.crunchyroll.com/", "Crunchyroll")!!
        val b = MySites.fromPage("https://www.tod.tv/", "TOD")!!
        val again = MySites.fromPage("https://www.crunchyroll.com/videos/new", "Crunchyroll")!!
        val list = MySites.add(MySites.add(MySites.add(emptyList(), a), b), again)
        assertEquals(listOf("www.crunchyroll.com", "www.tod.tv"), list.map { it.iconDomain })
        assertEquals(listOf("www.tod.tv"), MySites.remove(list, a.url).map { it.iconDomain })
    }

    @Test fun savedAndReadBack() {
        val list = listOf(MySites.fromPage("https://www.crunchyroll.com/", "Crunchy\troll\nX")!!, MySites.fromPage("https://www.tod.tv/", "TOD")!!)
        val back = MySites.decode(MySites.encode(list))
        assertEquals(list.map { it.url }, back.map { it.url })
        assertEquals(list.map { it.nameEn }, back.map { it.nameEn })
        assertEquals(emptyList<Any>(), MySites.decode("broken line without a tab\n\t\n"))
    }
}
