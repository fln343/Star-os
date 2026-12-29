package com.staros.vr.vr

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Star OS's own hand: a smooth grey hand shaped like a real one (made by tools/gen_hand_mesh.py, our own work), bent
 * to your tracked hand every frame. The shape never changes on the phone: 20 bones (the palm, its four long bones,
 * three per finger) follow the 21 tracked points, and each vertex moves with the bones nearest it (on the GPU, see
 * hand.vert). A finger bends at its joints like yours; the palm stretches to where your knuckles are.
 *
 * [vertices]: [STRIDE] floats each = position (3), normal (3), crease shade (1), fade (1), bones (3), weights (3).
 * The template is a right hand; [mirrored] makes the left one.
 */
class HandModel private constructor(val vertices: FloatArray, val indices: ShortArray, private val rest: FloatArray) {
    val vertexCount get() = vertices.size / STRIDE
    private val restFrames = FloatArray(BONES * FRAME).also { frames(rest, it) }
    private val now = FloatArray(BONES * FRAME)
    private val pts = FloatArray(COUNT * 3)

    /** The rest points (metres), the hand the shape was made around. */
    fun restPoint(i: Int) = Vec3(rest[i * 3], rest[i * 3 + 1], rest[i * 3 + 2])

    /** The rest points as x, y, z in a row (for the shader's joint pivots). Do not change. */
    val restFlat: FloatArray get() = rest

    /** The left hand: this one seen in a mirror (across x), its triangles turned so they still face outward. */
    fun mirrored(): HandModel {
        val v = vertices.copyOf()
        for (i in 0 until vertexCount) { v[i * STRIDE] = -v[i * STRIDE]; v[i * STRIDE + 3] = -v[i * STRIDE + 3] }
        val idx = indices.copyOf()
        var t = 0
        while (t + 2 < idx.size) { val a = idx[t + 1]; idx[t + 1] = idx[t + 2]; idx[t + 2] = a; t += 3 }
        val r = rest.copyOf()
        for (i in 0 until COUNT) r[i * 3] = -r[i * 3]
        return HandModel(v, idx, r)
    }

    /**
     * The bones' matrices (column-major 4x4 each, [BONES] of them, into [out]) that carry this shape onto the tracked
     * [points] (metres, MediaPipe order), moved by [shift] (null = not moved). Allocates nothing: GL thread, per frame.
     */
    fun bones(points: Array<Vec3>, shift: Vec3?, out: FloatArray, touchWeight: Float = 0f) {
        for (i in 0 until COUNT) { pts[i * 3] = points[i].x; pts[i * 3 + 1] = points[i].y; pts[i * 3 + 2] = points[i].z }
        fitLengths()
        if (touchWeight > 0f) {
            // Preserve the point used by direct touch. Translate the entire fitted
            // shape a bounded distance, never stretching a single bone to reach it.
            val dx = observed[24]-pts[24]; val dy = observed[25]-pts[25]; val dz = observed[26]-pts[26]
            val k = minOf(1f, .022f/maxOf(1e-6f,sqrt(dx*dx+dy*dy+dz*dz))) * touchWeight.coerceIn(0f,1f)
            for (i in 0 until COUNT) { pts[i*3] += dx*k; pts[i*3+1] += dy*k; pts[i*3+2] += dz*k }
        }
        frames(pts, now)
        val sx = shift?.x ?: 0f; val sy = shift?.y ?: 0f; val sz = shift?.z ?: 0f
        for (b in 0 until BONES) {
            val f0 = b * FRAME; val o = b * 16
            // Along the bone it stretches to the tracked length (within reason); across it keeps its shape.
            val s = if (b == 0) thickness else (now[f0 + 12] / restFrames[f0 + 12]).let { if (it.isNaN()) 1f else it.coerceIn(0.5f, 2f) }
            // A = x1 x0ᵀ + s y1 y0ᵀ + n1 n0ᵀ  (now's axes times rest's axes, transposed).
            for (c in 0 until 3) for (r in 0 until 3) {
                out[o + c * 4 + r] = thickness * now[f0 + r] * restFrames[f0 + c] +
                    s * now[f0 + 3 + r] * restFrames[f0 + 3 + c] +
                    thickness * now[f0 + 6 + r] * restFrames[f0 + 6 + c]
            }
            out[o + 3] = 0f; out[o + 7] = 0f; out[o + 11] = 0f; out[o + 15] = 1f
            // Translation: the rest origin lands on the tracked one.
            val ox = restFrames[f0 + 9]; val oy = restFrames[f0 + 10]; val oz = restFrames[f0 + 11]
            out[o + 12] = now[f0 + 9] + sx - (out[o] * ox + out[o + 4] * oy + out[o + 8] * oz)
            out[o + 13] = now[f0 + 10] + sy - (out[o + 1] * ox + out[o + 5] * oy + out[o + 9] * oz)
            out[o + 14] = now[f0 + 11] + sz - (out[o + 2] * ox + out[o + 6] * oy + out[o + 10] * oz)
        }
    }

    private var thickness = 1f
    private var thumbReach = THUMB_FAR
    private val observed = FloatArray(COUNT * 3)
    private val projected = FloatArray(COUNT * 3)
    private val axis = Vec3()
    private val forward = Vec3()
    private val curl = Vec3()
    private val direction = Vec3()
    private var bendSum = 0f
    private var previousBend = 0f
    private val lastBend = FloatArray(COUNT)
    private val lastSide = FloatArray(COUNT)
    private val nextBend = FloatArray(COUNT)
    private val nextSide = FloatArray(COUNT)
    private val thumbLocal = FloatArray(9)
    private val nextThumb = FloatArray(9)
    private val thumbAxis = Vec3()
    private val surface = PalmSurface()
    private val neutral = Array(COUNT) { restPoint(it) }
    private var lastDrawNs = 0L
    private var stepSeconds = 0f

    // Only the live mesh uses history. It belongs to this hand, never a draw
    // slot, and is independent of the tutorial rendered in the same frame.
    // Limit implausible jumps in local joint angles, not palm motion or input.
    fun drawBones(points: Array<Vec3>, out: FloatArray, touchWeight: Float, nowNs: Long) {
        val dt = nowNs - lastDrawNs
        stepSeconds = if (lastDrawNs != 0L && dt in 1L..100_000_000L) dt * 1e-9f else 0f
        if (stepSeconds == 0f) surface.reset()
        if (!surface.defined(points)) {
            val w = points[0]
            if (surface.restore(w, out)) {
                lastDrawNs = nowNs
                stepSeconds = 0f
                return
            }
            // First drawing with no usable axes. Do not start history from
            // an arbitrary orientation, or propagate invalid values.
            val shift = if (w.x.isFinite() && w.y.isFinite() && w.z.isFinite()) w else null
            bones(neutral, shift, out)
            lastDrawNs = 0L
            return
        }
        bones(points, null, out, touchWeight)
        surface.save(out)
        for (f in 0..4) for (d in 0..2) behind[f*3+d] = pts[(f*4+4)*3+d]-observed[(f*4+4)*3+d]
        nextThumb.copyInto(thumbLocal)
        nextBend.copyInto(lastBend)
        nextSide.copyInto(lastSide)
        lastDrawNs = nowNs
        stepSeconds = 0f
    }

    private fun ramp(t: Float): Float {
        val k = t.coerceIn(0f, 1f)
        return k*k*(3f-2f*k)
    }

    // Ordinary movement passes unchanged. Only the part beyond [free] is eased,
    // so a joint that was held while doubtful returns without a snap.
    private fun ease(change: Float, free: Float): Float {
        val over = kotlin.math.abs(change) - free
        if (over <= 0f) return change
        val k = 1f - kotlin.math.exp(-stepSeconds / .040f)
        return if (change > 0f) free + over*k else -(free + over*k)
    }

    private fun confidence(measured: Float, expected: Float): Float {
        val ratio = measured / expected
        return ramp((ratio - .06f) / .42f) * ramp((2.65f - ratio) / 1.05f)
    }

    // The measured hand is immutable. Fit the render skeleton in palm coordinates,
    // so a short or overlong segment never separates two joint origins. All scratch
    // is reused and a renderer can evaluate a demo and the live hand independently.
    private fun resetAxes(inward: Float) {
        bendSum = 0f; previousBend = 0f
        axis.x = now[0]; axis.y = now[1]; axis.z = now[2]
        forward.x = now[3]; forward.y = now[4]; forward.z = now[5]
        curl.x = now[6]*inward; curl.y = now[7]*inward; curl.z = now[8]*inward
    }

    private fun fitLengths() {
        pts.copyInto(observed)
        palmFrame(pts, now)
        val ratio = now[12] / restFrames[12]
        val size = ratio.coerceIn(.81f,1.10f)
        val width = distance(5,17,pts)/distance(5,17,rest)
        thickness = (size*.75f + width.coerceIn(.80f,1.08f)*.25f).coerceIn(.82f,1.07f)
        // Rotate the rest shape into the measured palm frame once. This is also
        // the fallback when an individual knuckle is hidden or out of bounds.
        for (j in 1 until COUNT) {
            val o = 3*j
            val x = rest[o]*restFrames[0]+rest[o+1]*restFrames[1]+rest[o+2]*restFrames[2]
            val y = rest[o]*restFrames[3]+rest[o+1]*restFrames[4]+rest[o+2]*restFrames[5]
            val z = rest[o]*restFrames[6]+rest[o+1]*restFrames[7]+rest[o+2]*restFrames[8]
            for (d in 0..2) projected[o+d] = pts[d]+size*(x*now[d]+y*now[d+3]+z*now[d+6])
        }
        val inward = if (restFrames[8] < 0f) 1f else -1f
        for (base in FIT_ORDER) {
            val root = 3*base
            var norm2 = 0f
            for (d in root..root+2) {
                val diff = pts[d]-projected[d]
                norm2 += diff*diff
            }
            val thumb = base == 1
            val limit = if (thumb) THUMB_ROOT else if (base == 17) .008f else .006f
            val allow = minOf(1f, limit/sqrt(norm2+1e-12f))
            for (d in root..root+2) pts[d] = projected[d]+(pts[d]-projected[d])*allow
            resetAxes(inward)
            var tipTrust = 1f
            for (s in 0..2) {
                val j = base+s
                val a = 3*j
                val b = a+3
                val expected = distance(j,j+1,rest)*size
                val measured = distance(j,j+1,observed)
                // A joint hidden in a pinch can approach zero length or jump
                // past its neighbour. Do not suddenly swap it for a straight bone.
                val trust = confidence(measured, expected)
                tipTrust = minOf(tipTrust, trust)
                val length = expected + (measured-expected).coerceIn(-.12f*expected,.12f*expected)*.6f*trust
                val inv = 1f / maxOf(1e-6f, measured)
                direction.x = (observed[b]-observed[a])*inv
                direction.y = (observed[b+1]-observed[a+1])*inv
                direction.z = (observed[b+2]-observed[a+2])*inv
                if (thumb) fitThumb(s, trust) else fitFinger(base, s, trust)
                pts[b] = pts[a]+direction.x*length
                pts[b+1] = pts[a+1]+direction.y*length
                pts[b+2] = pts[a+2]+direction.z*length
            }
            easeCarry(base)
            if (tipTrust > 0f) {
                alignTip(base, size, inward, tipTrust)
                if (thumb) separatePads(size, inward, tipTrust)
            }
        }
    }

    private val carry = FloatArray(15)
    private val behind = FloatArray(15)

    private fun easeCarry(base: Int) {
        val c = (base-1)/4*3
        val x = behind[c]; val y = behind[c+1]; val z = behind[c+2]
        val far = sqrt(x*x+y*y+z*z)
        val keep = if (stepSeconds == 0f || far < .012f) 0f else kotlin.math.exp(-stepSeconds/CATCH_S)
        carry[c] = x*keep; carry[c+1] = y*keep; carry[c+2] = z*keep
    }

    // Distribute the remaining tip error over the whole chain. Reapply the
    // hinge limits each time, and abandon implausible targets at occlusion.
    private fun alignTip(base: Int, size: Float, inward: Float, tipTrust: Float) {
        val end = (base + 3)*3
        repeat(2) { pass ->
            // A tip that stayed behind while its finger was doubtful comes back over
            // a twentieth of a second, not in one frame.
            val c = (base-1)/4*3
            val dx = observed[end]+carry[c]-pts[end]
            val dy = observed[end+1]+carry[c+1]-pts[end+1]
            val dz = observed[end+2]+carry[c+2]-pts[end+2]
            val error = sqrt(dx*dx+dy*dy+dz*dz)
            // A thumb far off for good is reached for after a twentieth of a second.
            // One picture of it folded back on itself is not.
            if (base == 1 && pass == 0) thumbReach = if (stepSeconds == 0f) (if (error > .035f) THUMB_FAR else FINGER_FAR/2)
                else (thumbReach + (if (error > .035f) .45f else -.45f)*stepSeconds).coerceIn(FINGER_FAR/2,THUMB_FAR)
            val giveUp = if (base == 1) maxOf(thumbReach,FINGER_FAR) else FINGER_FAR
            if (error < .0002f || error >= giveUp) return
            // A distant tip on a distorted digit must not pull all three
            // joints out of a stable pose in one frame.
            val weight = if (stepSeconds > 0f && error > .012f)
                tipTrust * (1f - (1f-tipTrust*tipTrust)*ramp((error-.012f)/.012f))
                else tipTrust
            val k = weight*minOf(1f,(giveUp-error)/.020f)
            val span = distance(base,base+1,rest)+distance(base+1,base+2,rest)+distance(base+2,base+3,rest)
            resetAxes(inward)
            var ox = pts[base*3]; var oy = pts[base*3+1]; var oz = pts[base*3+2]
            for (s in 0..2) {
                val j = base+s
                val a = j*3
                val b = a+3
                val restLen = distance(j,j+1,rest)
                val t = k*restLen/span
                direction.x = pts[b]-ox+t*dx
                direction.y = pts[b+1]-oy+t*dy
                direction.z = pts[b+2]-oz+t*dz
                ox = pts[b]; oy = pts[b+1]; oz = pts[b+2]
                val l = direction.length()
                if (l < .001f) direction.set(forward) else {
                    direction.x /= l; direction.y /= l; direction.z /= l
                }
                if (base == 1) fitThumb(s, 1f) else fitFinger(base, s, 1f)
                val length = l.coerceIn(.77f*size*restLen,(if (base == 1) THUMB_LONG else 1.17f)*size*restLen)
                pts[b] = pts[a]+direction.x*length
                pts[b+1] = pts[a+1]+direction.y*length
                pts[b+2] = pts[a+2]+direction.z*length
            }
        }
    }

    // The mesh extends beyond the landmark by the radius of the finger pad.
    // In a pinch keep the index fixed and fit the thumb to the contacting
    // surfaces. Use the preceding joints for a stable axis at zero gap.
    private fun separatePads(size: Float, inward: Float, trust: Float) {
        val gap = distance(4, 8, pts)
        val target = .014f * thickness
        if (gap >= target) return
        val x = pts[9]-pts[21]; val y = pts[10]-pts[22]; val z = pts[11]-pts[23]
        val span = sqrt(x*x+y*y+z*z)
        val k = (target-gap) / maxOf(.018f,span)
        // 'observed' is a private copy used solely by the mesh fitting pass.
        observed[12] = pts[12]+x*k
        observed[13] = pts[13]+y*k
        observed[14] = pts[14]+z*k
        alignTip(1, size, inward, trust)
    }

    // Opposable thumb. Allow the metacarpal to rotate across the palm without
    // imposing the hinge axis of the four long fingers.
    private fun fitThumb(s: Int, trust: Float) {
        val o = 3*s
        if (stepSeconds > 0f) {
            val u = thumbLocal[o]; val v = thumbLocal[o+1]; val w = thumbLocal[o+2]
            thumbAxis.x = now[0]*u+now[3]*v+now[6]*w
            thumbAxis.y = now[1]*u+now[4]*v+now[7]*w
            thumbAxis.z = now[2]*u+now[5]*v+now[8]*w
        } else if (s == 0) {
            val inv = 1f / maxOf(1e-6f, distance(1,2,projected))
            thumbAxis.x = (projected[6]-projected[3])*inv
            thumbAxis.y = (projected[7]-projected[4])*inv
            thumbAxis.z = (projected[8]-projected[5])*inv
        } else thumbAxis.set(forward)
        // Reject an inverted segment before blending, so opposite vectors
        // can never cancel and flip the mesh through the middle of a pinch.
        val cosineToLast = direction.dot(thumbAxis).coerceIn(-1f,1f)
        var blend = trust * ramp((cosineToLast + 1f)/.30f)
        if (stepSeconds > 0f) {
            val chord = sqrt(2f*(1f-cosineToLast))
            blend = minOf(blend, stepSeconds*17f/maxOf(.001f,chord))
        }
        if (blend < 1f) {
            direction.x = thumbAxis.x + blend*(direction.x-thumbAxis.x)
            direction.y = thumbAxis.y + blend*(direction.y-thumbAxis.y)
            direction.z = thumbAxis.z + blend*(direction.z-thumbAxis.z)
            val inv = 1f / maxOf(.001f,direction.length())
            direction.x *= inv; direction.y *= inv; direction.z *= inv
        }
        val cosine = direction.dot(forward)
        val minCos = when (s) { 0 -> -.38f; 1 -> .10f; else -> -.07f }
        if (cosine < minCos) {
            direction.x -= forward.x*cosine
            direction.y -= forward.y*cosine
            direction.z -= forward.z*cosine
            val len = direction.length()
            if (len < .001f) direction.set(forward) else {
                val k = sqrt(1f-minCos*minCos)/len
                direction.x = forward.x*minCos + k*direction.x
                direction.y = forward.y*minCos + k*direction.y
                direction.z = forward.z*minCos + k*direction.z
            }
        }
        for (k in 0..2) {
            val i = 3*k
            nextThumb[o+k] = direction.x*now[i]+direction.y*now[i+1]+direction.z*now[i+2]
        }
        forward.set(direction)
    }

    // Carry the flexion plane along the finger. Most side-to-side movement
    // happens at the knuckle. Later joints are chiefly hinges.
    private fun fitFinger(base: Int, s: Int, trust: Float) {
        val j = base + s
        val along = direction.dot(forward)
        val inside = direction.dot(curl)
        // A nearly sideways measurement has no usable hinge angle. Infer
        // a hidden joint from its neighbours on the first frame, otherwise
        // retain the last rendered flexion relative to this moving palm.
        val angleTrust = trust * ramp((along*along + inside*inside) / .35f)
        var fallback = 0f
        if (stepSeconds > 0f) fallback = lastBend[j]
        else if (angleTrust < 1f) {
            if (s == 2) fallback = previousBend * .65f
            else {
                val a = (j+1)*3
                val x = observed[a+3]-observed[a]
                val y = observed[a+4]-observed[a+1]
                val z = observed[a+5]-observed[a+2]
                val len = sqrt(x*x+y*y+z*z)
                if (len > .001f) {
                    val f = (x*forward.x+y*forward.y+z*forward.z)/len
                    val n = (x*curl.x+y*curl.y+z*curl.z)/len
                    val folded = kotlin.math.atan2(n,f).let { if (it < -2.4f) 3.14f else it }
                    fallback = folded * (if (s == 0) .48f else .62f) * confidence(len,distance(j+1,j+2,rest)*thickness)
                }
            }
        }
        var bend = fallback + angleTrust*(hingeBend(s,inside,along)-fallback)
        var side = direction.dot(axis)
        val oldSide = if (stepSeconds > 0f) lastSide[j] else 0f
        side = oldSide + trust*(side-oldSide)
        if (stepSeconds > 0f) {
            val turn = stepSeconds * 14f
            val spread = stepSeconds * 7f
            bend = lastBend[j] + ease(bend-lastBend[j], stepSeconds*7f).coerceIn(-turn, turn)
            side = oldSide + ease(side-oldSide, stepSeconds*4f).coerceIn(-spread, spread)
        }
        // The fingertip cannot fold through the palm or hook sharply while
        // the middle joint is straight. Keep lateral freedom at the knuckle.
        val upper = if (s == 2) minOf(MAX_BEND[s], 4.42f-bendSum, .62f + maxOf(0f,previousBend)) else MAX_BEND[s]
        bend = bend.coerceIn(MIN_BEND[s], upper)
        previousBend = bend
        bendSum += bend
        val lateral = if (s == 0) .49f - .12f*ramp(bend/1.50f) else .18f
        side = side.coerceIn(-lateral,lateral)
        nextSide[j] = side
        nextBend[j] = bend
        val ahead = sqrt(1f-side*side)
        val c = kotlin.math.cos(bend)
        val t = kotlin.math.sin(bend)
        val x = forward.x*c+curl.x*t
        val y = forward.y*c+curl.y*t
        val z = forward.z*c+curl.z*t
        curl.x = curl.x*c-forward.x*t
        curl.y = curl.y*c-forward.y*t
        curl.z = curl.z*c-forward.z*t
        direction.x = axis.x*side+x*ahead
        direction.y = axis.y*side+y*ahead
        direction.z = axis.z*side+z*ahead
        axis.x = axis.x*ahead-x*side
        axis.y = axis.y*ahead-y*side
        axis.z = axis.z*ahead-z*side
        forward.set(direction)
    }

    private fun distance(a: Int, b: Int, p: FloatArray): Float {
        val x = p[3*a] - p[3*b]
        val y = p[3*a+1] - p[3*b+1]
        val z = p[3*a+2] - p[3*b+2]
        return sqrt(x*x + y*y + z*z)
    }

    /** World-space finger pads and palm centre for the material's soft contact shading. */
    fun contactCentres(bones: FloatArray, out: FloatArray) {
        for (j in 0..5) {
            val o = if (j == 5) 0 else (7 + j*3)*16
            val k = (j+1)*12
            val x = if (j == 5) 0f else rest[k]
            val y = if (j == 5) .057f else rest[k+1]
            val z = if (j == 5) -.003f else rest[k+2]
            for (d in 0..2) out[3*j+d] = bones[o+d]*x+bones[o+d+4]*y+bones[o+d+8]*z+bones[o+d+12]
        }
    }

    /** Where vertex [i] goes with [bones] (as the GPU does it): for tests and for checks on the phone. */
    fun skinned(i: Int, bones: FloatArray, out: Vec3): Vec3 {
        val v = i * STRIDE
        val x = vertices[v]; val y = vertices[v + 1]; val z = vertices[v + 2]
        var ax = 0f; var ay = 0f; var az = 0f
        for (k in 0 until 3) {
            val b = vertices[v + 8 + k].toInt(); val w = vertices[v + 11 + k]
            val o = b * 16
            ax += w * (bones[o] * x + bones[o + 4] * y + bones[o + 8] * z + bones[o + 12])
            ay += w * (bones[o + 1] * x + bones[o + 5] * y + bones[o + 9] * z + bones[o + 13])
            az += w * (bones[o + 2] * x + bones[o + 6] * y + bones[o + 10] * z + bones[o + 14])
        }
        // Same local radius correction as hand.vert, for CPU validation.
        val first = vertices[v+8].toInt()
        val second = vertices[v+9].toInt()
        val child = maxOf(first, second)
        val joint = (child-5)%3
        if (child >= 6 && joint > 0 && kotlin.math.abs(first-second) == 1 && vertices[v+12] > .02f) {
            val t = 3*(1+((child-5)/3)*4+joint)
            val dx = x-rest[t]; val dy = y-rest[t+1]; val dz = z-rest[t+2]
            var bx = 0f; var by = 0f; var bz = 0f; var target = 0f
            for (k in 0..2) {
                val o = 16*vertices[v+8+k].toInt()
                val w = vertices[v+11+k]
                val rx = bones[o]*dx+bones[o+4]*dy+bones[o+8]*dz
                val ry = bones[o+1]*dx+bones[o+5]*dy+bones[o+9]*dz
                val rz = bones[o+2]*dx+bones[o+6]*dy+bones[o+10]*dz
                bx += w*rx; by += w*ry; bz += w*rz
                target += w*sqrt(rx*rx+ry*ry+rz*rz)
            }
            val radius = sqrt(dx*dx+dy*dy+dz*dz)
            val loss = (target/maxOf(.001f,sqrt(bx*bx+by*by+bz*bz))-1f).coerceIn(0f,.63f)
            val support = 1f-ramp((radius-.010f)/.010f)
            val dorsal = ramp((dz+.006f)/.012f)
            val gain = loss*(.55f+.42f*dorsal)*support*ramp((vertices[v+12]-.02f)/.27f)
            ax += bx*gain; ay += by*gain; az += bz*gain
        }
        out.x = ax; out.y = ay; out.z = az
        return out
    }

    companion object {
        // A severely foreshortened phalanx can flip either side of atan2's
        // branch cut. Blend toward the folded limit, without a one-frame
        // extension as the noisy measurement crosses the old hard threshold.
        internal fun hingeBend(joint: Int, inside: Float, along: Float): Float {
            val angle = kotlin.math.atan2(inside, along).coerceIn(MIN_BEND[joint], MAX_BEND[joint])
            val t = ((-along / maxOf(.001f, sqrt(along*along+inside*inside)) - .62f) / .18f).coerceIn(0f, 1f)
            val blend = t*t*(3f-2f*t)
            return angle + (MAX_BEND[joint]-angle)*blend
        }

        // The camera's thumb runs a fifth longer than this one and roots further out.
        // Measured on real hands: held closer than this it stayed behind the real thumb.
        private const val CATCH_S = .07f
        private const val THUMB_FAR = .09f
        private const val FINGER_FAR = .045f
        private const val THUMB_ROOT = .03f
        private const val THUMB_LONG = 1.3f
        private val MIN_BEND = floatArrayOf(-.6f, -.24f, -.32f)
        private val MAX_BEND = floatArrayOf(1.82f, 1.96f, 1.45f)
        private val FIT_ORDER = intArrayOf(9, 5, 13, 17, 1)
        const val STRIDE = 14
        const val BONES = 20
        const val COUNT = 21
        /** Per bone: its axes x, along, n (3 each), its origin (3), its length (1). */
        private const val FRAME = 13

        /**
         * The bones as (from point, to point, parent bone): the palm and forearm (its frame), the palm's long bones to
         * the index, middle, ring and little knuckles, then three per finger, thumb to little finger.
         */
        val SEGS = intArrayOf(
            0, 9, -1, 0, 5, 0, 0, 9, 0, 0, 13, 0, 0, 17, 0,
            1, 2, 0, 2, 3, 5, 3, 4, 6,
            5, 6, 1, 6, 7, 8, 7, 8, 9,
            9, 10, 2, 10, 11, 11, 11, 12, 12,
            13, 14, 3, 14, 15, 14, 15, 16, 15,
            17, 18, 4, 18, 19, 17, 19, 20, 18,
        )

        /** Reads the shape file (assets/handmesh/hand.bin): the right hand. */
        fun load(bytes: ByteArray): HandModel {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(bytes.size > 12 && b.get(0) == 'S'.code.toByte() && b.get(1) == 'H'.code.toByte() &&
                b.get(2) == 'M'.code.toByte() && b.get(3) == '1'.code.toByte()) { "not a hand shape" }
            b.position(4)
            val nv = b.int; val ni = b.int
            require(nv in 1..32767 && ni > 0 && ni % 3 == 0 && bytes.size == 12 + COUNT * 12 + nv * STRIDE * 4 + ni * 2) { "hand shape size" }
            val rest = FloatArray(COUNT * 3) { b.float }
            val v = FloatArray(nv * STRIDE) { b.float }
            val idx = ShortArray(ni) { b.short }
            for (k in idx) require((k.toInt() and 0xFFFF) < nv) { "hand shape index" }
            for (i in 0 until nv) for (k in 0 until 3) require(v[i * STRIDE + 8 + k].toInt() in 0 until BONES) { "hand shape bone" }
            return HandModel(v, idx, rest)
        }

        /** Each bone's frame from 21 points ([p]: x, y, z per point) into [out] ([FRAME] floats per bone). */
        internal fun frames(p: FloatArray, out: FloatArray) {
            palmFrame(p, out)
            boneFrames(p,out)
        }

        private fun palmFrame(p: FloatArray, out: FloatArray) {
            // The palm: along from the wrist to the middle knuckle, its normal from the index and little knuckles.
            var yx = p[27] - p[0]; var yy = p[28] - p[1]; var yz = p[29] - p[2]
            val len0 = sqrt(yx * yx + yy * yy + yz * yz)
            if (len0 > 1e-6f) { yx /= len0; yy /= len0; yz /= len0 } else { yx = 0f; yy = 1f; yz = 0f }
            val ax = p[15] - p[0]; val ay = p[16] - p[1]; val az = p[17] - p[2]
            val bx = p[51] - p[0]; val by = p[52] - p[1]; val bz = p[53] - p[2]
            var nx = ay * bz - az * by; var ny = az * bx - ax * bz; var nz = ax * by - ay * bx
            // x = y × n, then n = x × y (square to the palm's line).
            var xx = yy * nz - yz * ny; var xy = yz * nx - yx * nz; var xz = yx * ny - yy * nx
            var xl = sqrt(xx * xx + xy * xy + xz * xz)
            if (xl < 1e-9f) {
                // No palm to speak of (all points together): any square frame round the line.
                val px = if (kotlin.math.abs(yx) < 0.9f) 1f else 0f; val py = 1f - px
                xx = py * yz - 0f * yy; xy = 0f * yx - px * yz; xz = px * yy - py * yx
                xl = sqrt(xx * xx + xy * xy + xz * xz)
            }
            xx /= xl; xy /= xl; xz /= xl
            nx = xy * yz - xz * yy; ny = xz * yx - xx * yz; nz = xx * yy - xy * yx
            out[0] = xx; out[1] = xy; out[2] = xz
            out[3] = yx; out[4] = yy; out[5] = yz
            out[6] = nx; out[7] = ny; out[8] = nz
            out[9] = p[0]; out[10] = p[1]; out[11] = p[2]
            out[12] = maxOf(len0, 1e-4f)
        }

        private fun boneFrames(p: FloatArray, out: FloatArray) {
            for (bone in 1 until BONES) {
                val from = SEGS[bone * 3]; val to = SEGS[bone * 3 + 1]; val par = SEGS[bone * 3 + 2]
                val f = bone * FRAME; val pf = par * FRAME
                var dx = p[to * 3] - p[from * 3]; var dy = p[to * 3 + 1] - p[from * 3 + 1]; var dz = p[to * 3 + 2] - p[from * 3 + 2]
                val len = sqrt(dx * dx + dy * dy + dz * dz)
                // The parent's frame turned the least way that points it along this bone.
                val px = out[pf + 3]; val py = out[pf + 4]; val pz = out[pf + 5]
                if (len < 1e-6f) { dx = px; dy = py; dz = pz } else { dx /= len; dy /= len; dz /= len }
                val c = px * dx + py * dy + pz * dz
                val vx = py * dz - pz * dy; val vy = pz * dx - px * dz; val vz = px * dy - py * dx
                for (axis in 0 until 3) {
                    val wx = out[pf + axis * 3]; val wy = out[pf + axis * 3 + 1]; val wz = out[pf + axis * 3 + 2]
                    var rx: Float; var ry: Float; var rz: Float
                    if (c > -0.9999f) {
                        // w + v×w + v×(v×w) / (1 + c)
                        val cx = vy * wz - vz * wy; val cy = vz * wx - vx * wz; val cz = vx * wy - vy * wx
                        val ccx = vy * cz - vz * cy; val ccy = vz * cx - vx * cz; val ccz = vx * cy - vy * cx
                        val k = 1f / (1f + c)
                        rx = wx + cx + ccx * k; ry = wy + cy + ccy * k; rz = wz + cz + ccz * k
                    } else {
                        // Pointing straight back: half a turn about the parent's x axis.
                        val qx = out[pf]; val qy = out[pf + 1]; val qz = out[pf + 2]
                        val d = 2f * (qx * wx + qy * wy + qz * wz)
                        rx = d * qx - wx; ry = d * qy - wy; rz = d * qz - wz
                    }
                    out[f + axis * 3] = rx; out[f + axis * 3 + 1] = ry; out[f + axis * 3 + 2] = rz
                }
                out[f + 9] = p[from * 3]; out[f + 10] = p[from * 3 + 1]; out[f + 11] = p[from * 3 + 2]
                out[f + 12] = maxOf(len, 1e-4f)
            }
        }
    }
}
