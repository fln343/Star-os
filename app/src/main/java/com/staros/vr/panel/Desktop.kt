package com.staros.vr.panel

import android.opengl.GLES30
import com.staros.vr.gl.Mesh
import com.staros.vr.gl.Program
import com.staros.vr.gl.ShaderLib
import com.staros.vr.vr.Mat4
import com.staros.vr.vr.Vec3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** One window in VR. Geometry and animation state belong to the GL thread. */
class Panel(
    val id: Int,
    val kind: Kind,
    val host: PanelHost,
    initial: PanelGeometry,
) {
    enum class Kind { HOME, DOCK, WINDOW, KEYBOARD, DIALOG, TOAST, BOOT, TUTORIAL, CONTROLS }

    /** What is drawn now. */
    val geometry = PanelGeometry().also { it.copyFrom(initial); it.fixedPosition = initial.fixedPosition; it.fixedRotation = initial.fixedRotation }
    /** Where buttons and hands are taking it: what is drawn glides there. */
    val target = PanelGeometry().also { it.copyFrom(initial) }

    var texture: PanelTexture? = null
    internal var next: PanelTexture? = null
    var visible = true
    var opacity = 0f
    var hover = 0f
    var hoverTarget = 0f
    var dim = 1f
    /** Where [dim] is heading (focus mode fades the others out). */
    var dimTarget = 1f
    var cornerRadius = 0.022f
    /** Can be taken hold of: by its bar, or anywhere with a closed hand (the dock has no bar: a closed hand only). */
    var grabbable = kind == Kind.WINDOW || kind == Kind.HOME || kind == Kind.KEYBOARD || kind == Kind.DOCK
    var resizable = kind == Kind.WINDOW || kind == Kind.HOME || kind == Kind.KEYBOARD
    /** Drawn after everything else (keyboard, dialogs, toasts). */
    var onTop = kind == Kind.KEYBOARD || kind == Kind.DIALOG || kind == Kind.TOAST || kind == Kind.CONTROLS
    var closing = false
    internal var scale = 0f
    internal var pendingScale = 0f
    internal var pendingSince = 0f
    /** Set while a hand or the look holds it: it follows the hand quickly instead of gliding. */
    var held = false
    /** You put it where it is (moved or sized it yourself): it stays there instead of coming round with you. */
    var userPlaced = false
    /**
     * Only a fingertip at its surface shows it a pointer (a web page): pointing from further away, or the look, sends
     * it nothing, so a playing video's buttons are not woken over the film by a hand's or head's small shake.
     */
    @Volatile var nearHoverOnly = false

    val isShown get() = visible && opacity > 0.01f && texture?.hasContent == true
}

/**
 * All the windows in VR and how they are drawn. Everything here runs on the GL thread; the
 * [post] callback runs a task on the UI thread.
 */
class Desktop(lib: ShaderLib, private val post: (Runnable) -> Unit) {
    val panels = ArrayList<Panel>()
    private val program = lib.program("panel", listOf("panel.vert"), listOf("panel.frag"))
    private val copy = lib.oesProgram("oes_copy", "oes_copy.vert", "oes_copy.frag")
    private val grid = Mesh.grid(64)
    private val tri = Mesh.fullscreen()
    private val model = FloatArray(16)
    private val mvp = FloatArray(16)
    private var aniso = 1f
    var maxTextureSide = 2048
    /** Eye pixels per radian at the lens centre; set by the renderer. */
    var eyePxPerRad = 900f
    /** 1..3 from the "text sharpness" setting. */
    var sharpness = 2
    private var clock = 0f

    init {
        val ext = GLES30.glGetString(GLES30.GL_EXTENSIONS) ?: ""
        if (ext.contains("GL_EXT_texture_filter_anisotropic")) {
            val m = FloatArray(1)
            GLES30.glGetFloatv(PanelTexture.GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT, m, 0)
            aniso = min(8f, m[0])
        }
        val mx = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, mx, 0)
        maxTextureSide = min(mx[0], 4096)
    }

    fun byId(id: Int) = panels.firstOrNull { it.id == id }

    /** The practice boards stay where they were put (you walk to them); everything else comes with you. */
    private fun follows(p: Panel) = p.kind != Panel.Kind.TUTORIAL && p.target.fixedPosition == null && p.geometry.fixedPosition == null

    /** The screens you work with, as seen from where they are set around you (for [ViewFollow]). */
    fun followScreens(out: MutableList<ViewFollow.Screen>) {
        for (p in panels) {
            if (!p.visible || p.closing || !follows(p)) continue
            if (p.kind != Panel.Kind.WINDOW && p.kind != Panel.Kind.HOME && p.kind != Panel.Kind.DOCK && p.kind != Panel.Kind.KEYBOARD) continue
            val t = p.target
            val d = maxOf(t.distance, 0.1f)
            out.add(ViewFollow.Screen(t.yaw, t.pitch, kotlin.math.atan(t.width / 2f / d), kotlin.math.atan(t.height / 2f / d), moves = !p.userPlaced))
        }
    }

    /** Turns everything that comes with you by [dYaw] and [dPitch] (radians): it glides round to there. */
    fun turnAll(dYaw: Float, dPitch: Float) {
        for (p in panels) {
            if (p.closing || !follows(p) || p.userPlaced || p.kind == Panel.Kind.TOAST || p.kind == Panel.Kind.BOOT) continue
            p.target.yaw += dYaw
            p.target.pitch = (p.target.pitch + dPitch).coerceIn(-ViewFollow.MAX_PITCH - 0.4f, ViewFollow.MAX_PITCH + 0.1f)
        }
    }

    /** How far [eye] is from the closest window you can see (for [Walkabout]). */
    fun nearestTo(eye: Vec3): Float {
        var best = Float.MAX_VALUE
        for (p in panels) {
            if (!p.visible || p.closing || p.kind == Panel.Kind.TOAST || p.kind == Panel.Kind.BOOT) continue
            val d = (p.geometry.position - eye).length()
            if (d < best) best = d
        }
        return best
    }

    fun add(p: Panel) {
        if (follows(p)) { p.target.center.set(center); p.geometry.center.set(center) }
        panels.add(p)
        chooseScale(p, force = true)
    }

    /** Starts fading [p] out, shrinking back a little as it goes; it is released once invisible. */
    fun close(p: Panel) {
        p.closing = true
        p.visible = false
        if (p.kind in POPS) Motion.closeTo(p.target)
    }

    private fun release(p: Panel) {
        panels.remove(p)
        val t = p.texture; val n = p.next
        p.texture = null; p.next = null
        post(Runnable {
            p.host.surface = null
            (p.host.parent as? android.view.ViewGroup)?.removeView(p.host)
        })
        // Released one frame later so the UI thread has stopped drawing into them.
        deferred.add { t?.release(); n?.release() }
    }

    private val deferred = ArrayList<() -> Unit>()

    private fun steps(): FloatArray = floatArrayOf(0.375f, 0.5f, 0.625f, 0.75f, 0.875f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)

    /** Picks a texture size that matches how big the window looks, so text is sharp but cheap. */
    private fun chooseScale(p: Panel, force: Boolean) {
        val factor = when (sharpness) { 1 -> 1.0f; 2 -> 1.4f; else -> 2.0f }
        val need = p.target.angularWidth() * eyePxPerRad * factor
        var s = need / p.host.logicalW
        val maxS = min(maxTextureSide.toFloat() / p.host.logicalW, maxTextureSide.toFloat() / p.host.logicalH)
        s = min(s, maxS)
        val st = steps()
        var pick = st[0]
        for (x in st) if (x <= s * 1.08f) pick = x
        if (pick > maxS) pick = maxS
        if (force) { applyScale(p, pick); return }
        if (abs(pick - p.scale) < 1e-3f) { p.pendingScale = 0f; return }
        if (abs(pick - p.pendingScale) > 1e-3f) { p.pendingScale = pick; p.pendingSince = clock; return }
        if (clock - p.pendingSince > 0.5f && !p.held) applyScale(p, pick)
    }

    private fun applyScale(p: Panel, s: Float) {
        p.scale = s; p.pendingScale = 0f
        val w = max(16, (p.host.logicalW * s).toInt())
        val h = max(16, (p.host.logicalH * s).toInt())
        val cur = p.next ?: p.texture
        if (cur != null && cur.width == w && cur.height == h) return
        val t = PanelTexture(w, h, copy, tri, aniso)
        p.next?.let { old -> deferred.add { old.release() } }
        p.next = t
        post(Runnable { p.host.surface = t.surface })
    }

    /** Advances animations and pulls new window images. Call once per frame. */
    fun update(dt: Float) {
        clock += dt
        if (deferred.isNotEmpty()) { val d = ArrayList(deferred); deferred.clear(); d.forEach { it() } }
        val k = Motion.glide(dt)
        val kHeld = Motion.follow(dt)
        for (p in ArrayList(panels)) {
            val n = p.next
            if (n != null) {
                n.update()
                if (n.hasContent) {
                    val old = p.texture
                    p.texture = n; p.next = null
                    if (old != null) deferred.add { old.release() }
                }
            }
            p.texture?.update()
            val want = if (p.visible) 1f else 0f
            // Coming into view from nothing: start a little smaller and further, then glide in.
            if (p.visible && p.opacity == 0f && !p.closing && p.kind in POPS) Motion.popFrom(p.geometry, p.target)
            p.opacity += (want - p.opacity) * (1f - kotlin.math.exp(-dt * 10f))
            if (abs(want - p.opacity) < 0.003f) p.opacity = want
            p.hover += (p.hoverTarget - p.hover) * (1f - kotlin.math.exp(-dt * 14f))
            p.dim += (p.dimTarget - p.dim) * (1f - kotlin.math.exp(-dt * 5f))
            if (p.closing && p.opacity <= 0.01f) { release(p); continue }
            val paused = !p.visible && p.opacity <= 0.01f
            if (p.host.paused != paused) {
                p.host.paused = paused
                if (!paused) post(Runnable { p.host.invalidate() })
            }
            ease(p.geometry, p.target, if (p.held) kHeld else k)
            if (((clock * 2f).toInt() + p.id) % 2 == 0 || p.scale == 0f) chooseScale(p, force = p.scale == 0f)
        }
    }

    private fun ease(g: PanelGeometry, t: PanelGeometry, k: Float) {
        g.yaw += com.staros.vr.vr.VrMath.angleDiff(t.yaw, g.yaw) * k
        g.pitch += (t.pitch - g.pitch) * k
        g.distance += (t.distance - g.distance) * k
        g.width += (t.width - g.width) * k
        g.aspect = t.aspect
        g.curved = t.curved
        g.curvature += (t.curvature - g.curvature) * k
        g.center.set(g.center.lerp(t.center, k))
    }

    /** The middle all windows sit around (see [Walkabout]). */
    val center = Vec3()

    fun setCenter(c: Vec3) {
        center.set(c)
        for (p in panels) {
            if (!follows(p)) continue
            p.target.center.set(c); p.geometry.center.set(c)
        }
    }

    /** Nearest window hit by a ray (ignores fading windows). */
    fun hit(origin: Vec3, dir: Vec3, skip: Panel? = null): Pair<Panel, PanelHit>? {
        var best: Pair<Panel, PanelHit>? = null
        // Windows drawn on top win even if slightly behind.
        for (onTop in listOf(true, false)) {
            for (p in panels) {
                if (p === skip || p.onTop != onTop || !p.visible || p.closing || p.texture == null) continue
                val h = p.geometry.hit(origin, dir) ?: continue
                if (best == null || h.t < best.second.t) best = p to h
            }
            if (best != null) return best
        }
        return null
    }

    /** Draws every window for one eye. Depth is tested against the place but not written. */
    fun draw(viewProj: FloatArray, eye: Vec3, dim: Float, light: FloatArray, blur: Int = 0, eyeW: Int = 1, eyeH: Int = 1) {
        val list = panels.filter { it.isShown }
        if (list.isEmpty()) return
        val sorted = list.sortedWith(compareBy<Panel> { it.onTop }.thenByDescending { (it.geometry.position - eye).length() })
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDepthMask(false)
        program.use()
        program.i1("uTex", 0)
        program.f3("uLight", light[0], light[1], light[2])
        program.i1("uBlur", 1)
        program.f2("uInvEye", 1f / eyeW, 1f / eyeH)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, blur)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        for (p in sorted) {
            if (p.onTop) GLES30.glDisable(GLES30.GL_DEPTH_TEST) else GLES30.glEnable(GLES30.GL_DEPTH_TEST)
            val g = p.geometry
            Mat4.trs(model, g.position, g.rotation)
            Mat4.mul(mvp, viewProj, model)
            program.mat4("uMvp", mvp)
            program.f2("uSize", g.width, g.height)
            program.f1("uArc", g.arc)
            program.f1("uRadius", min(p.cornerRadius, min(g.width, g.height) * 0.25f))
            program.f1("uOpacity", p.opacity)
            // Glass windows draw their own light edge; a glow round the whole window area would show
            // as a box around the home (its clock and status sit outside the glass).
            program.f1("uHover", if (p.host.frostRects.isEmpty()) p.hover else 0f)
            program.f1("uDim", dim * p.dim)
            program.f1("uBgDim", p.dim)
            program.f2("uPx", p.host.logicalW.toFloat(), p.host.logicalH.toFloat())
            setFrost(if (blur != 0) p.host.frostRects else NO_FROST)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, p.texture!!.texture)
            grid.draw()
        }
        GLES30.glDepthMask(true)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private val frostRect = FloatArray(PanelHost.MAX_FROST * 4)
    private val frostRad = FloatArray(PanelHost.MAX_FROST)

    /** A window's glass areas (see PanelHost.frostRects) for panel.frag. */
    private fun setFrost(r: FloatArray) {
        val n = minOf(r.size / 5, PanelHost.MAX_FROST)
        for (i in 0 until n) {
            for (k in 0..3) frostRect[i * 4 + k] = r[i * 5 + k]
            frostRad[i] = r[i * 5 + 4]
        }
        GLES30.glUniform1i(program.loc("uFrostN"), n)
        if (n > 0) {
            GLES30.glUniform4fv(program.loc("uFrostRect"), n, frostRect, 0)
            GLES30.glUniform1fv(program.loc("uFrostRad"), n, frostRad, 0)
        }
    }

    companion object {
        private val NO_FROST = FloatArray(0)
        /** Windows that pop in and shrink away (not the dock, the boot logo or notices). */
        private val POPS = setOf(Panel.Kind.WINDOW, Panel.Kind.HOME, Panel.Kind.KEYBOARD)
    }

    fun releaseAll() {
        for (p in panels) { p.texture?.release(); p.next?.release() }
        deferred.forEach { it() }; deferred.clear()
        panels.clear()
        program.release(); copy.release(); grid.release(); tri.release()
    }
}
