package com.staros.vr

import com.staros.vr.web.RecentGames
import com.staros.vr.web.RecentGames.Game
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecentGamesTest {
    @Test fun anXboxGamePageIsRecognisedWithItsLaunchLink() {
        val g = RecentGames.xboxGame("https://www.xbox.com/ar-SA/play/games/fortnite/BT5P2X999VH2", "Play Fortnite | Xbox Cloud Gaming (Beta) on Xbox.com")!!
        assertEquals("Fortnite", g.title)
        assertEquals("https://www.xbox.com/play/launch/fortnite/BT5P2X999VH2", g.url)
        assertEquals("xbox:BT5P2X999VH2", g.key)
    }

    @Test fun theLaunchPageAndNoLocaleWorkToo() {
        val g = RecentGames.xboxGame("https://www.xbox.com/play/launch/minecraft-dungeons/9N8NJ74FTCH9?x=1", "")!!
        assertEquals("Minecraft Dungeons", g.title)   // from the link when the page has no useful title
        assertEquals("https://www.xbox.com/play/launch/minecraft-dungeons/9N8NJ74FTCH9", g.url)
    }

    @Test fun otherXboxPagesAreNotGames() {
        assertNull(RecentGames.xboxGame("https://www.xbox.com/en-US/play", "Xbox Cloud Gaming"))
        assertNull(RecentGames.xboxGame("https://www.xbox.com/en-US/play/gallery/all-games", ""))
        assertNull(RecentGames.xboxGame("https://evil.example/play/games/x/BT5P2X999VH2", ""))
    }

    @Test fun theLastPlayedComesFirstWithoutRepeatsAndTheListStaysShort() {
        var list = emptyList<Game>()
        for (i in 1..12) list = RecentGames.played(list, Game("xbox:$i", "G$i", "u$i"), max = 8)
        assertEquals(8, list.size)
        assertEquals("xbox:12", list.first().key)
        list = RecentGames.played(list, Game("xbox:9", "G9 again", "u9"), max = 8)
        assertEquals("xbox:9", list.first().key)
        assertEquals("G9 again", list.first().title)
        assertEquals(8, list.size)
        assertEquals(1, list.count { it.key == "xbox:9" })
    }

    @Test fun theListSurvivesSavingWithOddCharacters() {
        val list = listOf(Game("xbox:A", "Tab\there", "https://www.xbox.com/play/launch/a/AAAAAAAAAAAA"), Game("xbox:B", "Line\nbreak", "u"))
        val back = RecentGames.decode(RecentGames.encode(list))
        assertEquals(list.map { it.key }, back.map { it.key })
        assertEquals("Tab here", back[0].title)
        assertEquals("Line break", back[1].title)
        assertEquals(emptyList<Game>(), RecentGames.decode("garbage"))
    }
}
