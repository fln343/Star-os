package com.staros.vr

import com.staros.vr.chess.BoardSnapshot
import com.staros.vr.chess.ChessGame
import com.staros.vr.chess.ChessScene
import com.staros.vr.input.Pointer
import com.staros.vr.vr.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Playing on the 3D board with a pointer (the look, or a hand's ray with A or a pinch). */
class ChessScenePlayTest {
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
    private val right = Pointer(Pointer.Kind.RIGHT_HAND).apply { active = false }

    private fun frame() = scene.glFrame(0.016f, listOf(gaze, left, right), false, false, 1.3f, -1.5f)

    /** Points the look at board-local (x, y, z), in squares, from the eye at the origin. */
    private fun lookAt(x: Float, y: Float, z: Float) {
        val t = scene.layout.toWorld(x, y, z)
        val d = t - gaze.origin
        val l = d.length()
        gaze.dir.set(Vec3(d.x / l, d.y / l, d.z / l))
    }
    private fun tap() { gaze.pressed = true; frame(); gaze.pressed = false; frame() }

    // White near: e2 is local (0.5, 2.5), e4 is (0.5, 0.5).

    @Test fun aQuickTapOnAPieceSelectsItAndMovesNothing() {
        frame()
        lookAt(0.5f, 0.8f, 2.5f)   // the e2 pawn's head: just behind it on the board is e3
        tap()
        assertEquals(emptyList<String>(), moves)
        assertTrue(ChessScene.Event.PICKED in events)
        lookAt(0.5f, 0f, 0.5f)     // then e4
        tap()
        assertEquals(listOf("e2e4"), moves)
    }

    @Test fun aTapLowOnThePieceSelectsItToo() {
        frame()
        lookAt(-3.5f, 0.3f, 2.5f)  // the a2 pawn's foot, over the short rook on a1
        frame()
        assertEquals("the look lands on the a2 pawn", 8, scene.hover)
        tap()
        assertEquals(emptyList<String>(), moves)
        lookAt(-3.5f, 0f, 1.5f)    // a3
        tap()
        assertEquals(listOf("a2a3"), moves)
    }

    @Test fun pressHoldAndCarryStillMovesThePiece() {
        frame()
        lookAt(0.5f, 0.8f, 2.5f)
        gaze.pressed = true; frame()
        lookAt(0.5f, 0f, 1.0f); frame()   // carried over e3…
        lookAt(0.5f, 0f, 0.5f); frame()   // …to e4
        gaze.pressed = false; frame()
        assertEquals(listOf("e2e4"), moves)
    }

    @Test fun carryingItBackHomePutsItDown() {
        frame()
        lookAt(0.5f, 0.8f, 2.5f)
        gaze.pressed = true; frame()
        lookAt(0.5f, 0f, 0.5f); frame()   // over e4
        lookAt(0.5f, 0.5f, 2.5f); frame() // and back onto itself
        gaze.pressed = false; frame()
        assertEquals(emptyList<String>(), moves)
    }
}
