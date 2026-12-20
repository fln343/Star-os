package com.staros.vr

import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.staros.vr.input.*
import com.staros.vr.panel.*
import com.staros.vr.ui.TextTarget
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3

/**
 * Debug-only integration test. Drive the production recognizer, ray intersection, router,
 * Injector and real Android views. No shell taps, network or website are required.
 * Only the panel under test is eligible to receive these artificial gestures.
 */
internal class HandUiReplay(private val sys: StarSystem, profile: Int, private val slowDelivery: Boolean = false) {
    private val handler = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<() -> Unit>()
    private val root = sys.activity.findViewById<ViewGroup>(android.R.id.content)
    private val host = PanelHost(sys.ui,800,500)
    private val scroll = ScrollView(sys.ui)
    private val desktop = Panel(101, Panel.Kind.WINDOW,host,PanelGeometry(width=1.5f,distance=1.5f))
    private var panel = desktop
    private val router = InputRouter(listOf(desktop),{ o,d -> panel.geometry.hit(o,d)?.let { panel to it } }) { it.run() }
    private val input = HandInput(router).apply { response = HandResponse.from(profile) }
    private var now = 12_000_000_000L
    private var downs = 0
    private var cancels = 0
    private var moves = 0
    private var target = 0
    private var clicks = 0
    private val rows = mutableListOf<Int>()
    private var longPresses = 0
    private var checkingHold = false
    private var grabFrames = 0
    private var extra = 0
    private var keyboard = false
    private val failures = mutableListOf<String>()
    private val typed = StringBuilder()
    private var expected = ""
    private var scrolling = false
    private var dragged = 0
    private var resize = 0f
    private var retreat = 0f
    private var moved = 0f
    private var handoffYaw = 0f
    private var resizing = false
    private val writer = object: TextTarget {
        override fun insert(text:String) { typed.append(text) }
        override fun backspace() { if (typed.isNotEmpty()) typed.deleteCharAt(typed.lastIndex) }
        override fun enter() { typed.append('!') }
    }

    private fun verify(ok: Boolean,key: String) { if (!ok) failures += key }
    private fun add(call: () -> Unit) { queue.addLast(call) }
    private fun next() {
        if (queue.isEmpty()) {
            root.removeView(host)
            if (keyboard) sys.keyboard.hide()
            Log.i("StarQa","ui done failures=${failures.size} cases=$failures clicks=$clicks " +
                "rows=$rows long=$longPresses grab=$grabFrames profile=${input.response} slowDelivery=$slowDelivery unexpected=$extra downs=$downs cancels=$cancels moves=$moves scroll=$dragged width=$resize distance=$retreat move=$moved keys=$typed expected=$expected")
            return
        }
        try { queue.removeFirst().invoke() }
        catch (e: Exception) { failures.add(e.toString()); queue.clear(); Log.e("StarQa","ui",e) }
        handler.postDelayed({ next() },16L)
    }

    private fun pose(u: Float, v: Float, down: Boolean, right: Boolean = true, depth: Float = .45f): HandPose {
        val ray = panel.geometry.pointAt(u,v)
        val at = ray * (depth/-ray.z)
        val gap = if (down) .011f else .071f
        val sign = if (right) 1f else -1f
        val h = HandPose(right)
        h.timeNs = now
        h.pinchGap = gap
        h.reach[0] = if (down) 1.40f else 1.77f
        h.rawDepth = depth
        for (i in 1..20) {
            val f = (i-1)/4
            val j = (i-1)%4
            h.points[i].set(at+Vec3((f-1)*.019f*sign,-.023f*(3-j),0f))
        }
        h.points[0].set(at+Vec3(.027f*sign,-.143f,0f))
        if (keyboard || panel !== desktop) {
            h.points[8].set(at)
            h.points[4].set(at+Vec3(-gap*sign,0f,0f))
        } else {
            h.points[4].set(at+Vec3(-gap*.5f*sign,0f,0f))
            h.points[8].set(at+Vec3(gap*.5f*sign,0f,0f))
        }
        return h
    }

    private fun point(u:Float,v:Float,press:Boolean,right:Boolean=true):HandPose {
        val h=pose(u,v,false,right)
        h.reach.fill(.92f)
        h.reach[0]=1.74f
        val at=panel.geometry.pointAt(u,v)
        val tip=at*(.45f/-at.z)
        h.points[8].set(tip)
        h.points[4].set(tip+Vec3(if(right) -.07f else .07f,0f,0f))
        if(press) for(j in 6..8) h.points[j].z-=.020f*(j-5)/3f
        return h
    }

    private fun fist(u:Float,right:Boolean):HandPose = pose(u,.41f,true,right).also {
        it.reach.fill(.82f)
    }

    private fun frame(vararg h: HandPose) {
        val poses = h.toList()
        if (slowDelivery) {
            // One measured result per 100 ms, delayed 90 ms. Five of every six
            // display updates repeat the exact same camera result.
            repeat(6) { i -> display(poses,1f/60,now + 90_000_000L + i*16_666_666L) }
            now += 100_000_000L
        } else {
            display(poses,.033333f,now)
            now += 33_333_333L
        }
    }

    private fun display(poses: List<HandPose>, dt: Float, displayNs: Long) {
        input.advance(poses,Vec3(),Quat(),dt,displayNs)
        val p = router.right
        if (p.cancelled) cancels++
        if (p.pressed && !p.wasPressed) downs++
        router.update()
        if (p.moving && p.pressed) moves++
        if (scrolling) dragged = maxOf(dragged,scroll.scrollY)
        if (resizing) resize = maxOf(resize,desktop.target.width)
    }
    private fun hold(n: Int,down: Boolean=false,u: Float=.5f,v: Float=.5f) {
        repeat(n) { add { frame(pose(u,v,down)) } }
    }

    fun run() {
        if (sys.keyboard.isShowing) { Log.w("StarQa","ui skipped, keyboard already in use"); return }
        val column = LinearLayout(sys.ui).apply { orientation = LinearLayout.VERTICAL }
        repeat(16) { row ->
            column.addView(Button(sys.ui).apply {
                text = row.toString()
                setOnClickListener { rows += row; clicks++; if (scrolling || resizing) extra++ }
                setOnLongClickListener {
                    if (checkingHold) longPresses++
                    checkingHold
                }
            },LinearLayout.LayoutParams(800,100))
        }
        root.addView(host,FrameLayout.LayoutParams(800,500))
        scroll.addView(column)
        host.addView(scroll,FrameLayout.LayoutParams(800,500))
        router.gaze.active = false
        repeat(10) { add { frame(point(.5f,.5f,false)) } }
        repeat(5) {
            repeat(7) { add { frame(point(.5f,.5f,true)) } }
            repeat(7) { add { frame(point(.5f,.5f,false)) } }
        }
        add { verify(rows==List(5){2},"buttons=$rows"); target=clicks }
        // Move focus between neighbours, including a left index press.
        for ((row,right) in listOf(1 to true, 3 to false, 2 to true)) {
            for (i in 0..30) add { frame(point(.5f,(row+.5f)/5f,i in 11..18,right)) }
        }
        add {
            verify(rows.drop(target)==listOf(1,3,2),"neighbours=$rows")
            target=clicks
            checkingHold=true
        }
        hold(8)
        hold(10,true)
        hold(62,true)
        hold(9)
        add {
            verify(longPresses==0 && clicks==target,"stationary-pinch")
            checkingHold=false
        }
        repeat(22) { i -> add {
            val h=pose(.5f,.5f,true)
            h.reach.fill(.82f)
            frame(h)
            if (router.right.mode == Pointer.Mode.GRAB) grabFrames++
        } }
        hold(12)
        add {
            verify(grabFrames>0 && !desktop.held && clicks==target,"fist")
            panel=Panel(103,Panel.Kind.WINDOW,host,
                PanelGeometry(width=.32f,distance=.42f,aspect=500f/800f))
        }
        // Long-press a real button by holding the fingertip on its surface.
        repeat(12) { add { frame() } }
        add { checkingHold=true }
        repeat(94) { i -> add { frame(pose(.5f,.5f,false,depth=if(i in 10..81) .445f else .35f)) } }
        add {
            checkingHold=false
            verify(longPresses==1 && clicks==target,"long-press")
        }
        // Contact with a real Android button. Jitter about the surface, retract,
        // then touch with the other hand. Only one click per approach.
        repeat(9) { add { frame() } }
        for ((row,right) in listOf(1 to false, 2 to true)) {
            for (i in 0..35) add {
                val depth=when (i) {
                    in 0..10 -> .35f
                    11 -> .39f
                    12 -> .411f
                    in 13..17 -> .445f
                    in 18..24 -> if(i%2==0) .414f else .427f
                    else -> .35f
                }
                frame(pose(.5f,(row+.5f)/5f,false,right,depth))
            }
        }
        add {
            verify(rows.drop(target)==listOf(1,2),"surface=$rows")
            target=clicks
            panel=desktop
        }
        repeat(12) { add { frame() } }
        hold(14)
        repeat(5) { hold(1,true); hold(5) }
        add { verify(clicks==target,"one-sample-tap") }
        hold(6,true,v=.5f)
        repeat(9) { add { frame() } }
        hold(9,true,v=.1f)
        hold(10,v=.1f)
        add { verify(clicks==target,"lost-over-next-button"); verify(cancels>0,"missing-cancel") }
        hold(15,v=.79f)
        add { scrolling=true }
        hold(6,true,v=.79f)
        repeat(19) { j -> add { frame(pose(.5f,.79f-.59f*j/18f,true)) } }
        hold(6,true,v=.2f)
        hold(8,v=.2f)
        add {
            verify(clicks==target,"scroll-click")
            verify(dragged in 210..340,"scroll=$dragged")
            scrolling=false
            resizing=true
        }
        repeat(38) { i -> add {
            val offset = .105f + (i-12).coerceIn(0,13)*.007f
            val down = i in 7..28
            val l = pose(.5f-offset,.5f,down,false)
            val r = pose(.5f+offset,.5f,down,true)
            if (i%2==0) frame(l,r) else frame(r,l)
        } }
        add {
            verify(resize>1.8f,"resize=$resize")
            verify(clicks==target,"resize-click")
            resizing=false
        }
        // Grab with one fist, add the other, spread, gather, release one
        // hand and keep moving with the remaining fist. No intermediate taps.
        repeat(24) { add { frame() } }
        add {
            desktop.target.width=1.5f
            desktop.target.distance=1.5f
            desktop.target.yaw=0f
            resizing=true
        }
        repeat(30) { i -> add {
            frame(fist(.52f+(i-15).coerceAtLeast(0)*.007f,true))
            moved=maxOf(moved,kotlin.math.abs(desktop.target.yaw))
        } }
        add { verify(moved>.04f && desktop.held,"single-fist=$moved") }
        repeat(68) { i -> add {
            val offset=.12f+.007f*((i-22).coerceIn(0,15)-(i-40).coerceIn(0,19))
            val l=fist(.5f-offset,false)
            val r=fist(.5f+offset,true)
            if(i%2==0) frame(l,r) else frame(r,l)
            if(i==39) {
                verify(desktop.target.width>2.1f,"spread=${desktop.target.width}")
                resize=desktop.target.width
            }
            if(i==66) {
                retreat=desktop.target.distance
                verify(retreat>2.3f && desktop.target.width>=resize-.01f,"retreat=$retreat")
                handoffYaw=desktop.target.yaw
            }
        } }
        repeat(14) { add { frame(pose(.40f,.41f,false,false),fist(.592f,true)) } }
        add {
            verify(router.right.mode==Pointer.Mode.GRAB && desktop.held,"handoff")
            verify(kotlin.math.abs(desktop.target.yaw-handoffYaw)<.015f,"handoff-jump")
        }
        repeat(15) { i -> add { frame(fist(.592f+i*.007f,true)) } }
        add { verify(kotlin.math.abs(desktop.target.yaw-handoffYaw)>.04f,"resume-move") }
        hold(12)
        add {
            verify(!desktop.held && target==clicks && extra==0,"fist-release")
            resizing=false
        }
        repeat(24) { add { frame() } }
        add {
            sys.keyboard.show(writer,null)
            keyboard=true
            panel=Panel(202,Panel.Kind.KEYBOARD,sys.keyboard.window.host,
                PanelGeometry(width=.32f,distance=.42f,aspect=400f/900f))
        }
        repeat(12) { add { frame() } }
        add {
            expected = if (findKey(panel.host,"س")!=null) "سلامسلام" else "starstar"
            for (key in expected) {
                val view = checkNotNull(findKey(panel.host,key.toString()))
                val rect = Rect(0,0,view.width,view.height)
                panel.host.offsetDescendantRectToMyCoords(view,rect)
                val u=rect.exactCenterX()/panel.host.logicalW
                val v=rect.exactCenterY()/panel.host.logicalH
                // Move to a new key in front of the keyboard. Hold contact over several
                // samples, then draw back. A key is allowed to insert exactly once.
                for (i in 0..23) add {
                    val depth=when (i) { in 0..6 -> .36f; 7 -> .39f; 8 -> .411f; in 9..15 -> .446f; 16 -> .41f; else -> .355f }
                    frame(pose(u,v,false,depth=depth))
                }
            }
            add { verify(typed.toString()==expected,"key-mismatch") }
        }
        Log.i("StarQa","ui start")
        handler.postDelayed({ next() },160L)
    }

    private fun findKey(root:View, key:String): View? {
        if (root.contentDescription?.toString()==key && root.isClickable) return root
        if (root is ViewGroup) for (i in 0 until root.childCount)
            findKey(root.getChildAt(i),key)?.let { return it }
        return null
    }
}
