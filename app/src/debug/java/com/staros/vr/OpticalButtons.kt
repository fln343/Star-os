package com.staros.vr

import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import com.staros.vr.input.*
import com.staros.vr.panel.*
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3

/** Debug-only path from camera YUV and MediaPipe through to a real Android listener.
 * Keep the artificial pictures away from the user's actual windows. */
internal class OpticalButtons(private val sys: StarSystem, near: Boolean, private val delayMs:Long) : Choreographer.FrameCallback {
    private val root = sys.activity.findViewById<ViewGroup>(android.R.id.content)
    private val host = PanelHost(sys.ui,800,500)
    private val panel = Panel(307,Panel.Kind.WINDOW,host,PanelGeometry(width=if(near)1.2f else 2.2f,distance=if(near).82f else 1.4f))
    private val router = InputRouter(listOf(panel),{ o,d -> panel.geometry.hit(o,d)?.let { panel to it } }) { it.run() }
    private val input = HandInput(router)
    private val saved = sys.renderer.handInput.devHands
    private val counts = IntArray(4)
    private var extra = 0
    private var hovers = 0
    private var results = 0
    private var t = 0f
    private var last = 0L
    private var pending = emptyList<HandPose>()
    private var displaying = pending
    private var frames = 0
    private var stale = 0
    private var active = true
    private val vsync = Choreographer.getInstance()

    init {
        sys.renderer.handInput.devHands = emptyList()
        router.gaze.active=false
        root.addView(host,FrameLayout.LayoutParams(800,500))
        host.addView(Button(sys.ui).apply {
            setText(android.R.string.ok)
            setOnClickListener {
                val cycle=(t/1.5f).toInt()
                if (cycle in counts.indices && t%1.5f in .42f..1.15f) counts[cycle]++ else extra++
            }
        },FrameLayout.LayoutParams(800,500))
        vsync.postFrameCallback(this)
    }

    fun sample(poses:List<HandPose>,seconds:Float) {
        sys.main.postDelayed({
            if (active) {
                pending=poses
                t=seconds
            }
        },delayMs)
    }

    // Use a real display clock. Driving input from only the detector callback
    // misses cancellation, expiration and duplicate edges on intervening frames.
    override fun doFrame(frameTimeNanos: Long) {
        if (!active) return
        val now=SystemClock.elapsedRealtimeNanos()
        val dt=((now-last)/1e9f).coerceIn(.001f,.05f)
        last=now
        frames++
        input.advance(pending,Vec3(),Quat(),dt,now)
        router.update()
        if (pending !== displaying) {
            displaying=pending
            results++
            if (pending.any { now-it.timeNs>HandInput.INPUT_NS }) stale++
            val p=if (router.right.active) router.right else router.left
            if (p.active && p.hoverPanel === panel) hovers++
        }
        vsync.postFrameCallback(this)
    }

    fun finish() {
        sys.main.post {
            active=false
            vsync.removeFrameCallback(this)
            sys.renderer.handInput.devHands=saved
            root.removeView(host)
            Log.i("StarQa","buttons results=$results hovers=$hovers frames=$frames stale=$stale delay=$delayMs clicks=${counts.joinToString(",")} extra=$extra")
        }
    }
}
