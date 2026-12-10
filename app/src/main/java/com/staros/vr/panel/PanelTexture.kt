package com.staros.vr.panel

import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.view.Surface
import com.staros.vr.gl.Gl
import com.staros.vr.gl.Mesh
import com.staros.vr.gl.Program
import java.util.concurrent.atomic.AtomicBoolean

/**
 * GL side of one window: the Surface its views draw into (via a SurfaceTexture) and a mipmapped
 * copy of the latest frame so text stays clean when the window is far or tilted. GL thread only.
 */
class PanelTexture(val width: Int, val height: Int, private val copy: Program, private val tri: Mesh, aniso: Float) {
    private val oes = Gl.createOesTexture()
    val surfaceTexture = SurfaceTexture(oes).apply { setDefaultBufferSize(width, height) }
    val surface = Surface(surfaceTexture)
    private val pending = AtomicBoolean(false)
    val texture = Gl.createTexture2D(width, height, true)
    private val fbo = IntArray(1)
    private val texMatrix = FloatArray(16)
    var hasContent = false
        private set
    var frames = 0L
        private set
    @Volatile var released = false
        private set

    init {
        surfaceTexture.setOnFrameAvailableListener { pending.set(true) }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        if (aniso > 1f) GLES30.glTexParameterf(GLES30.GL_TEXTURE_2D, GL_TEXTURE_MAX_ANISOTROPY_EXT, aniso)
        GLES30.glGenFramebuffers(1, fbo, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texture, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    /** Copies a new frame if the views drew one. Returns true when the image changed. */
    fun update(): Boolean {
        if (released || !pending.getAndSet(false)) return false
        try { surfaceTexture.updateTexImage() } catch (t: Throwable) { return false }
        surfaceTexture.getTransformMatrix(texMatrix)
        val prev = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_FRAMEBUFFER_BINDING, prev, 0)
        val vp = IntArray(4)
        GLES30.glGetIntegerv(GLES30.GL_VIEWPORT, vp, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0])
        GLES30.glViewport(0, 0, width, height)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        copy.use()
        copy.mat4("uTexMatrix", texMatrix)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oes)
        copy.i1("uTex", 0)
        tri.draw()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, prev[0])
        GLES30.glViewport(vp[0], vp[1], vp[2], vp[3])
        hasContent = true
        frames++
        return true
    }

    fun release() {
        if (released) return
        released = true
        surface.release()
        surfaceTexture.release()
        Gl.deleteTexture(oes)
        Gl.deleteTexture(texture)
        GLES30.glDeleteFramebuffers(1, fbo, 0)
    }

    companion object {
        const val GL_TEXTURE_MAX_ANISOTROPY_EXT = 0x84FE
        const val GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT = 0x84FF
    }
}
