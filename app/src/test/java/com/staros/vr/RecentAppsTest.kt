package com.staros.vr

import com.staros.vr.apps.RecentApps
import org.junit.Assert.assertEquals
import org.junit.Test

class RecentAppsTest {
    @Test fun theLastOpenedGoesFirstOnceAndOldOnesFallOff() {
        var list = emptyList<RecentApps.Entry>()
        for ((i, k) in listOf("web:youtube", "app:com.roblox.client", "web:netflix", "web:youtube").withIndex())
            list = RecentApps.opened(list, k, 1000L * i, max = 3)
        assertEquals(listOf("web:youtube", "web:netflix", "app:com.roblox.client"), list.map { it.key })
        assertEquals(3000L, list.first().at)
        list = RecentApps.opened(list, "chess", 4000L, max = 3)
        assertEquals(listOf("chess", "web:youtube", "web:netflix"), list.map { it.key })
    }

    @Test fun survivesSavingAndSkipsBrokenLines() {
        val list = listOf(RecentApps.Entry("web:x", 5L), RecentApps.Entry("app:a.b", 7L))
        assertEquals(list, RecentApps.decode(RecentApps.encode(list)))
        assertEquals(listOf(RecentApps.Entry("web:x", 5L)), RecentApps.decode("web:x\t5\nbroken\n\tx\napp:c\tnotanumber"))
    }

    @Test fun agoReadsLikeAPerson() {
        val m = 60_000L
        assertEquals(RecentApps.Ago(RecentApps.Unit.NOW, 0), RecentApps.ago(10 * m, 10 * m - 20_000))
        assertEquals(RecentApps.Ago(RecentApps.Unit.MINUTES, 20), RecentApps.ago(30 * m, 10 * m))
        assertEquals(RecentApps.Ago(RecentApps.Unit.HOURS, 3), RecentApps.ago(200 * m, 20 * m))
        assertEquals(RecentApps.Ago(RecentApps.Unit.DAYS, 2), RecentApps.ago(3000 * m, 0))
        // A clock that went back never says "in the future".
        assertEquals(RecentApps.Ago(RecentApps.Unit.NOW, 0), RecentApps.ago(0, 5 * m))
    }
}
