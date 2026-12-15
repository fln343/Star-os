package com.staros.vr

import com.staros.vr.chess.BoardSnapshot
import com.staros.vr.chess.ChessGame
import com.staros.vr.chess.ChessScene
import com.staros.vr.chess.Position
import com.staros.vr.input.Pointer
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

/** Taking a piece with a pinch: it stays in the hand wherever it goes, turns with it, and goes down where let go. */
class ChessHandHoldTest {
    private val moves = ArrayList<String>()
    private val events = ArrayList<ChessScene.Event>()
    private val scene = ChessScene({ error("no drawing in this test") }, { it() }).apply {
        onMove = { uci, _ -> moves.add(uci) }
        onEvent = { events.add(it) }
        visible = true
        show(BoardSnapshot.of(ChessGame(), true, 1, null))
    }
    private val gaze = Pointer(Pointer.Kind.GAZE)
    private val left = Pointer(Pointer.Kind.LEFT_HAND).apply { active = false }
    private val right = Pointer(Pointer.Kind.RIGHT_HAND).apply {
        origin.set(Vec3(0.1f, -0.2f, -0.2f)); dir.set(Vec3(0f, 0f, -1f))
    }

    private fun frame() = scene.glFrame(0.016f, listOf(gaze, left, right), true, false, 1.3f, -1.5f)

    /** The pinch at board-local (x, y, z), in squares. */
    private fun pinchAt(x: Float, y: Float, z: Float) { right.pinchPoint = scene.layout.toWorld(x, y, z) }
    private fun pinchAtWorld(w: Vec3) { right.pinchPoint = w.copy3() }

    // White near: e2 is local (0.5, 2.5), e4 is (0.5, 0.5).

    private fun takeE2() {
        frame()
        pinchAt(0.5f, 0.9f, 2.5f)   // fingers on the e2 pawn's head
        right.handTurn = Quat()
        frame()
        right.pressed = true; frame()
        assertTrue(ChessScene.Event.PICKED in events)
        assertNotNull("the pawn is in the hand", scene.inHand())
    }

    @Test fun aPieceComesUpToTheFaceAndTurnsWithTheHand() {
        takeE2()
        val grabGap = (scene.inHand()!!.first - right.pinchPoint!!).length()
        // Up to the eyes, the hand turned 90 degrees (fingers now pointing at the face).
        val face = Vec3(0f, -0.05f, -0.2f)
        val turn = Quat.axisAngle(1f, 0f, 0f, (PI / 2).toFloat())
        pinchAtWorld(face); right.handTurn = turn
        frame()
        val (foot, rot) = scene.inHand()!!
        assertEquals("held by the same spot", grabGap, (foot - face).length(), 1e-4f)
        assertTrue("next to the face", (foot - face).length() < 0.06f)
        val up = rot.rotate(Vec3(0f, 1f, 0f))
        val want = turn.rotate(Vec3(0f, 1f, 0f))
        assertEquals(want.x, up.x, 1e-3f); assertEquals(want.y, up.y, 1e-3f); assertEquals(want.z, up.z, 1e-3f)
        assertEquals("nothing under it up there", -1, scene.hover)
        // Let go up there: no move, it goes home and stays chosen (no "illegal").
        right.pressed = false; frame()
        assertNull(scene.inHand())
        assertEquals(emptyList<String>(), moves)
        assertTrue(ChessScene.Event.ILLEGAL !in events)
        repeat(40) { frame() }
        // It is back on e2: the same pinch there takes it again, and it can still be moved.
        events.clear()
        right.handTurn = Quat()
        pinchAt(0.5f, 0.9f, 2.5f); frame()
        right.pressed = true; frame()
        assertNotNull(scene.inHand())
        pinchAt(0.5f, 0.9f, 0.5f); frame()
        right.pressed = false; frame()
        assertEquals(listOf("e2e4"), moves)
    }

    @Test fun carriedLowOverASquareItGoesThere() {
        takeE2()
        pinchAt(0.5f, 1.4f, 1.5f); frame()
        pinchAt(0.5f, 1.2f, 0.5f); frame()   // just above e4
        assertEquals(Position.square("e4"), scene.hover)
        right.pressed = false; frame()
        assertEquals(listOf("e2e4"), moves)
        assertNull(scene.inHand())
    }

    @Test fun letGoHighAboveTheBoardItGoesHome() {
        takeE2()
        pinchAt(0.5f, 8f, 0.5f); frame()     // high over e4
        assertEquals(-1, scene.hover)
        right.pressed = false; frame()
        assertEquals(emptyList<String>(), moves)
    }

    @Test fun anIllegalSquareSendsItBack() {
        takeE2()
        pinchAt(0.5f, 0.9f, -1.5f); frame()  // e6: too far for a pawn
        right.pressed = false; frame()
        assertEquals(emptyList<String>(), moves)
        assertTrue(ChessScene.Event.ILLEGAL in events)
    }

    @Test fun aLostHandPutsThePieceBack() {
        takeE2()
        pinchAt(0.5f, 6f, 0f); frame()
        right.active = false; right.pressed = false; right.pinchPoint = null; frame()
        assertNull(scene.inHand())
        assertEquals(emptyList<String>(), moves)
    }
}
