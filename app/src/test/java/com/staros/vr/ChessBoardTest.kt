package com.staros.vr

import com.staros.vr.chess.BoardInteraction
import com.staros.vr.chess.BoardInteraction.Effect
import com.staros.vr.chess.BoardLayout
import com.staros.vr.chess.ChessGame
import com.staros.vr.chess.ChessMeshes
import com.staros.vr.chess.GameRules
import com.staros.vr.chess.Piece
import com.staros.vr.chess.Position
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

/** The 3D set's shapes, where squares are in the world, and picking pieces up. */
class ChessBoardTest {

    private fun sq(name: String) = Position.square(name)

    @Test fun everyMeshIsWellFormed() {
        val meshes = (Piece.PAWN..Piece.KING).map { "piece $it" to ChessMeshes.piece(it) } +
            listOf("table" to ChessMeshes.table(6.5f, 14f), "board" to ChessMeshes.boardSlab(4.6f, 0.5f))
        for ((name, m) in meshes) {
            assertTrue(name, m.isNotEmpty())
            assertEquals(name, 0, m.size % (ChessMeshes.STRIDE * 3))
            var t = 0
            var facing = 0; var tris = 0
            while (t < m.size) {
                // Normals are unit length.
                for (k in 0 until 3) {
                    val o = t + k * ChessMeshes.STRIDE
                    val l = sqrt(m[o + 3] * m[o + 3] + m[o + 4] * m[o + 4] + m[o + 5] * m[o + 5])
                    assertTrue("$name normal $l", abs(l - 1f) < 1e-3f)
                    assertTrue(name, m[o].isFinite() && m[o + 1].isFinite() && m[o + 2].isFinite())
                }
                // Counter-clockwise from outside: the face's own normal agrees with the vertex normals.
                val ax = m[t]; val ay = m[t + 1]; val az = m[t + 2]
                val b = t + ChessMeshes.STRIDE; val c = t + 2 * ChessMeshes.STRIDE
                val ux = m[b] - ax; val uy = m[b + 1] - ay; val uz = m[b + 2] - az
                val wx = m[c] - ax; val wy = m[c + 1] - ay; val wz = m[c + 2] - az
                val nx = uy * wz - uz * wy; val ny = uz * wx - ux * wz; val nz = ux * wy - uy * wx
                val area = sqrt(nx * nx + ny * ny + nz * nz)
                if (area > 1e-7f) {
                    tris++
                    val d = (nx * (m[t + 3] + m[b + 3] + m[c + 3]) + ny * (m[t + 4] + m[b + 4] + m[c + 4]) + nz * (m[t + 5] + m[b + 5] + m[c + 5])) / area
                    if (d > 0f) facing++
                }
                t += 3 * ChessMeshes.STRIDE
            }
            assertTrue("$name: $facing of $tris triangles face outwards", facing >= tris * 0.99)
            assertTrue("$name too big for one draw", m.size / ChessMeshes.STRIDE < 65_000)
        }
    }

    @Test fun piecesHaveTheirSizes() {
        for (type in Piece.PAWN..Piece.KING) {
            val m = ChessMeshes.piece(type)
            var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxR = 0f
            var i = 0
            while (i < m.size) {
                minY = minOf(minY, m[i + 1]); maxY = maxOf(maxY, m[i + 1])
                maxR = maxOf(maxR, sqrt(m[i] * m[i] + m[i + 2] * m[i + 2]))
                i += ChessMeshes.STRIDE
            }
            assertEquals("type $type stands on the board", 0f, minY, 1e-4f)
            assertEquals("type $type height", ChessMeshes.height(type), maxY, 0.03f)
            assertTrue("type $type fits its square: $maxR", maxR <= 0.45f)
        }
        // Taller pieces are the more valuable ones, as on a real set.
        assertTrue(ChessMeshes.height(Piece.KING) > ChessMeshes.height(Piece.QUEEN))
        assertTrue(ChessMeshes.height(Piece.QUEEN) > ChessMeshes.height(Piece.BISHOP))
        assertTrue(ChessMeshes.height(Piece.PAWN) < ChessMeshes.height(Piece.ROOK))
    }

    @Test fun earClippingCoversTheOutline() {
        // An L shape (counter-clockwise), area 3.
        val l = floatArrayOf(0f, 0f, 2f, 0f, 2f, 1f, 1f, 1f, 1f, 2f, 0f, 2f)
        val t = ChessMeshes.triangulate(l)
        assertEquals(4 * 3, t.size)
        var area = 0f
        for (k in t.indices step 3) {
            val a = t[k]; val b = t[k + 1]; val c = t[k + 2]
            area += ((l[2 * b] - l[2 * a]) * (l[2 * c + 1] - l[2 * a + 1]) - (l[2 * b + 1] - l[2 * a + 1]) * (l[2 * c] - l[2 * a])) / 2
        }
        assertEquals(3f, area, 1e-4f)
    }

    @Test fun squaresSitWhereThePlayerExpects() {
        val b = BoardLayout()
        // White near: a1 is near-left, h8 far-right.
        assertEquals(-3.5f, b.localX(sq("a1"))); assertEquals(3.5f, b.localZ(sq("a1")))
        assertEquals(3.5f, b.localX(sq("h8"))); assertEquals(-3.5f, b.localZ(sq("h8")))
        for (s in 0 until 64) assertEquals(s, b.squareAt(b.localX(s), b.localZ(s)))
        assertEquals(-1, b.squareAt(4.2f, 0f))
        // Black near: the board turns round.
        b.whiteNear = false
        assertEquals(3.5f, b.localX(sq("a1"))); assertEquals(-3.5f, b.localZ(sq("a1")))
        assertEquals(sq("h8"), b.squareAt(-3.5f, 3.5f))
        for (s in 0 until 64) assertEquals(s, b.squareAt(b.localX(s) + 0.3f, b.localZ(s) - 0.3f))
    }

    @Test fun worldAndBoardAgree() {
        val b = BoardLayout()
        b.placeInFront(Vec3(0f, 0f, 0f), 0.7f)
        val w = b.toWorld(1.5f, 2f, -2.5f)
        val back = b.toLocal(w)
        assertEquals(1.5f, back.x, 1e-4f); assertEquals(2f, back.y, 1e-4f); assertEquals(-2.5f, back.z, 1e-4f)
        // The near side faces the player.
        val near = b.toWorld(0f, 0f, 4f); val far = b.toWorld(0f, 0f, -4f)
        assertTrue((near - Vec3()).length() < (far - Vec3()).length())
        // Looking down at the board's middle from the head hits square d4/e4/d5/e5's corner.
        val b2 = BoardLayout(); b2.placeInFront(Vec3(0f, 0f, 0f), 0f)
        val hit = b2.rayHit(Vec3(), (b2.center - Vec3()).normalized())!!
        assertEquals(0f, hit.x, 1e-3f); assertEquals(0f, hit.z, 1e-3f)
        val toE2 = (b2.toWorld(b2.localX(sq("e2")), 0f, b2.localZ(sq("e2"))) - Vec3()).normalized()
        val h = b2.rayHit(Vec3(), toE2)!!
        assertEquals(sq("e2"), b2.squareAt(h.x, h.z))
        assertNull(b2.rayHit(Vec3(), Vec3(0f, 1f, 0f)))
    }

    @Test fun dragAPieceToALegalSquare() {
        val game = ChessGame()
        val i = BoardInteraction(GameRules(game))
        assertEquals(Effect.Picked(sq("e2")), i.press(sq("e2")))
        assertTrue(i.holding)
        assertTrue(i.targets.contains(sq("e4")))
        assertEquals(Effect.Move("e2e4"), i.release(sq("e4")))
        assertEquals(-1, i.selected)
    }

    @Test fun clickThenClick() {
        val game = ChessGame()
        val i = BoardInteraction(GameRules(game))
        i.press(sq("g1")); assertNull(i.release(sq("g1")))
        assertEquals(sq("g1"), i.selected)
        assertEquals(Effect.Move("g1f3"), i.press(sq("f3")))
    }

    @Test fun illegalDropsGoBack() {
        val game = ChessGame()
        val i = BoardInteraction(GameRules(game))
        i.press(sq("e2"))
        assertEquals(Effect.Illegal, i.release(sq("e5")))
        assertEquals(-1, i.selected)
        // Not your piece, not your turn.
        assertNull(i.press(sq("e7")))
        game.humanWhite = false
        assertNull(i.press(sq("e2")))
        // Selected, then a press elsewhere: let go.
        game.humanWhite = true
        i.press(sq("b1")); i.release(sq("b1"))
        assertEquals(Effect.Illegal, i.press(sq("b4")))
        i.press(sq("b1")); i.release(sq("b1"))
        assertEquals(Effect.Cleared, i.press(-1))
        // Another own piece switches the selection.
        i.press(sq("b1")); i.release(sq("b1"))
        assertEquals(Effect.Picked(sq("g1")), i.press(sq("g1")))
    }

    @Test fun promotionAsksWhichPiece() {
        val game = ChessGame("4k3/1P6/8/8/8/8/8/4K3 w - - 0 1")
        val i = BoardInteraction(GameRules(game))
        i.press(sq("b7"))
        assertEquals(Effect.AskPromotion(sq("b7"), sq("b8")), i.release(sq("b8")))
        assertNull(i.press(sq("e1"))) // waits for the choice
        assertEquals(Effect.Move("b7b8n"), i.choosePromotion(Piece.KNIGHT))
        i.press(sq("b7")); i.release(sq("b8"))
        assertEquals(Effect.Cleared, i.choosePromotion(null))
        assertTrue(game.tryMove("b7b8n"))
        assertEquals("b8=N", game.moveList().last())
    }
}
