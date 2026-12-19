package com.staros.vr

import android.os.SystemClock
import android.util.Log
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import com.staros.vr.input.*
import com.staros.vr.panel.*
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3

/** Debug-only path from camera YUV and MediaPipe through to a real Android listener.
 * Keep the artificial pictures away from the user's actual windows. */
internal class OpticalButtons(private val sys: StarSystem, near: Boolean) {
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
    }

    fun sample(poses:List<HandPose>,seconds:Float) {
        sys.main.post {
            val now=SystemClock.elapsedRealtimeNanos()
            val dt=((now-last)/1e9f).coerceIn(.001f,.05f)
            t=seconds
            last=now
            input.advance(poses,Vec3(),Quat(),dt,now)
            router.update()
            results++
            val p=if (router.right.active) router.right else router.left
            if (p.active && p.hoverPanel === panel) hovers++
        }
    }

    fun finish() {
        sys.main.post {
            sys.renderer.handInput.devHands=saved
            root.removeView(host)
            Log.i("StarQa","buttons results=$results hovers=$hovers clicks=${counts.joinToString(",")} extra=$extra")
        }
    }
}
