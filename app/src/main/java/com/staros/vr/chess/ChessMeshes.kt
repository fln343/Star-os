package com.staros.vr.chess

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Our own 3D chess set, drawn from scratch: classic Staunton-style pieces turned on a lathe from
 * profiles we wrote, a knight cut from our own side outline, and a round table. Pure geometry
 * (no GL): every mesh is triangles as interleaved position (xyz) and normal (xyz).
 * Units: one board square = 1. Pieces stand on y = 0, centred on x = z = 0; the knight looks
 * towards -z.
 */
object ChessMeshes {
    const val STRIDE = 6

    /** Piece type (Piece.PAWN … Piece.KING) → its mesh. */
    fun piece(type: Int): FloatArray = when (type) {
        Piece.PAWN -> lathe(pawnProfile())
        Piece.KNIGHT -> knight()
        Piece.BISHOP -> lathe(bishopProfile())
        Piece.ROOK -> rook()
        Piece.QUEEN -> queen()
        Piece.KING -> king()
        else -> FloatArray(0)
    }

    /** How tall each piece is (for picking it up by hand). */
    fun height(type: Int): Float = when (type) {
        Piece.PAWN -> 0.89f; Piece.KNIGHT -> 1.20f; Piece.BISHOP -> 1.27f
        Piece.ROOK -> 1.02f; Piece.QUEEN -> 1.41f; Piece.KING -> 1.56f; else -> 1f
    }

    /** The base's radius (shadows, hand reach). */
    fun baseRadius(type: Int): Float = if (type == Piece.PAWN) 0.33f else 0.38f

    // ------------------------------------------------------------------ profiles (r, y) bottom to top

    /** Builds a profile from straight points and arcs. */
    class Profile {
        val r = ArrayList<Float>(); val y = ArrayList<Float>()
        fun p(rr: Float, yy: Float) = apply {
            // A point on top of the last one would make a flat, normal-less band.
            if (r.isNotEmpty() && kotlin.math.abs(r.last() - rr) < 1e-5f && kotlin.math.abs(y.last() - yy) < 1e-5f) return@apply
            r.add(rr); y.add(yy)
        }
        /** Arc around (0-based radius cr, height cy) from angle a0 to a1 (degrees, 0 = outward, 90 = up). */
        fun arc(cr: Float, cy: Float, radius: Float, a0: Float, a1: Float, steps: Int) = apply {
            for (i in 0..steps) {
                val a = Math.toRadians((a0 + (a1 - a0) * i / steps).toDouble())
                p((cr + radius * cos(a)).toFloat().coerceAtLeast(0f), (cy + radius * sin(a)).toFloat())
            }
        }
        /** Quadratic curve from the last point through control (cr, cy) to (er, ey). */
        fun curve(cr: Float, cy: Float, er: Float, ey: Float, steps: Int) = apply {
            val sr = r.last(); val sy = y.last()
            for (i in 1..steps) {
                val t = i / steps.toFloat(); val u = 1 - t
                p(u * u * sr + 2 * u * t * cr + t * t * er, u * u * sy + 2 * u * t * cy + t * t * ey)
            }
        }
    }

    private fun base(p: Profile, radius: Float): Profile = p.p(0f, 0f).p(radius - 0.01f, 0f).p(radius, 0.015f).p(radius, 0.07f)
        .curve(radius, 0.10f, radius - 0.04f, 0.11f, 3)

    fun pawnProfile(): Profile = base(Profile(), 0.33f)
        .curve(0.25f, 0.12f, 0.21f, 0.18f, 4)
        .curve(0.15f, 0.30f, 0.115f, 0.45f, 4)
        .p(0.20f, 0.48f).arc(0.20f, 0.50f, 0.02f, -90f, 90f, 4).p(0.12f, 0.53f)
        .p(0.10f, 0.56f)
        .arc(0f, 0.72f, 0.17f, -54f, 90f, 12)

    fun bishopProfile(): Profile = base(Profile(), 0.36f)
        .curve(0.27f, 0.13f, 0.21f, 0.21f, 4)
        .curve(0.14f, 0.40f, 0.12f, 0.62f, 5)
        .p(0.20f, 0.65f).arc(0.20f, 0.675f, 0.025f, -90f, 90f, 4).p(0.12f, 0.71f)
        .p(0.12f, 0.74f)
        .curve(0.24f, 0.86f, 0.15f, 1.02f, 6)
        .curve(0.10f, 1.10f, 0.045f, 1.155f, 3)
        .arc(0f, 1.21f, 0.055f, -55f, 90f, 6)

    private fun queenBody(): Profile = base(Profile(), 0.38f)
        .curve(0.29f, 0.14f, 0.22f, 0.24f, 4)
        .curve(0.15f, 0.45f, 0.14f, 0.64f, 5)
        .p(0.23f, 0.67f).arc(0.23f, 0.70f, 0.03f, -90f, 90f, 4).p(0.14f, 0.745f)
        .p(0.14f, 0.77f)
        .curve(0.16f, 0.98f, 0.255f, 1.14f, 5)
        .p(0.265f, 1.16f).p(0.25f, 1.18f)
        .curve(0.17f, 1.19f, 0.12f, 1.25f, 3)
        .curve(0.10f, 1.28f, 0.04f, 1.30f, 2)
        .arc(0f, 1.35f, 0.06f, -55f, 90f, 6)

    private fun kingBody(): Profile = base(Profile(), 0.39f)
        .curve(0.30f, 0.14f, 0.23f, 0.24f, 4)
        .curve(0.16f, 0.48f, 0.15f, 0.68f, 5)
        .p(0.24f, 0.71f).arc(0.24f, 0.745f, 0.035f, -90f, 90f, 4).p(0.15f, 0.80f)
        .p(0.15f, 0.82f)
        .curve(0.17f, 1.02f, 0.25f, 1.15f, 5)
        .p(0.27f, 1.17f).p(0.26f, 1.20f)
        .curve(0.22f, 1.26f, 0.10f, 1.29f, 3)
        .p(0f, 1.30f)

    // ------------------------------------------------------------------ pieces with extra parts

    private fun rook(): FloatArray {
        val body = base(Profile(), 0.38f)
            .curve(0.30f, 0.14f, 0.26f, 0.20f, 3)
            .curve(0.21f, 0.40f, 0.21f, 0.62f, 4)
            .curve(0.21f, 0.70f, 0.29f, 0.74f, 3)
            .p(0.30f, 0.78f).p(0.30f, 0.88f)
            .p(0.22f, 0.88f).p(0.22f, 0.84f).p(0f, 0.84f)
        val out = Builder()
        out.add(lathe(body))
        // Battlements: six blocks around the top.
        for (i in 0 until 6) {
            val a0 = i * 60f + 8f; val a1 = a0 + 44f
            out.add(annularSector(0.22f, 0.30f, a0, a1, 0.88f, 1.02f))
        }
        return out.build()
    }

    private fun queen(): FloatArray {
        val out = Builder()
        out.add(lathe(queenBody()))
        // The crown's points: small balls around the rim.
        for (i in 0 until 8) {
            val a = i * PI / 4
            out.add(sphere(0.045f, 8), dx = (0.235 * cos(a)).toFloat(), dy = 1.195f, dz = (0.235 * sin(a)).toFloat())
        }
        return out.build()
    }

    private fun king(): FloatArray {
        val out = Builder()
        out.add(lathe(kingBody()))
        // The cross.
        out.add(box(0.075f, 0.26f, 0.075f), dy = 1.29f)
        out.add(box(0.22f, 0.075f, 0.075f), dy = 1.415f)
        return out.build()
    }

    /** The horse's head: our own side outline, extruded, narrowing to the muzzle, on a turned base. */
    private fun knight(): FloatArray {
        val out = Builder()
        val baseProfile = base(Profile(), 0.37f)
            .curve(0.30f, 0.14f, 0.27f, 0.19f, 3)
            .p(0.27f, 0.25f).p(0.25f, 0.29f).p(0f, 0.29f)
        out.add(lathe(baseProfile))
        // Side outline (x forward, y up), counter-clockwise: chest, throat, jaw, mouth, nose, face,
        // ear, mane and the back of the neck.
        val outline = floatArrayOf(
            -0.22f, 0.27f, 0.20f, 0.27f, 0.255f, 0.40f, 0.20f, 0.53f, 0.25f, 0.61f, 0.39f, 0.67f,
            0.465f, 0.715f, 0.395f, 0.76f, 0.48f, 0.785f, 0.475f, 0.85f, 0.41f, 0.90f, 0.25f, 0.975f,
            0.165f, 1.045f, 0.175f, 1.13f, 0.12f, 1.20f, 0.055f, 1.11f, -0.04f, 1.10f, -0.15f, 1.02f,
            -0.235f, 0.88f, -0.28f, 0.68f, -0.275f, 0.48f, -0.24f, 0.34f,
        )
        // Set back a little so the muzzle stays over its own square.
        val back = 0.04f
        val shifted = FloatArray(outline.size) { if (it % 2 == 0) outline[it] - back else outline[it] }
        val head = extrude(shifted) { x -> 0.135f - 0.06f * ((x + back - 0.05f) / 0.42f).coerceIn(0f, 1f) }
        // Face -z: x (forward in the outline) becomes -z.
        val rotated = FloatArray(head.size)
        var i = 0
        while (i < head.size) {
            rotated[i] = head[i + 2]; rotated[i + 1] = head[i + 1]; rotated[i + 2] = -head[i]
            rotated[i + 3] = head[i + 5]; rotated[i + 4] = head[i + 4]; rotated[i + 5] = -head[i + 3]
            i += STRIDE
        }
        out.add(rotated)
        return out.build()
    }

    // ------------------------------------------------------------------ the table

    /** A round table with one leg: its top surface at y = 0, its foot at y = -[height]. Units as the board's. */
    fun table(radius: Float, height: Float): FloatArray {
        val t = 0.5f
        val p = Profile()
            .p(0f, -height).p(radius * 0.36f, -height).p(radius * 0.36f, -height + 0.25f)
            .curve(radius * 0.2f, -height + 0.6f, radius * 0.09f, -height + 1.6f, 4)
            .p(radius * 0.07f, -t - 0.6f)
            .curve(radius * 0.08f, -t - 0.2f, radius * 0.3f, -t, 3)
            .p(radius - 0.12f, -t).p(radius, -t + 0.12f).p(radius, -0.12f).p(radius - 0.12f, 0f).p(0f, 0f)
        return lathe(p, 48)
    }

    /** The board: a slab [half] wide each way (squares and frame), top at y = 0, [thick] deep. */
    fun boardSlab(half: Float, thick: Float): FloatArray = box(half * 2, thick, half * 2, -thick)

    // ------------------------------------------------------------------ building blocks

    fun lathe(prof: Profile, segments: Int = 32): FloatArray {
        val n = prof.r.size
        // Per-segment outward normals in the (r, y) plane.
        val nr = FloatArray(n - 1); val ny = FloatArray(n - 1)
        for (j in 0 until n - 1) {
            val dr = prof.r[j + 1] - prof.r[j]; val dy = prof.y[j + 1] - prof.y[j]
            val l = sqrt(dr * dr + dy * dy).coerceAtLeast(1e-6f)
            nr[j] = dy / l; ny[j] = -dr / l
        }
        // Smooth across gentle bends, keep sharp edges sharp.
        fun pointNormal(j: Int, seg: Int): Pair<Float, Float> {
            val other = if (j == seg) seg - 1 else seg + 1
            if (other < 0 || other >= n - 1) return nr[seg] to ny[seg]
            val dot = nr[seg] * nr[other] + ny[seg] * ny[other]
            if (dot < cos(Math.toRadians(40.0)).toFloat()) return nr[seg] to ny[seg]
            val ar = nr[seg] + nr[other]; val ay = ny[seg] + ny[other]
            val l = sqrt(ar * ar + ay * ay).coerceAtLeast(1e-6f)
            return ar / l to ay / l
        }
        val out = FloatArray((n - 1) * segments * 6 * STRIDE)
        var k = 0
        fun put(r: Float, y: Float, a: Double, n: Pair<Float, Float>) {
            val c = cos(a).toFloat(); val s = sin(a).toFloat()
            out[k++] = r * c; out[k++] = y; out[k++] = r * s
            out[k++] = n.first * c; out[k++] = n.second; out[k++] = n.first * s
        }
        for (j in 0 until n - 1) {
            val n0 = pointNormal(j, j); val n1 = pointNormal(j + 1, j)
            val r0 = prof.r[j]; val y0 = prof.y[j]; val r1 = prof.r[j + 1]; val y1 = prof.y[j + 1]
            for (s in 0 until segments) {
                val a0 = 2 * PI * s / segments; val a1 = 2 * PI * (s + 1) / segments
                // Counter-clockwise seen from outside.
                put(r0, y0, a0, n0); put(r1, y1, a0, n1); put(r1, y1, a1, n1)
                put(r0, y0, a0, n0); put(r1, y1, a1, n1); put(r0, y0, a1, n0)
            }
        }
        return out
    }

    fun sphere(radius: Float, rings: Int): FloatArray =
        lathe(Profile().arc(0f, 0f, radius, -90f, 90f, rings), rings * 2)

    /** A box [w] x [h] x [d], from y = [y0] up, centred on x and z. */
    fun box(w: Float, h: Float, d: Float, y0: Float = 0f): FloatArray {
        val b = Builder()
        val x0 = -w / 2; val x1 = w / 2; val z0 = -d / 2; val z1 = d / 2; val y1 = y0 + h
        b.quad(x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, 0f, 0f, 1f)
        b.quad(x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, 0f, 0f, -1f)
        b.quad(x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, 1f, 0f, 0f)
        b.quad(x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, -1f, 0f, 0f)
        b.quad(x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, 0f, 1f, 0f)
        b.quad(x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, 0f, -1f, 0f)
        return b.build()
    }

    /** A ring piece between radii r0..r1 and angles a0..a1 (degrees), from y0 to y1. */
    fun annularSector(r0: Float, r1: Float, a0: Float, a1: Float, y0: Float, y1: Float, steps: Int = 4): FloatArray {
        val b = Builder()
        fun at(r: Float, deg: Float) = Pair(r * cos(Math.toRadians(deg.toDouble())).toFloat(), r * sin(Math.toRadians(deg.toDouble())).toFloat())
        for (i in 0 until steps) {
            val d0 = a0 + (a1 - a0) * i / steps; val d1 = a0 + (a1 - a0) * (i + 1) / steps
            val (ox0, oz0) = at(r1, d0); val (ox1, oz1) = at(r1, d1)
            val (ix0, iz0) = at(r0, d0); val (ix1, iz1) = at(r0, d1)
            val mid = Math.toRadians(((d0 + d1) / 2).toDouble())
            val cx = cos(mid).toFloat(); val cz = sin(mid).toFloat()
            b.quad(ox0, y0, oz0, ox0, y1, oz0, ox1, y1, oz1, ox1, y0, oz1, cx, 0f, cz)   // outside
            b.quad(ix1, y0, iz1, ix1, y1, iz1, ix0, y1, iz0, ix0, y0, iz0, -cx, 0f, -cz) // inside
            b.quad(ix0, y1, iz0, ix1, y1, iz1, ox1, y1, oz1, ox0, y1, oz0, 0f, 1f, 0f)   // top
        }
        // Ends.
        fun end(deg: Float, sign: Float) {
            val (ox, oz) = at(r1, deg); val (ix, iz) = at(r0, deg)
            val a = Math.toRadians(deg.toDouble())
            val nx = (-sin(a) * sign).toFloat(); val nz = (cos(a) * sign).toFloat()
            if (sign < 0) b.quad(ix, y0, iz, ix, y1, iz, ox, y1, oz, ox, y0, oz, nx, 0f, nz)
            else b.quad(ox, y0, oz, ox, y1, oz, ix, y1, iz, ix, y0, iz, nx, 0f, nz)
        }
        end(a0, -1f); end(a1, 1f)
        return b.build()
    }

    /**
     * A flat outline (x, y pairs, counter-clockwise) given thickness: z from -w(x) to +w(x).
     * Faces are cut into triangles by ear clipping; the side walls get their own normals.
     */
    fun extrude(outline: FloatArray, halfWidth: (Float) -> Float): FloatArray {
        val n = outline.size / 2
        val tris = triangulate(outline)
        val b = Builder()
        fun x(i: Int) = outline[2 * i]
        fun y(i: Int) = outline[2 * i + 1]
        // Faces follow z = ±w(x): their normal is (-w'(x), 0, ±1), the same at every corner that
        // shares an x, so the flat sides shade evenly.
        fun slope(xx: Float) = (halfWidth(xx + 1e-3f) - halfWidth(xx - 1e-3f)) / 2e-3f
        var t = 0
        while (t < tris.size) {
            val c0 = tris[t]; val c1 = tris[t + 1]; val c2 = tris[t + 2]
            for (side in intArrayOf(1, -1)) {
                val order = if (side > 0) intArrayOf(c0, c1, c2) else intArrayOf(c0, c2, c1)
                for (c in order) {
                    val xx = x(c); val w = halfWidth(xx); val sl = slope(xx)
                    val l = sqrt(sl * sl + 1f)
                    b.vertex(xx, y(c), side * w, -sl / l, 0f, side / l)
                }
            }
            t += 3
        }
        // Walls: rounded across gentle corners, sharp at the ear, mouth and chin.
        val ex = FloatArray(n); val ey = FloatArray(n)
        for (i in 0 until n) {
            val j = (i + 1) % n
            val dx = x(j) - x(i); val dy = y(j) - y(i)
            val l = sqrt(dx * dx + dy * dy).coerceAtLeast(1e-6f)
            ex[i] = dy / l; ey[i] = -dx / l // outward for a counter-clockwise outline
        }
        fun corner(i: Int, edge: Int): Pair<Float, Float> {
            val other = if (edge == i) (i + n - 1) % n else (edge + 1) % n
            val dot = ex[edge] * ex[other] + ey[edge] * ey[other]
            if (dot < 0.5f) return ex[edge] to ey[edge]
            val ax = ex[edge] + ex[other]; val ay = ey[edge] + ey[other]
            val l = sqrt(ax * ax + ay * ay)
            return ax / l to ay / l
        }
        for (i in 0 until n) {
            val j = (i + 1) % n
            val wi = halfWidth(x(i)); val wj = halfWidth(x(j))
            val (nix, niy) = corner(i, i); val (njx, njy) = corner(j, i)
            b.vertex(x(i), y(i), -wi, nix, niy, 0f); b.vertex(x(j), y(j), -wj, njx, njy, 0f); b.vertex(x(j), y(j), wj, njx, njy, 0f)
            b.vertex(x(i), y(i), -wi, nix, niy, 0f); b.vertex(x(j), y(j), wj, njx, njy, 0f); b.vertex(x(i), y(i), wi, nix, niy, 0f)
        }
        return b.build()
    }

    /** Ear clipping of a simple counter-clockwise polygon: indices, three per triangle. */
    fun triangulate(outline: FloatArray): IntArray {
        val idx = ArrayList<Int>()
        for (i in 0 until outline.size / 2) idx.add(i)
        val out = ArrayList<Int>()
        fun x(i: Int) = outline[2 * i]
        fun y(i: Int) = outline[2 * i + 1]
        fun cross(a: Int, b: Int, c: Int) = (x(b) - x(a)) * (y(c) - y(a)) - (y(b) - y(a)) * (x(c) - x(a))
        fun inside(p: Int, a: Int, b: Int, c: Int) = cross(a, b, p) > 0 && cross(b, c, p) > 0 && cross(c, a, p) > 0
        var guard = 0
        while (idx.size > 3 && guard++ < 10_000) {
            var cut = false
            for (k in idx.indices) {
                val a = idx[(k + idx.size - 1) % idx.size]; val b = idx[k]; val c = idx[(k + 1) % idx.size]
                if (cross(a, b, c) <= 0f) continue // reflex corner
                if (idx.any { it != a && it != b && it != c && inside(it, a, b, c) }) continue
                out.add(a); out.add(b); out.add(c)
                idx.removeAt(k); cut = true
                break
            }
            if (!cut) break
        }
        if (idx.size == 3) { out.add(idx[0]); out.add(idx[1]); out.add(idx[2]) }
        return out.toIntArray()
    }

    class Builder {
        private val v = ArrayList<Float>()
        fun add(m: FloatArray, dx: Float = 0f, dy: Float = 0f, dz: Float = 0f) {
            var i = 0
            while (i < m.size) {
                v.add(m[i] + dx); v.add(m[i + 1] + dy); v.add(m[i + 2] + dz)
                v.add(m[i + 3]); v.add(m[i + 4]); v.add(m[i + 5])
                i += STRIDE
            }
        }
        fun vertex(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float) = vert(x, y, z, nx, ny, nz)
        private fun vert(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float) {
            v.add(x); v.add(y); v.add(z); v.add(nx); v.add(ny); v.add(nz)
        }
        fun quad(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, x2: Float, y2: Float, z2: Float,
                 x3: Float, y3: Float, z3: Float, nx: Float, ny: Float, nz: Float) {
            vert(x0, y0, z0, nx, ny, nz); vert(x1, y1, z1, nx, ny, nz); vert(x2, y2, z2, nx, ny, nz)
            vert(x0, y0, z0, nx, ny, nz); vert(x2, y2, z2, nx, ny, nz); vert(x3, y3, z3, nx, ny, nz)
        }
        /** A triangle with its face normal (counter-clockwise = front). */
        fun tri(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, x2: Float, y2: Float, z2: Float) {
            val ux = x1 - x0; val uy = y1 - y0; val uz = z1 - z0
            val wx = x2 - x0; val wy = y2 - y0; val wz = z2 - z0
            var nx = uy * wz - uz * wy; var ny = uz * wx - ux * wz; var nz = ux * wy - uy * wx
            val l = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-9f)
            nx /= l; ny /= l; nz /= l
            vert(x0, y0, z0, nx, ny, nz); vert(x1, y1, z1, nx, ny, nz); vert(x2, y2, z2, nx, ny, nz)
        }
        fun quadAuto(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, x2: Float, y2: Float, z2: Float,
                     x3: Float, y3: Float, z3: Float) {
            tri(x0, y0, z0, x1, y1, z1, x2, y2, z2)
            tri(x0, y0, z0, x2, y2, z2, x3, y3, z3)
        }
        fun build(): FloatArray = v.toFloatArray()
    }

    /** Smallest angle between two unit vectors, degrees (tests). */
    internal fun angleDeg(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float): Float =
        Math.toDegrees(acos((ax * bx + ay * by + az * bz).coerceIn(-1f, 1f).toDouble())).toFloat()

    internal fun near(a: Float, b: Float, eps: Float = 1e-3f) = abs(a - b) <= eps
}
