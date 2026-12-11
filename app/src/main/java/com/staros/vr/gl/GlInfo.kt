package com.staros.vr.gl

/** What the phone's OpenGL ES can do, read from GL_VERSION ("OpenGL ES 3.2 ..."). */
object GlInfo {
    private val VERSION = Regex("""OpenGL ES (\d)\.(\d)""")

    /** 30 for ES 3.0, 32 for ES 3.2; 0 when unknown. */
    fun esVersion(glVersion: String?): Int {
        val m = VERSION.find(glVersion ?: return 0) ?: return 0
        return m.groupValues[1].toInt() * 10 + m.groupValues[2].toInt()
    }

    fun text(es: Int) = "${es / 10}.${es % 10}"

    /** SteamVR's picture code (ALVR, through wgpu) compiles ES 3.1 shaders. */
    const val STEAMVR_MIN = 31
}
