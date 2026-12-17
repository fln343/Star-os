package com.staros.vr.gl

import android.content.Context
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer

object Gl {
    private const val TAG = "StarGL"

    fun floats(a: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); position(0) }

    fun shorts(a: ShortArray): ShortBuffer =
        ByteBuffer.allocateDirect(a.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().apply { put(a); position(0) }

    fun check(what: String) {
        var e = GLES30.glGetError()
        while (e != GLES30.GL_NO_ERROR) {
            Log.w(TAG, "GL error 0x${Integer.toHexString(e)} after $what")
            e = GLES30.glGetError()
        }
    }

    fun genTexture(): Int {
        val t = IntArray(1)
        GLES30.glGenTextures(1, t, 0)
        return t[0]
    }

    fun deleteTexture(id: Int) {
        if (id != 0) GLES30.glDeleteTextures(1, intArrayOf(id), 0)
    }

    fun createOesTexture(): Int {
        val id = genTexture()
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, id)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        return id
    }

    fun createTexture2D(w: Int, h: Int, mipmaps: Boolean): Int {
        val id = genTexture()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        val levels = if (mipmaps) 1 + (31 - Integer.numberOfLeadingZeros(maxOf(w, h))) else 1
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, levels, GLES30.GL_RGBA8, w, h)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER,
            if (mipmaps) GLES30.GL_LINEAR_MIPMAP_LINEAR else GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        return id
    }
}

/** A compiled shader program with cached uniform locations. */
class Program(vs: String, fs: String, private val name: String, attribs: List<String> = emptyList()) {
    val id: Int
    private val uniforms = HashMap<String, Int>()

    init {
        val v = compile(GLES30.GL_VERTEX_SHADER, vs)
        val f = compile(GLES30.GL_FRAGMENT_SHADER, fs)
        id = GLES30.glCreateProgram()
        GLES30.glAttachShader(id, v)
        GLES30.glAttachShader(id, f)
        attribs.forEachIndexed { i, a -> GLES30.glBindAttribLocation(id, i, a) }
        GLES30.glLinkProgram(id)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(id)
            GLES30.glDeleteProgram(id)
            throw IllegalStateException("Link failed ($name): $log")
        }
        GLES30.glDeleteShader(v)
        GLES30.glDeleteShader(f)
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src)
        GLES30.glCompileShader(s)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(s)
            GLES30.glDeleteShader(s)
            throw IllegalStateException("Compile failed ($name ${if (type == GLES30.GL_VERTEX_SHADER) "vs" else "fs"}): $log")
        }
        return s
    }

    fun use() = GLES30.glUseProgram(id)

    fun loc(n: String): Int = uniforms.getOrPut(n) { GLES30.glGetUniformLocation(id, n) }

    fun mat4(n: String, m: FloatArray) = GLES30.glUniformMatrix4fv(loc(n), 1, false, m, 0)
    /** An array of [count] 4x4 matrices (column-major, one after another in [m]). */
    fun mat4v(n: String, m: FloatArray, count: Int) = GLES30.glUniformMatrix4fv(loc(n), count, false, m, 0)
    fun f1(n: String, v: Float) = GLES30.glUniform1f(loc(n), v)
    fun f2(n: String, a: Float, b: Float) = GLES30.glUniform2f(loc(n), a, b)
    fun f3(n: String, a: Float, b: Float, c: Float) = GLES30.glUniform3f(loc(n), a, b, c)
    fun f4(n: String, a: Float, b: Float, c: Float, d: Float) = GLES30.glUniform4f(loc(n), a, b, c, d)
    fun f3v(n: String, v: FloatArray, count: Int) = GLES30.glUniform3fv(loc(n), count, v, 0)
    fun i1(n: String, v: Int) = GLES30.glUniform1i(loc(n), v)

    fun release() = GLES30.glDeleteProgram(id)
}

/** Loads shader sources from assets/shaders and assembles them (version line, defines, shared code). */
class ShaderLib(private val context: Context) {
    private val cache = HashMap<String, String>()

    fun src(name: String): String = cache.getOrPut(name) {
        context.assets.open("shaders/$name").bufferedReader().use { it.readText() }
    }

    /** GLSL ES 3.00 program. [parts] are concatenated after the header. */
    fun program(name: String, vs: List<String>, fs: List<String>, defines: List<String> = emptyList()): Program {
        val head = buildString {
            append("#version 300 es\n")
            defines.forEach { append("#define ").append(it).append('\n') }
        }
        val fhead = head + "precision highp float;\nprecision highp int;\n"
        return Program(head + vs.joinToString("\n") { src(it) }, fhead + fs.joinToString("\n") { src(it) }, name)
    }

    /** GLSL ES 1.00 program that samples an external (camera / surface) texture: works on every GPU. */
    fun oesProgram(name: String, vs: String, fs: String, defines: List<String> = emptyList()): Program {
        val d = defines.joinToString("") { "#define $it\n" }
        val fh = "#extension GL_OES_EGL_image_external : require\n" + d + "precision mediump float;\n"
        return Program(d + src(vs), fh + src(fs), name, listOf("aPos", "aUv"))
    }
}

/** Interleaved float vertex buffer + optional 16-bit indices inside a VAO. */
class Mesh(vertices: FloatArray, private val stride: Int, attribs: List<Pair<Int, Int>>, indices: ShortArray? = null,
           private val mode: Int = GLES30.GL_TRIANGLES, usage: Int = GLES30.GL_STATIC_DRAW) {
    private val vao = IntArray(1)
    private val bufs = IntArray(2)
    val count: Int = indices?.size ?: (vertices.size / stride)
    private val indexed = indices != null

    init {
        GLES30.glGenVertexArrays(1, vao, 0)
        GLES30.glGenBuffers(2, bufs, 0)
        GLES30.glBindVertexArray(vao[0])
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, bufs[0])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vertices.size * 4, Gl.floats(vertices), usage)
        var off = 0
        for ((loc, size) in attribs) {
            GLES30.glEnableVertexAttribArray(loc)
            GLES30.glVertexAttribPointer(loc, size, GLES30.GL_FLOAT, false, stride * 4, off * 4)
            off += size
        }
        if (indices != null) {
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, bufs[1])
            GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, indices.size * 2, Gl.shorts(indices), GLES30.GL_STATIC_DRAW)
        }
        GLES30.glBindVertexArray(0)
    }

    /** Replaces vertex data (same size) — used by curved panels when they bend. */
    fun update(vertices: FloatArray) {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, bufs[0])
        GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, vertices.size * 4, Gl.floats(vertices))
    }

    /** Replaces the first [floats] vertex floats from a buffer the caller keeps (rewritten every frame). */
    fun update(data: java.nio.FloatBuffer, floats: Int) {
        data.position(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, bufs[0])
        GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, floats * 4, data)
    }

    fun bind() = GLES30.glBindVertexArray(vao[0])

    fun draw() {
        GLES30.glBindVertexArray(vao[0])
        if (indexed) GLES30.glDrawElements(mode, count, GLES30.GL_UNSIGNED_SHORT, 0)
        else GLES30.glDrawArrays(mode, 0, count)
    }

    fun drawInstanced(n: Int) {
        GLES30.glBindVertexArray(vao[0])
        if (indexed) GLES30.glDrawElementsInstanced(mode, count, GLES30.GL_UNSIGNED_SHORT, 0, n)
        else GLES30.glDrawArraysInstanced(mode, 0, count, n)
    }

    /** Adds a per-instance float buffer (divisor 1) to this VAO. */
    fun addInstanceData(data: FloatArray, stride: Int, attribs: List<Pair<Int, Int>>) {
        val b = IntArray(1)
        GLES30.glGenBuffers(1, b, 0)
        GLES30.glBindVertexArray(vao[0])
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, b[0])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, Gl.floats(data), GLES30.GL_STATIC_DRAW)
        var off = 0
        for ((loc, size) in attribs) {
            GLES30.glEnableVertexAttribArray(loc)
            GLES30.glVertexAttribPointer(loc, size, GLES30.GL_FLOAT, false, stride * 4, off * 4)
            GLES30.glVertexAttribDivisor(loc, 1)
            off += size
        }
        GLES30.glBindVertexArray(0)
        extra += b[0]
    }

    private val extra = ArrayList<Int>()

    fun release() {
        GLES30.glDeleteVertexArrays(1, vao, 0)
        GLES30.glDeleteBuffers(2, bufs, 0)
        if (extra.isNotEmpty()) GLES30.glDeleteBuffers(extra.size, extra.toIntArray(), 0)
    }

    companion object {
        /** Unit quad in XY (-0.5..0.5) with uv, facing +Z. */
        fun quad(): Mesh = Mesh(floatArrayOf(
            -0.5f, -0.5f, 0f, 0f, 0f,
            0.5f, -0.5f, 0f, 1f, 0f,
            0.5f, 0.5f, 0f, 1f, 1f,
            -0.5f, -0.5f, 0f, 0f, 0f,
            0.5f, 0.5f, 0f, 1f, 1f,
            -0.5f, 0.5f, 0f, 0f, 1f,
        ), 5, listOf(0 to 3, 1 to 2))

        /** Window surface split into [cols] vertical strips so it can bend smoothly. */
        fun grid(cols: Int): Mesh {
            val v = FloatArray((cols + 1) * 2 * 5)
            var k = 0
            for (i in 0..cols) for (j in 0..1) {
                val x = i.toFloat() / cols - 0.5f
                val y = j - 0.5f
                v[k++] = x; v[k++] = y; v[k++] = 0f; v[k++] = x + 0.5f; v[k++] = y + 0.5f
            }
            val idx = ShortArray(cols * 6)
            k = 0
            for (i in 0 until cols) {
                val a = (i * 2).toShort(); val b = (i * 2 + 1).toShort()
                val c = (i * 2 + 2).toShort(); val d = (i * 2 + 3).toShort()
                idx[k++] = a; idx[k++] = c; idx[k++] = d; idx[k++] = a; idx[k++] = d; idx[k++] = b
            }
            return Mesh(v, 5, listOf(0 to 3, 1 to 2), idx)
        }

        /** Triangle covering the whole viewport (no vertex data needed beyond positions). */
        fun fullscreen(): Mesh = Mesh(floatArrayOf(-1f, -1f, 3f, -1f, -1f, 3f), 2, listOf(0 to 2))

        /** Unit cube for the skybox (positions only). */
        fun cube(): Mesh {
            val p = floatArrayOf(-1f, -1f, -1f, 1f, -1f, -1f, 1f, 1f, -1f, -1f, 1f, -1f,
                -1f, -1f, 1f, 1f, -1f, 1f, 1f, 1f, 1f, -1f, 1f, 1f)
            val i = shortArrayOf(0, 1, 2, 0, 2, 3, 4, 6, 5, 4, 7, 6, 0, 3, 7, 0, 7, 4,
                1, 5, 6, 1, 6, 2, 3, 2, 6, 3, 6, 7, 0, 4, 5, 0, 5, 1)
            return Mesh(p, 3, listOf(0 to 3), i)
        }

        /** Box with normals: x,z in -0.5..0.5, y in 0..1 (towers). */
        fun towerBox(): Mesh {
            val v = ArrayList<Float>()
            fun face(nx: Float, ny: Float, nz: Float, c: List<FloatArray>) {
                for (k in intArrayOf(0, 1, 2, 0, 2, 3)) { v.addAll(c[k].toList()); v.add(nx); v.add(ny); v.add(nz) }
            }
            val a = floatArrayOf(-.5f, 0f, -.5f); val b = floatArrayOf(.5f, 0f, -.5f)
            val c = floatArrayOf(.5f, 0f, .5f); val d = floatArrayOf(-.5f, 0f, .5f)
            val e = floatArrayOf(-.5f, 1f, -.5f); val f = floatArrayOf(.5f, 1f, -.5f)
            val g = floatArrayOf(.5f, 1f, .5f); val h = floatArrayOf(-.5f, 1f, .5f)
            face(0f, 0f, 1f, listOf(d, c, g, h))
            face(0f, 0f, -1f, listOf(b, a, e, f))
            face(1f, 0f, 0f, listOf(c, b, f, g))
            face(-1f, 0f, 0f, listOf(a, d, h, e))
            face(0f, 1f, 0f, listOf(h, g, f, e))
            return Mesh(v.toFloatArray(), 6, listOf(0 to 3, 1 to 3))
        }
    }
}

/** Off-screen render target: colour texture + depth, optional MSAA resolved by blit. */
class Fbo(val width: Int, val height: Int, private val samples: Int, withDepth: Boolean = true) {
    private val fbo = IntArray(1)
    private val msFbo = IntArray(1)
    private val rbs = IntArray(2)
    val texture: Int = Gl.genTexture()

    init {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, width, height)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glGenFramebuffers(1, fbo, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texture, 0)
        GLES30.glGenRenderbuffers(2, rbs, 0)
        if (samples > 1) {
            GLES30.glGenFramebuffers(1, msFbo, 0)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, msFbo[0])
            GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, rbs[0])
            GLES30.glRenderbufferStorageMultisample(GLES30.GL_RENDERBUFFER, samples, GLES30.GL_RGBA8, width, height)
            GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_RENDERBUFFER, rbs[0])
        }
        if (withDepth) {
            GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, rbs[1])
            if (samples > 1) GLES30.glRenderbufferStorageMultisample(GLES30.GL_RENDERBUFFER, samples, GLES30.GL_DEPTH_COMPONENT24, width, height)
            else GLES30.glRenderbufferStorage(GLES30.GL_RENDERBUFFER, GLES30.GL_DEPTH_COMPONENT24, width, height)
            GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_RENDERBUFFER, rbs[1])
        }
        val st = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        if (st != GLES30.GL_FRAMEBUFFER_COMPLETE) throw IllegalStateException("FBO incomplete 0x${Integer.toHexString(st)}")
    }

    fun bind() {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, if (samples > 1) msFbo[0] else fbo[0])
        GLES30.glViewport(0, 0, width, height)
    }

    /** Ends drawing: resolves MSAA and tells the driver the depth buffer can be dropped. */
    fun finish() {
        if (samples > 1) {
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, msFbo[0])
            GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, fbo[0])
            GLES30.glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_NEAREST)
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, msFbo[0])
            GLES30.glInvalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, 2,
                intArrayOf(GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_DEPTH_ATTACHMENT), 0)
        } else {
            GLES30.glInvalidateFramebuffer(GLES30.GL_FRAMEBUFFER, 1, intArrayOf(GLES30.GL_DEPTH_ATTACHMENT), 0)
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    /** Framebuffer that holds the resolved colour (for reading pixels). */
    fun resolvedId() = fbo[0]

    fun release() {
        GLES30.glDeleteFramebuffers(1, fbo, 0)
        if (samples > 1) GLES30.glDeleteFramebuffers(1, msFbo, 0)
        GLES30.glDeleteRenderbuffers(2, rbs, 0)
        Gl.deleteTexture(texture)
    }
}
