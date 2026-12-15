package com.staros.vr

import com.staros.vr.chess.BoardHands
import com.staros.vr.chess.BoardLayout
import com.staros.vr.chess.BoardSnapshot
import com.staros.vr.chess.ChessGame
import com.staros.vr.chess.ChessScene
import com.staros.vr.input.Pointer
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

/** The board moved, turned and sized with the hands, no buttons. */
class BoardHandsTest {

    private fun near(want: Vec3, got: Vec3, eps: Float = 1e-4f) {
        assertEquals(want.x, got.x, eps); assertEquals(want.y, got.y, eps); assertEquals(want.z, got.z, eps)
    }

    @Test fun oneHandCarriesTheBoardAnywhere() {
        val l = BoardLayout()
        val h = BoardHands(l)
        val c0 = l.center.copy3()
        h.take(Vec3(0.2f, -0.4f, -0.5f))
        h.carry(Vec3(0.35f, -0.3f, -0.7f))   // right, up and further
        near(c0 + Vec3(0.15f, 0.1f, -0.2f), l.center)
        assertEquals(0.05f, l.square, 1e-6f)
        assertEquals(0f, l.yaw, 1e-6f)
    }

    @Test fun takenFromAfarItMovesAsFarAsItIs() {
        val l = BoardLayout()
        val h = BoardHands(l)
        val c0 = l.center.copy3()
        h.take(Vec3(0.2f, -0.3f, -0.3f), gain = 3f)
        h.carry(Vec3(0.25f, -0.3f, -0.3f))
        near(c0 + Vec3(0.15f, 0f, 0f), l.center)
    }

    @Test fun twoHandsSpreadingMakeItBiggerAndTurningTurnsIt() {
        val l = BoardLayout()
        val h = BoardHands(l)
        val c0 = l.center.copy3()
        val a = Vec3(-0.15f, -0.4f, -0.5f); val b = Vec3(0.15f, -0.4f, -0.5f)
        h.take(a)
        h.takeSecond(a, b)
        // Twice as far apart: twice the size; the middle has not moved, so neither has the board.
        h.stretch(Vec3(-0.3f, -0.4f, -0.5f), Vec3(0.3f, -0.4f, -0.5f))
        assertEquals(0.1f, l.square, 1e-5f)
        near(c0, l.center)
        // Closer together than it may go: the smallest board.
        h.stretch(Vec3(-0.01f, -0.4f, -0.5f), Vec3(0.01f, -0.4f, -0.5f))
        assertEquals(BoardLayout.MIN_SQUARE, l.square, 1e-6f)
        // The right hand comes nearer and the left goes away: the board turns a quarter with them, its right side
        // coming round toward you.
        h.stretch(Vec3(0f, -0.4f, -0.65f), Vec3(0f, -0.4f, -0.35f))
        assertEquals((-PI / 2).toFloat(), l.yaw, 1e-4f)
        val rightSide = l.toWorld(4f, 0f, 0f) - l.center
        assertTrue(rightSide.z > 3.9f * l.square)
        // Both hands move up together: the board goes up with them.
        h.stretch(Vec3(0f, -0.3f, -0.65f), Vec3(0f, -0.3f, -0.35f))
        near(c0 + Vec3(0f, 0.1f, 0f), l.center)
    }

    @Test fun oneHandUpRightAboveTheOtherDoesNotSpinIt() {
        val l = BoardLayout()
        val h = BoardHands(l)
        val a = Vec3(0f, -0.5f, -0.5f); val b = Vec3(0f, -0.3f, -0.5f)
        h.take(a); h.takeSecond(a, b)
        h.stretch(Vec3(0.004f, -0.5f, -0.5f), Vec3(-0.004f, -0.3f, -0.49f))
        assertEquals(0f, l.yaw, 1e-6f)
    }

    @Test fun lettingGoOfOneHandKeepsCarryingWithTheOther() {
        val l = BoardLayout()
        val h = BoardHands(l)
        val a = Vec3(-0.15f, -0.4f, -0.5f); val b = Vec3(0.15f, -0.4f, -0.5f)
        h.take(a); h.takeSecond(a, b)
        h.stretch(Vec3(-0.3f, -0.4f, -0.5f), Vec3(0.3f, -0.4f, -0.5f))
        val c1 = l.center.copy3()
        h.letGoSecond(Vec3(-0.3f, -0.4f, -0.5f))
        assertEquals(1, h.hands)
        h.carry(Vec3(-0.3f, -0.2f, -0.5f))
        near(c1 + Vec3(0f, 0.2f, 0f), l.center)
        assertEquals(0.1f, l.square, 1e-5f)
    }

    // ---- on the table, with real pointers

    private val moves = ArrayList<String>()
    private val scene = ChessScene({ error("no drawing in this test") }, { it() }).apply {
        onMove = { uci, _ -> moves.add(uci) }
        visible = true
        show(BoardSnapshot.of(ChessGame(), true, 1, null))
    }
    private val gaze = Pointer(Pointer.Kind.GAZE)
    private val left = Pointer(Pointer.Kind.LEFT_HAND).apply { active = false; handTurn = Quat() }
    private val right = Pointer(Pointer.Kind.RIGHT_HAND).apply { handTurn = Quat() }
    private fun frame() = scene.glFrame(0.016f, listOf(gaze, left, right), true, false, 1.3f, -1.5f)

    @Test fun pinchingTheFrameCarriesTheBoard() {
        frame()
        val c0 = scene.layout.center.copy3()
        val edge = scene.layout.toWorld(4.3f, 0.2f, 0f)      // the frame on the right side
        right.pinchPoint = edge; right.origin.set(Vec3(0.15f, -0.25f, -0.15f))
        right.dir.set((edge - right.origin).normalized())
        frame()
        right.pressed = true; frame()
        assertTrue(scene.boardHeld)
        right.pinchPoint = edge + Vec3(-0.1f, 0.05f, 0.1f); frame()
        near(c0 + Vec3(-0.1f, 0.05f, 0.1f), scene.layout.center)
        right.pressed = false; frame()
        assertTrue(!scene.boardHeld)
        assertEquals(emptyList<String>(), moves)
    }

    @Test fun pointingAtTheFrameFromAfarAndPinchingCarriesItToo() {
        frame()
        val c0 = scene.layout.center.copy3()
        // The hand is close to the body; its ray lands on the near edge of the frame.
        right.origin.set(Vec3(0.12f, -0.2f, -0.05f))
        val target = scene.layout.toWorld(0f, 0f, 4.3f)
        right.dir.set((target - right.origin).normalized())
        right.pinchPoint = Vec3(0.12f, -0.25f, -0.2f)
        frame()
        right.pressed = true; frame()
        assertTrue(scene.boardHeld)
        right.pinchPoint = Vec3(0.17f, -0.25f, -0.2f); frame()
        // The board is further than the hand, so it moves further than the hand did.
        val moved = scene.layout.center.x - c0.x
        assertTrue("moved $moved", moved > 0.05f)
        right.pressed = false; frame()
    }

    @Test fun twoHandsOnTheFrameResizeTheBoardAndPiecesStillPlay() {
        frame()
        val l0 = scene.layout.toWorld(-4.3f, 0.2f, 0f)
        val r0 = scene.layout.toWorld(4.3f, 0.2f, 0f)
        left.active = true; left.pinchPoint = l0; left.origin.set(Vec3(-0.15f, -0.25f, -0.15f))
        left.dir.set((l0 - left.origin).normalized())
        right.pinchPoint = r0; right.origin.set(Vec3(0.15f, -0.25f, -0.15f))
        right.dir.set((r0 - right.origin).normalized())
        frame()
        right.pressed = true; frame()
        left.pressed = true; frame()
        val gap0 = (r0 - l0).length()
        left.pinchPoint = l0 + Vec3(-gap0 * 0.25f, 0f, 0f); right.pinchPoint = r0 + Vec3(gap0 * 0.25f, 0f, 0f)
        frame()
        assertEquals(0.075f, scene.layout.square, 1e-4f)
        left.pressed = false; right.pressed = false; frame()
        assertTrue(!scene.boardHeld)
        // A pinch on a piece of the bigger board still takes the piece.
        left.active = false
        right.pinchPoint = scene.layout.toWorld(0.5f, 0.9f, 2.5f); frame()
        right.pressed = true; frame()
        assertNotNull(scene.inHand())
        right.pinchPoint = scene.layout.toWorld(0.5f, 0.9f, 0.5f); frame()
        right.pressed = false; frame()
        assertEquals(listOf("e2e4"), moves)
    }
}
