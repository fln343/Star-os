package com.staros.vr.input

import com.staros.vr.panel.PanelGeometry
import kotlin.math.abs

/** Starts from the layout actually held. Spread grows the screen. Gathering
 * the fists retains its physical width and moves it away in depth. */
internal class FistZoom {
    private var initialWidth=0f
    private var initialDistance=0f
    private var initialSpan=0f
    private var peak=0f
    private var last=0f

    fun start(g: PanelGeometry, span: Float) {
        initialWidth=g.width
        initialDistance=g.distance
        initialSpan=maxOf(span,TwoHands.MIN_SPAN)
        peak=initialSpan
        last=initialSpan
    }

    fun update(g: PanelGeometry, span: Float) {
        if (!span.isFinite() || initialSpan==0f) return
        val current=span.coerceIn(TwoHands.MIN_SPAN,initialSpan*TwoHands.MAX_RATIO)
        if (abs(current-last)<.012f) return
        last=current
        peak=maxOf(peak,current)
        g.width=maxOf(initialWidth,TwoHands.width(initialWidth,initialSpan,peak,initialDistance))
        // The peak is a fixed reference, never a per-frame multiplier. Reopening
        // to the same span precisely undoes a retreat, even after many cycles.
        val retreat=(peak/current).coerceIn(1f,TwoHands.MAX_RATIO)
        g.distance=(initialDistance*retreat).coerceIn(initialDistance, PanelGeometry.MAX_DISTANCE)
    }
}
