package com.staros.vr

import com.staros.vr.gl.GlInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class GlInfoTest {
    @Test fun readsTheEsVersion() {
        assertEquals(30, GlInfo.esVersion("OpenGL ES 3.0 (OpenGL ES 3.0 SwiftShader 4.0.0.1)"))
        assertEquals(32, GlInfo.esVersion("OpenGL ES 3.2 V@0502.0 (GIT@191610ae03, Ic907de5ed0) (Date:04/19/21)"))
        assertEquals(32, GlInfo.esVersion("OpenGL ES 3.2 v1.r32p1-01eac0.efd03ad8f4c4af3a2a3d68b6a73b7e23"))
        assertEquals(31, GlInfo.esVersion("OpenGL ES 3.1"))
    }

    @Test fun unknownIsZero() {
        assertEquals(0, GlInfo.esVersion(null))
        assertEquals(0, GlInfo.esVersion(""))
        assertEquals(0, GlInfo.esVersion("WebGL 2.0"))
    }

    @Test fun shownAsText() {
        assertEquals("3.0", GlInfo.text(30))
        assertEquals("3.2", GlInfo.text(32))
    }
}
