package com.staros.vr.gl

import android.opengl.GLES30

/**
 * Frosted glass: the place behind the windows, small and blurred, so a window's glass shows a
 * soft, coloured blur of what is behind it instead of a flat tint.
 *
 * Per eye, the place is drawn again at a quarter of the eye's size (cheap: 1/16 of the pixels),
 * halved with a linear blit (a true 2x2 average), then blurred twice each way at that size.
 * The windows' shader reads the result at the same screen position (see panel.frag).
 */
class Frost(private val lib: ShaderLib) {
    private class Eye(val w: Int, val h: Int) {
        val scene = Fbo(maxOf(1, w / 4), maxOf(1, h / 4), 0, withDepth = true)
        val a = Fbo(maxOf(1, w / 8), maxOf(1, h / 8), 0, withDepth = false)
        val b = Fbo(maxOf(1, w / 8), maxOf(1, h / 8), 0, withDepth = false)
        fun release() { scene.release(); a.release(); b.release() }
    }

    private val eyes = arrayOfNulls<Eye>(2)
    private val blur = lib.program("frost_blur", listOf("frost.vert"), listOf("frost_blur.frag"))
    private val tri = Mesh.fullscreen()

    /** Starts drawing the place for eye [e] (eye picture [w] x [h]): call [end] after it. */
    fun begin(e: Int, w: Int, h: Int) {
        val cur = eyes[e]
        val eye = if (cur != null && cur.w == w && cur.h == h) cur else {
            cur?.release()
            Eye(w, h).also { eyes[e] = it }
        }
        eye.scene.bind()
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
    }

    /** Blurs what was drawn since [begin]; returns the texture the windows read. */
    fun end(e: Int): Int {
        val eye = eyes[e] ?: return 0
        eye.scene.finish()
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, eye.scene.resolvedId())
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, eye.a.resolvedId())
        GLES30.glBlitFramebuffer(0, 0, eye.scene.width, eye.scene.height, 0, 0, eye.a.width, eye.a.height,
            GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_LINEAR)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        blur.use()
        blur.i1("uTex", 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        val sx = 1f / eye.a.width; val sy = 1f / eye.a.height
        repeat(PASSES) {
            pass(eye.a.texture, eye.b, sx, 0f)
            pass(eye.b.texture, eye.a, 0f, sy)
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        return eye.a.texture
    }

    private fun pass(src: Int, dst: Fbo, x: Float, y: Float) {
        dst.bind()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, src)
        blur.f2("uStep", x, y)
        tri.draw()
    }

    fun release() {
        for (i in eyes.indices) { eyes[i]?.release(); eyes[i] = null }
        blur.release(); tri.release()
    }

    companion object {
        /** Blur passes each way: two give a soft blur like the approved look (CSS blur 40px). */
        const val PASSES = 2
    }
}
