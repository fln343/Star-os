package com.staros.vr.env

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES30
import android.opengl.GLUtils
import android.util.Log
import com.staros.vr.R
import com.staros.vr.gl.Gl
import com.staros.vr.gl.Mesh
import com.staros.vr.gl.Program
import com.staros.vr.gl.ShaderLib
import com.staros.vr.vr.Vec3
import java.util.Random
import java.util.concurrent.Executors

enum class EnvKind { PHOTO, DRAWN, CAMERA, VOID }

data class FloorStyle(
    val size: Float, val radius: Float, val base: Vec3, val reflect: Float,
    val fog: Vec3, val fogDensity: Float, val grid: Float, val gridColor: Vec3,
    val ring: Float = 0f, val opacity: Float = 1f,
)

/** One place the person can be in. */
data class EnvDef(
    val id: String,
    val nameRes: Int,
    val kind: EnvKind,
    /** assets/rooms/<photo>.jpg for PHOTO, env_<shader>.glsl for DRAWN. */
    val source: String = "",
    val floor: FloorStyle? = null,
    val towers: Boolean = false,
    val rain: Boolean = false,
    val ambience: Ambience.Kind = Ambience.Kind.NONE,
    /** Turns the photo so its nicest view is in front, radians. */
    val yaw: Float = 0f,
    /** Preview colour for the picker card. */
    val tint: Int = 0xFF222233.toInt(),
)

object Environments {
    val HOME = EnvDef("home", R.string.env_home, EnvKind.CAMERA, tint = 0xFF3A4A5A.toInt())
    val PALACE = EnvDef("palace", R.string.env_palace, EnvKind.PHOTO, "palace", tint = 0xFFC9A86A.toInt())
    val LOUNGE = EnvDef("lounge", R.string.env_lounge, EnvKind.PHOTO, "lounge", tint = 0xFF8C6A45.toInt())
    val SUITE = EnvDef("suite", R.string.env_suite, EnvKind.PHOTO, "suite", tint = 0xFF7A7464.toInt())
    val RAINFOREST = EnvDef("rainforest", R.string.env_rainforest, EnvKind.PHOTO, "rainforest", rain = true,
        ambience = Ambience.Kind.RAIN, tint = 0xFF5E6E5C.toInt())
    val FOREST = EnvDef("forest", R.string.env_forest, EnvKind.PHOTO, "forest",
        ambience = Ambience.Kind.STREAM, tint = 0xFF4E7A3A.toInt())
    val NIGHT_CITY = EnvDef("nightcity", R.string.env_nightcity, EnvKind.PHOTO, "nightcity", tint = 0xFF2E2A5A.toInt())
    val SPACE = EnvDef("space", R.string.env_space, EnvKind.DRAWN, "space",
        floor = FloorStyle(8f, 3.6f, Vec3(0.02f, 0.03f, 0.06f), 0.25f, Vec3(), 0f, 0.55f, Vec3(0.3f, 0.6f, 1f), ring = 0.8f, opacity = 0.9f),
        tint = 0xFF1C1440.toInt())
    val SUNSET = EnvDef("sunset", R.string.env_sunset, EnvKind.DRAWN, "sunset",
        floor = FloorStyle(1200f, 560f, Vec3(0.09f, 0.055f, 0.07f), 0.75f, Vec3(0.80f, 0.55f, 0.48f), 0.0025f, 0f, Vec3()),
        ambience = Ambience.Kind.WIND, tint = 0xFFE08A5A.toInt())
    val FUTURE_CITY = EnvDef("futurecity", R.string.env_futurecity, EnvKind.DRAWN, "night",
        floor = FloorStyle(1200f, 560f, Vec3(0.008f, 0.010f, 0.018f), 0.9f, Vec3(0.05f, 0.05f, 0.11f), 0.004f, 0.25f,
            Vec3(0.12f, 0.25f, 0.5f), opacity = 0.84f),
        towers = true, tint = 0xFF101830.toInt())
    val VOID = EnvDef("void", R.string.env_void, EnvKind.VOID, "void")
    /** A cinema hall to watch in (drawn: rows of seats, a big screen ahead). */
    /** "صورتك": a photo from the phone (PhotoPlace), kept in the app's own files. */
    val MY_PHOTO = EnvDef("myphoto", R.string.env_myphoto, EnvKind.PHOTO, "file:" + PhotoPlace.FILE, tint = 0xFF2A3350.toInt())
    val CINEMA = EnvDef("cinema", R.string.env_cinema, EnvKind.DRAWN, "cinema", tint = 0xFF4A1420.toInt())

    val PICKER = listOf(HOME, MY_PHOTO, CINEMA, PALACE, LOUNGE, SUITE, RAINFOREST, FOREST, NIGHT_CITY, SPACE, SUNSET, FUTURE_CITY)
    val DEFAULT = PALACE

    fun byId(id: String?) = PICKER.firstOrNull { it.id == id } ?: DEFAULT
}

/**
 * Draws the current place. Sky/photo is baked once into a cubemap (cheap every frame on any phone);
 * floor, towers and rain are drawn live. Must be used on the GL thread.
 */
class EnvironmentRenderer(private val context: Context, private val lib: ShaderLib) {
    var current: EnvDef = Environments.VOID
        private set
    /** 0..1 fade used while switching places. */
    var fade = 1f
    private var cubemap = 0
    private var target: EnvDef? = null
    private var pendingPhoto: Bitmap? = null
    private var pendingFor: EnvDef? = null
    private var bakeFace = -1
    private var bakeCube = 0
    private var bakeSize = 0
    private var bakeProgram: Program? = null
    private var panoTex = 0
    @Volatile private var loading = false
    private val io = Executors.newSingleThreadExecutor()

    var faceSize = 1024
    var maxTexture = 4096

    private val skyProg = lib.program("skybox", listOf("skybox.vert"), listOf("skybox.frag"))
    private val floorProg = lib.program("floor", listOf("floor.vert"), listOf("floor.frag"))
    private val towerProg = lib.program("towers", listOf("towers.vert"), listOf("common.glsl", "towers.frag"))
    private val rainProg = lib.program("rain", listOf("common.glsl", "rain.vert"), listOf("rain.frag"))
    private val cube = Mesh.cube()
    private val quad = Mesh.quad()
    private val fullscreen = Mesh.fullscreen()
    private val towers = Mesh.towerBox()
    private var towerCount = 0
    private val rainQuad = Mesh(floatArrayOf(-0.5f, 0f, 0.5f, 0f, 0.5f, 1f, -0.5f, 0f, 0.5f, 1f, -0.5f, 1f), 2, listOf(0 to 2))
    var rainDrops = 2200
    // Declared before init: Kotlin initialises properties in order, and init bakes a first sky.
    private var bakingDef: EnvDef = Environments.VOID
    private val fbo = IntArray(1)

    init {
        val mx = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, mx, 0)
        maxTexture = mx[0]
        buildTowers(420)
        bakeNow(Environments.VOID)
    }

    val isBusy get() = loading || bakeFace >= 0

    /** Starts switching to [def]. Returns immediately; the new place fades in when ready. */
    fun request(def: EnvDef, force: Boolean = false) {
        if (!force && def == current && target == null) return
        target = def
        if (def.kind == EnvKind.PHOTO) {
            loading = true
            io.execute {
                val bmp = decodePhoto(def.source)
                synchronized(this) { pendingPhoto?.recycle(); pendingPhoto = bmp; pendingFor = def }
                loading = false
            }
        }
    }

    private fun decodePhoto(name: String): Bitmap? = try {
        fun open(): java.io.InputStream =
            if (name.startsWith("file:")) java.io.File(context.filesDir, name.removePrefix("file:")).inputStream()
            else context.assets.open("rooms/$name.jpg")
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        val limit = minOf(maxTexture, faceSize * 4)
        while (opts.outWidth / sample > limit) sample *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        open().use { BitmapFactory.decodeStream(it, null, o2) }
    } catch (t: Throwable) {
        Log.e("StarEnv", "photo $name", t); null
    }

    /** Call once per frame before drawing: advances fades and baking. */
    fun update(dt: Float) {
        val t = target
        if (t != null) {
            fade = (fade - dt * 2.5f).coerceAtLeast(0f)
            if (fade <= 0f && bakeFace < 0) {
                if (t.kind == EnvKind.PHOTO) {
                    val bmp: Bitmap?
                    synchronized(this) { bmp = if (pendingFor == t) pendingPhoto else null; if (bmp != null) { pendingPhoto = null; pendingFor = null } }
                    if (bmp != null) { startBake(t, bmp); bmp.recycle() }
                    else if (!loading && pendingFor != t) startBake(Environments.VOID.copy(), null)
                } else startBake(t, null)
            }
        }
        if (bakeFace >= 0) stepBake()
        if (target == null && bakeFace < 0 && fade < 1f) fade = (fade + dt * 2f).coerceAtMost(1f)
    }

    /** The place's average colour (0..1), for [EnvLight]. Neutral for the real room and the void. */
    @Volatile var average = floatArrayOf(0.5f, 0.5f, 0.5f)
        private set

    private fun averageOf(def: EnvDef, photo: Bitmap?): FloatArray {
        if (photo != null) {
            val small = Bitmap.createScaledBitmap(photo, 32, 16, true)
            val px = IntArray(32 * 16)
            small.getPixels(px, 0, 32, 0, 0, 32, 16)
            if (small !== photo) small.recycle()
            var r = 0f; var g = 0f; var b = 0f
            for (c in px) { r += (c shr 16 and 255); g += (c shr 8 and 255); b += (c and 255) }
            val n = px.size * 255f
            return floatArrayOf(r / n, g / n, b / n)
        }
        if (def.kind == EnvKind.DRAWN) {
            val t = def.tint
            return floatArrayOf((t shr 16 and 255) / 255f, (t shr 8 and 255) / 255f, (t and 255) / 255f)
        }
        return floatArrayOf(0.5f, 0.5f, 0.5f)
    }

    private fun startBake(def: EnvDef, photo: Bitmap?) {
        average = averageOf(def, photo)
        val shader = if (def.kind == EnvKind.PHOTO) "photo" else def.source.ifEmpty { "void" }
        bakeProgram?.release()
        bakeProgram = lib.program("bake_$shader", listOf("sky_bake.vert"),
            listOf("common.glsl", "env_$shader.glsl", "sky_bake.frag"))
        if (photo != null) {
            panoTex = Gl.genTexture()
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, panoTex)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, photo, 0)
        }
        bakeSize = if (def.kind == EnvKind.VOID || def.kind == EnvKind.CAMERA) 16
            else if (def.kind == EnvKind.PHOTO) minOf(faceSize * 3 / 2, (photo?.width ?: 4096) / 4) else faceSize
        bakeCube = Gl.genTexture()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, bakeCube)
        val levels = 1 + (31 - Integer.numberOfLeadingZeros(bakeSize))
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_CUBE_MAP, levels, GLES30.GL_RGBA8, bakeSize, bakeSize)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        for (p in intArrayOf(GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_TEXTURE_WRAP_R))
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, p, GLES30.GL_CLAMP_TO_EDGE)
        bakeFace = 0
        bakingDef = def
    }


    private fun bakeNow(def: EnvDef) {
        startBake(def, null)
        while (bakeFace >= 0) stepBake()
    }

    /** Bakes one cube face per call so no single frame stalls the GPU for long. */
    private fun stepBake() {
        val prog = bakeProgram ?: return
        val prevFbo = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_FRAMEBUFFER_BINDING, prevFbo, 0)
        if (fbo[0] == 0) GLES30.glGenFramebuffers(1, fbo, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0])
        val f = bakeFace
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_CUBE_MAP_POSITIVE_X + f, bakeCube, 0)
        GLES30.glViewport(0, 0, bakeSize, bakeSize)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        prog.use()
        val b = FACES[f]
        prog.f3("uFaceX", b[0], b[1], b[2])
        prog.f3("uFaceY", b[3], b[4], b[5])
        prog.f3("uFaceZ", b[6], b[7], b[8])
        prog.f1("uFaceRes", bakeSize.toFloat())
        prog.f1("uYaw", bakingDef.yaw)
        if (panoTex != 0) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, panoTex)
            prog.i1("uPano", 0)
        }
        fullscreen.draw()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, prevFbo[0])
        bakeFace++
        if (bakeFace >= 6) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, bakeCube)
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_CUBE_MAP)
            Gl.deleteTexture(cubemap)
            cubemap = bakeCube
            bakeCube = 0
            bakeFace = -1
            if (panoTex != 0) { Gl.deleteTexture(panoTex); panoTex = 0 }
            bakeProgram?.release(); bakeProgram = null
            val done = bakingDef
            current = if (target != null && done.kind == EnvKind.VOID && target!!.kind == EnvKind.PHOTO) target!! else done
            target = null
            Gl.check("bake ${done.id}")
        }
    }

    val cubemapTexture get() = cubemap

    private fun buildTowers(n: Int) {
        val rnd = Random(77)
        val data = FloatArray(n * 6)
        var k = 0
        var placed = 0
        var tries = 0
        while (placed < n && tries < n * 20) {
            tries++
            val ang = rnd.nextFloat() * Math.PI.toFloat() * 2f
            val dist = 45f + 220f * Math.pow(rnd.nextDouble(), 0.8).toFloat()
            val x = kotlin.math.cos(ang) * dist
            val z = kotlin.math.sin(ang) * dist
            val w = 10f + rnd.nextFloat() * 22f
            val d = 10f + rnd.nextFloat() * 22f
            val near = 1f - ((dist - 45f) / 220f)
            val h = 14f + Math.pow(rnd.nextDouble(), 2.2).toFloat() * (120f + 80f * (1f - near))
            data[k++] = x; data[k++] = z; data[k++] = w; data[k++] = d; data[k++] = h; data[k++] = rnd.nextFloat() * 100f
            placed++
        }
        towerCount = placed
        towers.addInstanceData(data, 6, listOf(2 to 4, 3 to 2))
    }

    /**
     * Draws the place for one eye. [viewRot] is the view matrix without translation.
     * [floorY] is the floor height (0 in 3DoF; ARCore floor in 6DoF).
     */
    /** How far the place is turned about you (radians, as window yaw): the cinema turns its screen to face you. GL thread. */
    var yaw = 0f
    private val turnedRot = FloatArray(16)

    fun draw(viewProj: FloatArray, viewRot: FloatArray, proj: FloatArray, eye: Vec3, time: Float, dim: Float, floorY: Float, flash: Float) {
        val d = dim * fade
        val def = current
        if (def.kind == EnvKind.CAMERA) return
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDepthMask(false)
        skyProg.use()
        val rot = if (yaw == 0f) viewRot else {
            System.arraycopy(viewRot, 0, turnedRot, 0, 16)
            android.opengl.Matrix.rotateM(turnedRot, 0, Math.toDegrees(yaw.toDouble()).toFloat(), 0f, 1f, 0f)
            turnedRot
        }
        skyProg.mat4("uViewRot", rot)
        skyProg.mat4("uProj", proj)
        skyProg.f1("uDim", d * (1f + flash))
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, cubemap)
        skyProg.i1("uSky", 0)
        cube.draw()
        GLES30.glDepthMask(true)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)

        if (def.towers) {
            towerProg.use()
            towerProg.mat4("uViewProj", viewProj)
            towerProg.f3("uEye", eye.x, eye.y, eye.z)
            val fog = def.floor?.fog ?: Vec3()
            towerProg.f3("uFog", fog.x, fog.y, fog.z)
            towerProg.f1("uFogDensity", def.floor?.fogDensity ?: 0f)
            towerProg.f1("uTime", time)
            towerProg.f1("uDim", d)
            towerProg.f1("uFloorY", floorY)
            // Mirror image first (seen through the glossy floor), then the real towers.
            towerProg.f1("uMirror", -1f); towerProg.f1("uFade", 0.32f)
            towers.drawInstanced(towerCount)
            GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
        }
        val fl = def.floor
        if (fl != null) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            GLES30.glDepthMask(false)
            floorProg.use()
            floorProg.mat4("uViewProj", viewProj)
            floorProg.f1("uSize", fl.size)
            floorProg.f1("uFloorY", floorY)
            floorProg.f3("uEye", eye.x, eye.y, eye.z)
            floorProg.i1("uSky", 0)
            floorProg.f3("uBase", fl.base.x, fl.base.y, fl.base.z)
            floorProg.f1("uReflect", fl.reflect)
            floorProg.f3("uFog", fl.fog.x, fl.fog.y, fl.fog.z)
            floorProg.f1("uFogDensity", fl.fogDensity)
            floorProg.f1("uGrid", fl.grid)
            floorProg.f3("uGridColor", fl.gridColor.x, fl.gridColor.y, fl.gridColor.z)
            floorProg.f1("uRadius", fl.radius)
            floorProg.f1("uRing", fl.ring)
            floorProg.f1("uOpacity", fl.opacity)
            floorProg.f1("uDim", d)
            quad.draw()
            GLES30.glDepthMask(true)
            GLES30.glDisable(GLES30.GL_BLEND)
        }
        if (def.towers) {
            towerProg.use()
            towerProg.f1("uMirror", 1f); towerProg.f1("uFade", 1f)
            towers.drawInstanced(towerCount)
        }
        if (def.rain && rainDrops > 0) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            GLES30.glDepthMask(false)
            rainProg.use()
            rainProg.mat4("uViewProj", viewProj)
            rainProg.f3("uEye", eye.x, eye.y, eye.z)
            rainProg.f1("uTime", time)
            rainProg.f1("uDim", d)
            rainQuad.drawInstanced(rainDrops)
            GLES30.glDepthMask(true)
            GLES30.glDisable(GLES30.GL_BLEND)
        }
    }

    fun release() {
        io.shutdownNow()
        Gl.deleteTexture(cubemap)
        listOf(skyProg, floorProg, towerProg, rainProg).forEach { it.release() }
        listOf(cube, quad, fullscreen, towers, rainQuad).forEach { it.release() }
        if (fbo[0] != 0) GLES30.glDeleteFramebuffers(1, fbo, 0)
    }

    companion object {
        /** Per face: X basis (multiplies u), Y basis (multiplies v), face normal. GL cubemap conventions. */
        val FACES = arrayOf(
            floatArrayOf(0f, 0f, -1f, 0f, -1f, 0f, 1f, 0f, 0f),
            floatArrayOf(0f, 0f, 1f, 0f, -1f, 0f, -1f, 0f, 0f),
            floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 1f, 0f),
            floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, -1f, 0f),
            floatArrayOf(1f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 1f),
            floatArrayOf(-1f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, -1f),
        )
    }
}
