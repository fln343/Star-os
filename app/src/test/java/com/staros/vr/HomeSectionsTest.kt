package com.staros.vr

import com.staros.vr.ui.HomeSections
import com.staros.vr.ui.HomeSections.App
import com.staros.vr.web.WebCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeSectionsTest {
    private val apps = listOf(
        App("com.game.a", isGame = true), App("com.tool.b", isGame = false), App("com.tool.c", isGame = false),
        App("com.game.d", isGame = true), App("com.tool.e", isGame = false),
    )

    @Test fun everyWebTileIsARealCatalogSite() {
        for (id in HomeSections.WATCH + HomeSections.SOCIAL + HomeSections.PLAY_WEB)
            assertNotNull("missing site $id", WebCatalog.byId(id))
    }

    @Test fun watchHasTheFilmSitesTheOwnerNamed() {
        assertTrue(HomeSections.WATCH.containsAll(listOf("youtube", "netflix", "osn", "disney")))
        assertTrue(HomeSections.SOCIAL.containsAll(listOf("whatsapp", "instagram", "snapchat", "tiktok")))
        assertEquals(listOf("xbox"), HomeSections.PLAY_WEB)
    }

    @Test fun theFirstRowIsTheApprovedLookAndGmailIsInSocial() {
        // The apps page shows one row of six per section (the owner's approved look); "الكل" opens the rest.
        assertEquals(listOf("youtube", "netflix", "shahid", "disney", "osn", "crunchyroll"), HomeSections.WATCH.take(6))
        assertEquals(listOf("whatsapp", "snapchat", "tiktok", "instagram", "x", "discord"), HomeSections.SOCIAL.take(6))
        assertTrue("the owner asked for Gmail in تواصل", "gmail" in HomeSections.SOCIAL)
    }

    @Test fun gamesAreTheInstalledGamesButNotHiddenOnes() {
        assertEquals(listOf("com.game.a", "com.game.d"), HomeSections.games(apps, hidden = emptySet(), max = 9))
        assertEquals(listOf("com.game.d"), HomeSections.games(apps, hidden = setOf("com.game.a"), max = 9))
        assertEquals(listOf("com.game.a"), HomeSections.games(apps, hidden = emptySet(), max = 1))
    }

    @Test fun programsPutPinnedFirstThenTheRestWithoutGamesOrHidden() {
        val got = HomeSections.programs(apps, pinned = setOf("com.tool.e", "com.game.d"), hidden = setOf("com.tool.c"), max = 9)
        // Pinned keep the library's order; a pinned game is still shown (the person chose it).
        assertEquals(listOf("com.game.d", "com.tool.e", "com.tool.b"), got)
        assertEquals(listOf("com.game.d"), HomeSections.programs(apps, setOf("com.tool.e", "com.game.d"), emptySet(), max = 1))
    }

    @Test fun pinnedButUninstalledAppsAreSkipped() {
        assertEquals(listOf("com.tool.b", "com.tool.c", "com.tool.e"),
            HomeSections.programs(apps, pinned = setOf("gone.app"), hidden = emptySet(), max = 9))
    }
}
