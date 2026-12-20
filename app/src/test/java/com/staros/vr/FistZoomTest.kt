package com.staros.vr

import com.staros.vr.input.FistZoom
import com.staros.vr.panel.PanelGeometry
import org.junit.Assert.*
import org.junit.Test

class FistZoomTest {
    @Test fun spreadingGrowsThenGatheringRecedesWithoutReducingPhysicalWidth() {
        val g=PanelGeometry(distance=1.4f,width=1.2f)
        val zoom=FistZoom()
        zoom.start(g,.4f)
        zoom.update(g,.6f)
        assertEquals(1.8f,g.width,.001f)
        assertEquals(1.4f,g.distance,.001f)
        repeat(60) {
            zoom.update(g,.3f)
            assertEquals(1.8f,g.width,.001f)
            assertEquals(2.8f,g.distance,.001f)
            zoom.update(g,.6f)
            assertEquals(1.4f,g.distance,.001f)
        }
    }

    @Test fun gatheringFirstRecedesAndARegrabStartsAtTheNewDistance() {
        val g=PanelGeometry(distance=1.5f,width=1f)
        val z=FistZoom()
        z.start(g,.6f)
        z.update(g,.3f)
        assertEquals(3f,g.distance,.001f)
        assertEquals(1f,g.width,.001f)
        z.start(g,.28f)
        for(i in 0..150) z.update(g,if(i%2==0).285f else .276f)
        assertEquals(3f,g.distance,.001f)
        assertEquals(1f,g.width,.001f)
        z.update(g,Float.NaN)
        assertEquals(3f,g.distance,.001f)
        z.update(g,0f)
        assertEquals(6f,g.distance,.001f)
    }
}
