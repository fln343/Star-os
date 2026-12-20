package com.staros.vr

import android.graphics.Canvas
import android.graphics.Paint
import android.util.Log
import com.staros.vr.input.HandPose
import kotlin.math.*

/** Development-only synthetic camera bench. Static public test photos on a known
 * trajectory are a repeatable stressor, not measurements of a phone's real shutter. */
internal class OpticalReplay(private val sys:StarSystem, private val trial:String, private val fov:Float) {
    val buttons = when (trial) {
        "nearButtons", "buttons" -> OpticalButtons(sys,trial=="nearButtons",0L)
        "slowButtons" -> OpticalButtons(sys,true,55L)
        else -> null
    }
    fun zoom(t:Float):Float {
        if (buttons==null) return 1f
        // Moving away from the headset increases hand depth. Four pushes and releases.
        val phase=t%1.5f
        return 1f-.13f*minOf((phase-.45f)/.18f,(1.20f-phase)/.23f).coerceIn(0f,1f)
    }
    private val expected = if (trial == "pair") 2 else 1
    private val mark = Paint().apply { color = 0xFF8A8F96.toInt() }
    private val samples = HashMap<Long,Float>()
    private val inference = ArrayList<Float>()
    private val conversion = ArrayList<Float>()
    private val queue = ArrayList<Float>()
    private val resolve = ArrayList<Float>()
    private val error = ArrayList<Float>()
    private val render = ArrayList<Float>()
    private val skin = ArrayList<Float>()
    private val filter = ArrayList<Float>()
    private val route = ArrayList<Float>()
    private val pr = IntArray(641)
    private val pg = IntArray(641)
    private val pb = IntArray(641)
    private var incomplete = 0
    private var extra = 0
    private var swaps = 0
    private var lastId: Boolean? = null
    private var full = 0
    private var gapStart = 0L
    private var peakGap = 0f
    private var gaps = 0
    private var recovered = 0
    private var noHand = 0
    private var weak = 0
    private var opacitySteps = 0
    private var lastOpacity = -1f
    private var downs = 0
    private var taps = -1
    private var tapStart = 0
    private var wasDown = false
    private var anchor = Float.NaN
    private val startRejected = sys.hands.droppedQuality
    private val startFar = sys.hands.farHands
    private val startDropped = sys.hands.dropped
    private val startTime = android.os.SystemClock.elapsedRealtimeNanos()

    fun offset(t: Float) = when(trial) {
        "rapid", "blur", "sparse" -> .235f*sin(t*10.4f)
        "turn" -> .22f-.88f*abs(t%1f-.5f)
        "pair" -> .087f*sin(t*8.2f)
        "cover" -> .12f*sin(t*4f)
        else -> 0f
    }
    fun angle(t: Float) = if (trial=="rotate") 76f*sin(t*4.7f) else 0f
    fun mask(canvas: Canvas,cx:Float,cy:Float,w:Float,h:Float,t:Float) {
        if (trial!="cover") return
        when (t%2f) {
            in .50f.. .74f -> canvas.drawRect(cx-.09f*w,cy-.5f*h,cx+.09f*w,cy-.15f*h,mark)
            in 1.25f..1.35f -> canvas.drawColor(mark.color)
        }
    }
    /** Horizontal box integration over a nominal 16 ms exposure. */
    fun blur(pixels:IntArray,t:Float) {
        if (trial!="blur") return
        val r = (320*abs(offset(t+.008f)-offset(t-.008f))).roundToInt()
        if (r < 1) return
        for (row in 0 until 480) {
            val k = row*640
            for (i in 0 until 640) {
                val p=pixels[k+i]
                pr[i+1]=pr[i]+((p shr 16) and 255)
                pg[i+1]=pg[i]+((p shr 8) and 255)
                pb[i+1]=pb[i]+(p and 255)
            }
            for (i in 0 until 640) {
                val a=maxOf(i-r,0); val b=minOf(i+r+1,640); val n=b-a
                pixels[k+i] = 0xFF000000.toInt() or (((pr[b]-pr[a])/n) shl 16) or
                    (((pg[b]-pg[a])/n) shl 8) or ((pb[b]-pb[a])/n)
            }
        }
    }

    @Synchronized fun offered(stamp:Long,t:Float) { samples[stamp]=t }

    @Synchronized fun record(out:List<HandPose>) {
        val h=sys.hands
        val stamp=h.latestTimeNs
        val t=samples[stamp] ?: return
        if (stamp<startTime) return
        buttons?.sample(out,t)
        inference += h.inferenceMs
        conversion += h.convertMs
        resolve += h.resolveMs
        queue += h.queueMs
        weak += out.count { !it.reliable }
        if (out.size < expected) {
            incomplete++
            if (gapStart==0L) { gaps++; gapStart=stamp }
        } else {
            full++
            if (gapStart!=0L) {
                peakGap = maxOf(peakGap,(stamp-gapStart)/1e6f)
                recovered++
                gapStart = 0L
            }
        }
        if (out.size > expected) extra++
        if (expected == 1 && out.size == 1) {
            val p = out.first()
            if (lastId!=null && p.right!=lastId) swaps++
            lastId=p.right
            // Lateral error against the known photo trajectory, in input pixels,
            // relative to the first observed wrist. Rotation changes the wrist offset.
            if (trial!="rotate") {
                val w=p.points[0]
                val u=.5f + w.x/(2f*tan(.5f*fov)*maxOf(.04f,-w.z-.09f))
                val delta=u-offset(t)
                if (anchor.isNaN()) anchor=delta
                if (t>.35f) error += 640f*abs(delta-anchor)
            }
        }
        if (buttons == null) sys.gl { observeDisplay(t) }
    }

    /** Samples the latest GL state once per result. Missed inference != missing render. */
    @Synchronized private fun observeDisplay(t:Float) {
        val renderer=sys.renderer
        val shown=renderer.handInput.visible
        if (t < .40f) return
        val a = shown.maxOfOrNull { it.alpha } ?: 0f
        if (lastOpacity>=0f && abs(a-lastOpacity)>.35f) opacitySteps++
        lastOpacity=a
        if (shown.count { it.alpha>.05f } < expected) noHand++
        val active=renderer.input.left.pressed || renderer.input.right.pressed
        if (trial=="cover" && (t%2f in .40f.. .92f || active)) {
            val p = if (renderer.input.left.pressed) renderer.input.left else renderer.input.right
            val h = sys.hands.latest.firstOrNull()
            val gap = h?.pinchGap
            val index = h?.reach?.get(0)
            val others = h?.reach?.drop(1)?.joinToString(",")
            val sep = h?.let { (it.points[4]-it.points[8]).length() }
            Log.i("StarQa","cover t=$t active=$active fist=${p.fist} touch=${p.touching} gap=$gap image=$sep index=$index other=$others depth=${h?.rawDepth} quality=${h?.quality}")
        }
        val impulses = renderer.input.left.pressesBegun + renderer.input.right.pressesBegun
        if (taps == -1) tapStart = impulses
        taps = impulses-tapStart
        if (active && !wasDown) downs++
        wasDown=active
        render += renderer.frameMs
        skin += renderer.skinMs
        filter += renderer.handInputMs
        route += renderer.routingMs
    }

    @Synchronized fun report(sent:Int) {
        if (buttons != null) return
        fun mid(list:List<Float>):Float = if (list.isEmpty()) -1f else list.sorted()[list.size/2]
        val h=sys.hands
        Log.i("StarQa","optical case=$trial gpu=${h.usingGpu} rate=${h.budget.rate} offered=${samples.size} " +
            "sent=$sent results=${inference.size} full=$full incomplete=$incomplete gaps=$gaps recoveries=$recovered maxGapMs=$peakGap " +
            "extra=$extra swaps=$swaps weak=$weak rejected=${h.droppedQuality-startRejected} far=${h.farHands-startFar} " +
            "dropped=${h.dropped-startDropped} shownSamples=${render.size} missing=$noHand opacitySteps=$opacitySteps " +
            "pressed=$downs taps=$taps medianPixelError=${mid(error)} convertMs=${mid(conversion)} inferMs=${mid(inference)} " +
            "queueMs=${mid(queue)} resolveMs=${mid(resolve)} filterMs=${mid(filter)} skinMs=${mid(skin)} " +
            "routeMs=${mid(route)} frameMs=${mid(render)}")
    }
}
