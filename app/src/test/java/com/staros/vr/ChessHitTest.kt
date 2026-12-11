package com.staros.vr

import com.staros.vr.chess.ChessMeshes
import com.staros.vr.chess.Piece
import com.staros.vr.chess.PieceHit
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Which piece a look or a pointer lands on: the shape it is drawn with, not a fat can around it. */
class ChessHitTest {
    /** Board units (1 = a square): the eye of someone sitting at the board, black side near, as placed. */
    private val eye = Vec3(0f, 8.4f, 10f)
    private val king = Vec3(-0.5f, 0f, 3.5f)   // e8, nearest the person
    private val pawn = Vec3(-0.5f, 0f, 2.5f)   // e7, just behind it

    private fun dirTo(p: Vec3): Vec3 { val d = p - eye; val l = d.length(); return Vec3(d.x / l, d.y / l, d.z / l) }

    /** Möller–Trumbore against the piece's own triangles: does the ray really touch it? */
    private fun touchesMesh(type: Int, at: Vec3, d: Vec3): Boolean {
        val v = ChessMeshes.piece(type)
        val s = ChessMeshes.STRIDE
        var i = 0
        while (i + 3 * s <= v.size) {
            val a = Vec3(v[i] + at.x, v[i + 1], v[i + 2] + at.z)
            val b = Vec3(v[i + s] + at.x, v[i + s + 1], v[i + s + 2] + at.z)
            val c = Vec3(v[i + 2 * s] + at.x, v[i + 2 * s + 1], v[i + 2 * s + 2] + at.z)
            i += 3 * s
            val e1 = b - a; val e2 = c - a
            val px = d.y * e2.z - d.z * e2.y; val py = d.z * e2.x - d.x * e2.z; val pz = d.x * e2.y - d.y * e2.x
            val det = e1.x * px + e1.y * py + e1.z * pz
            if (abs(det) < 1e-9f) continue
            val inv = 1f / det
            val t0 = eye - a
            val u = (t0.x * px + t0.y * py + t0.z * pz) * inv
            if (u < 0f || u > 1f) continue
            val qx = t0.y * e1.z - t0.z * e1.y; val qy = t0.z * e1.x - t0.x * e1.z; val qz = t0.x * e1.y - t0.y * e1.x
            val w = (d.x * qx + d.y * qy + d.z * qz) * inv
            if (w < 0f || u + w > 1f) continue
            if ((e2.x * qx + e2.y * qy + e2.z * qz) * inv > 0f) return true
        }
        return false
    }

    @Test fun aPawnSeenOverTheKingsShoulderIsThePawn() {
        val head = Vec3(pawn.x, 0.80f, pawn.z)
        val d = dirTo(head)
        // The premise: this point of the pawn is in sight, the king's own shape does not hide it.
        assertTrue(!touchesMesh(Piece.KING, king, d))
        assertTrue(touchesMesh(Piece.PAWN, pawn, d))
        val tk = PieceHit.enter(eye, d, king.x, king.z, Piece.KING)
        val tp = PieceHit.enter(eye, d, pawn.x, pawn.z, Piece.PAWN)
        assertNotNull(tp)
        assertTrue("the king must not catch it first (king $tk, pawn $tp)", tk == null || tk > tp!!)
    }

    @Test fun theKingItselfIsStillTheKing() {
        for (y in floatArrayOf(0.3f, 0.8f, 1.2f, 1.5f)) {
            val d = dirTo(Vec3(king.x, y, king.z))
            assertNotNull("king at height $y", PieceHit.enter(eye, d, king.x, king.z, Piece.KING))
        }
    }

    @Test fun everyPieceIsCaughtWhereverItIsDrawn() {
        // Any ray that touches a piece's triangles also enters its hit shape (no blind spots).
        for (type in Piece.PAWN..Piece.KING) {
            val at = Vec3(0.5f, 0f, 1.5f)
            var touched = 0
            for (ix in -6..6) for (iy in 0..20) {
                val target = Vec3(at.x + ix * 0.07f, iy * 0.08f, at.z)
                val d = dirTo(target)
                if (!touchesMesh(type, at, d)) continue
                touched++
                assertNotNull("type $type at $target", PieceHit.enter(eye, d, at.x, at.z, type))
            }
            assertTrue("type $type was looked at", touched > 10)
        }
    }

    @Test fun aRayPastThePieceMissesIt() {
        val d = dirTo(Vec3(king.x + 0.9f, 0f, king.z))
        assertNull(PieceHit.enter(eye, d, king.x, king.z, Piece.KING))
    }

    @Test fun theShapeNarrowsUpTheKing() {
        val r = PieceHit.radii(Piece.KING)
        assertEquals(PieceHit.BANDS, r.size)
        assertTrue("base ${r.first()}", r.first() >= 0.38f)
        assertTrue("top ${r.last()}", r.last() < 0.3f)
        // And the base is about as wide as the piece.
        assertTrue(r.first() < 0.5f)
    }
}
