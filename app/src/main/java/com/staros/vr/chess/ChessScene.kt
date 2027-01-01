package com.staros.vr.chess

import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLUtils
import com.staros.vr.gl.Mesh
import com.staros.vr.gl.Program
import com.staros.vr.gl.ShaderLib
import com.staros.vr.input.InputRouter
import com.staros.vr.input.Pointer
import com.staros.vr.vr.Mat4
import com.staros.vr.vr.Quat
import com.staros.vr.vr.SceneLayer
import com.staros.vr.vr.Vec3
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The chess table in the scene: board, pieces, shadows and the move marks, and playing on it with
 * hands, gaze or a tap. Everything here runs on the GL thread; the game itself lives on the UI
 * thread and talks to this through [show] (a new [BoardSnapshot]) and the callbacks.
 */
class ChessScene(
    private val lib: () -> ShaderLib,
    /** Runs a block on the UI thread. */
    private val post: (() -> Unit) -> Unit,
) : SceneLayer {
    val layout = BoardLayout()
    @Volatile var visible = true
    @Volatile var theme = ChessTheme.WOOD
    /** The person put a piece down: the move (UCI) and the snapshot it was made on. UI thread. */
    var onMove: ((String, Int) -> Unit)? = null
    /** The hands let go of the board after moving or sizing it. UI thread. */
    var onBoardMoved: (() -> Unit)? = null
    /** Sounds and small events. UI thread. */
    var onEvent: ((Event) -> Unit)? = null
    enum class Event { PICKED, ILLEGAL, PROMOTION }

    @Volatile private var incoming: BoardSnapshot? = null
    private var snap: BoardSnapshot? = null
    private val interaction = BoardInteraction(NoRules)

    // ---- what is drawn
    private class Shown(var square: Int, var piece: Int) {
        var x = 0f; var y = 0f; var z = 0f
        var alpha = 1f
        var fromX = 0f; var fromZ = 0f; var animT = 1f; var hop = 0f
        /** Where a piece let go from the hand starts its way down: height (squares) and turn (world). */
        var fromY = 0f; var fromRot: Quat? = null
    }
    private val shown = ArrayList<Shown>()
    private val ghosts = ArrayList<Shown>() // taken pieces fading out
    private var held: Shown? = null
    private var heldX = 0f; private var heldY = 0f; private var heldZ = 0f
    private var pendingFrom = -1; private var pendingTo = -1; private var pendingTime = 0f
    /** The square under a pointer this frame, or -1 (GL thread; read anywhere). */
    @Volatile var hover = -1; private set
    private var holder = -1   // which pointer holds the piece
    private var near = false  // held by hand closeness (not by ray)
    // A piece taken with a pinch goes wherever the hand goes, turned as the hand turns: its foot (world), its turn
    // (world), and how it sat in the hand when taken (the foot from the pinch, in the hand's frame).
    private val handFoot = Vec3()
    private var handRot = Quat()
    private val grabOffset = Vec3()
    private var grabTurn = Quat()
    private var grabRot = Quat()
    // A piece taken by pointing at it slides over the board under the aim. Drawn towards the face, or held up off the
    // board, it comes into the hand to be looked at ([lifted]); [lift] is how far on its way there it is (0..1).
    private var lifted = false
    private var lift = 0f
    private var takenAt = 0f     // how far the hand was from the eyes when it took it (metres)
    private var handAt = 0f      // how far it is now, smoothed
    private var lostFor = 0f     // seconds the hand holding it has been out of the camera's sight
    private var openFor = 0f     // and, back in sight, seconds its fingers have been open
    // The board itself held by one or two hands (by its frame or the table): which pointers, and their pinches.
    private val boardHands = BoardHands(layout)
    private val boardHolder = intArrayOf(-1, -1)
    private val boardAt = arrayOf(Vec3(), Vec3())
    /** A hand is holding the board (GL thread). */
    val boardHeld get() = boardHands.hands > 0
    private val wasPressed = BooleanArray(3)
    private var dwellSquare = -1; private var dwellTime = 0f
    var dwellProgress = 0f; private set
    private var time = 0f
    private var marksDirty = true

    // ---- GL objects
    private var ready = false
    private var prog: Program? = null
    private var boardProg: Program? = null
    private var shadowProg: Program? = null
    private val pieces = arrayOfNulls<Mesh>(7)
    private var tableMesh: Mesh? = null
    private var tableHeight = -1f
    private var slab: Mesh? = null
    private var quad: Mesh? = null
    private var topTex = 0
    private var marksTex = 0
    private val pendingArt = java.util.concurrent.atomic.AtomicReference<Bitmap?>(null)
    private val model = FloatArray(16)
    private val mvp = FloatArray(16)

    /** The piece in a hand now: its foot and turn in the world (GL thread). */
    fun inHand(): Pair<Vec3, Quat>? = if (held != null && holder >= 0 && (near || lift > 0.5f)) handFoot.copy3() to handRot else null

    /** A new position (UI thread). */
    fun show(s: BoardSnapshot) { incoming = s }

    /** The board's picture, made off the GL thread; uploaded at the next frame (any thread). */
    fun setArt(b: Bitmap) { pendingArt.getAndSet(b)?.recycle() }

    // ================================================================ per frame (input)

    /** Once a frame on the GL thread, before drawing. [floorY] is the floor's height in the world. */
    fun glFrame(dt: Float, input: InputRouter, dwellOn: Boolean, dwellSeconds: Float, floorY: Float) =
        glFrame(dt, input.pointers, input.handsActive, dwellOn, dwellSeconds, floorY)

    /** The same, from the pointers themselves (gaze first, then the hands). */
    fun glFrame(dt: Float, pointers: List<Pointer>, handsActive: Boolean, dwellOn: Boolean, dwellSeconds: Float, floorY: Float) {
        time += dt
        takeSnapshot()
        for (s in shown) if (s.animT < 1f) {
            s.animT = (s.animT + dt / ANIM).coerceAtMost(1f)
            if (s.animT >= 1f) { s.fromRot = null; s.fromY = 0f }
        }
        ghosts.removeAll { it.alpha -= dt / 0.3f; it.alpha <= 0f }
        if (pendingTo >= 0) { pendingTime += dt; if (pendingTime > 3f) cancelPending() }
        ensureTable(floorY)
        if (!visible) { clearPointers(pointers); return }

        var newHover = -1
        val promo = interaction.promotion
        for (k in 0..1) { val h = boardHolder[k]; if (h >= 0) pointers.getOrNull(h)?.pinchPoint?.let { boardAt[k].set(it) } }
        for ((i, p) in pointers.withIndex()) {
            val edge = p.pressed && !wasPressed[i]
            var up = !p.pressed && wasPressed[i]
            wasPressed[i] = p.pressed
            p.sceneT = 0f
            val slot = boardHolder.indexOf(i)
            if (slot >= 0) {
                // Holding the board: nothing else for this hand until it lets go.
                if (!p.active || !p.pressed) letGoBoard(slot)
                continue
            }
            if (!p.active) {
                // A hand lost from view for a blink keeps its piece; gone for longer, the piece goes quietly home.
                if (holder == i) {
                    lostFor += dt
                    if (p.kind == Pointer.Kind.GAZE || lostFor > LOST_S) putDown(interaction.selected)
                }
                continue
            }
            // Back in sight: a moment for its pinch to be read again; fingers still open then, it was let go.
            if (holder == i && lostFor > 0f) {
                if (p.pressed) { lostFor = 0f; openFor = 0f }
                else {
                    openFor += dt
                    if (openFor < BACK_S) continue
                    lostFor = 0f; openFor = 0f; up = true
                }
            }
            if (p.kind == Pointer.Kind.GAZE && handsActive) continue
            val mine = holder == i
            if (p.hoverPanel != null && !mine) continue // a window in front takes it

            if (promo != null) {
                val (pick, t) = promotionAt(p)
                p.sceneT = if (pick != 0) t else if (isOnBoard(p)) rayT(p) ?: 0f else 0f
                // A press on a choice takes it; a press on the board elsewhere puts the pawn back.
                if (edge && (pick != 0 || isOnBoard(p))) handle(interaction.choosePromotion(if (pick != 0) pick else null))
                continue
            }

            val pinch = p.pinchPoint
            val hand = p.kind != Pointer.Kind.GAZE
            // One hand already holds the board: a pinch of the other takes it too (to turn it and size it).
            if (edge && hand && pinch != null && boardHands.hands == 1 && holder != i) { takeBoard(i, pinch, 1f); continue }
            // A hand close to a piece takes it directly.
            if (edge && holder < 0 && hand && pinch != null) {
                val l = layout.toLocal(pinch)
                val sq = pieceNear(l)
                if (sq >= 0) {
                    handle(interaction.press(sq))
                    if (interaction.holding) { holder = i; near = true; startHold(sq); takeInHand(p, pinch) }
                    continue
                }
            }
            // A hand on the board's frame or the table takes hold of the board.
            if (edge && hand && pinch != null && holder != i && atFrame(layout.toLocal(pinch), reach = true)) {
                takeBoard(i, pinch, 1f); continue
            }
            if (mine && near) {
                if (pinch != null) {
                    val turn = p.handTurn ?: grabTurn
                    handFoot.set(pinch + turn.rotate(grabOffset))
                    handRot = (turn * grabTurn.conjugate()).normalized() * grabRot
                }
                val l = layout.toLocal(handFoot)
                heldX = l.x; heldY = l.y; heldZ = l.z
                // Low over the board: it goes on the square under it. Up in the air (looking at it): home again.
                val over = l.y < DROP_HEIGHT && layout.onBoard(l.x, l.z)
                newHover = if (over) layout.squareAt(l.x, l.z) else -1
                if (up) putDown(if (over) newHover else interaction.selected)
                continue
            }

            // Held by pointing, with a hand: over the board it goes where the hand points; drawn to the face, or held
            // up off the board, it is in the hand to be looked at.
            if (mine && hand && pinch != null) { newHover = carry(p, pinch, dt, up); continue }

            // Pointing: at a piece or at the board.
            val hit = aim(p)
            // Pointing at the frame or the table and pinching takes hold of the board from afar.
            if (edge && hand && pinch != null && holder != i && (hit == null || hit.first < 0)) {
                val far = layout.rayHit(p.origin, p.dir)
                val t = layout.rayDistance(p.origin, p.dir)
                if (far != null && t != null && atFrame(far, reach = false)) {
                    val reach = maxOf((pinch - p.origin).length(), 0.05f)
                    takeBoard(i, pinch, (t / reach).coerceIn(1f, 5f))
                    p.sceneT = t
                    continue
                }
            }
            if (hit == null) {
                if (mine && up) drop(if (onHome(p, Float.MAX_VALUE)) interaction.selected else -1)
                continue
            }
            p.sceneT = hit.second
            val sq = hit.first
            newHover = sq
            if (mine) {
                val l = layout.rayHit(p.origin, p.dir)
                if (l != null) { heldX = l.x; heldZ = l.z; heldY = CARRY_HEIGHT }
                // Let go while still on the piece where it stood: that was a click on it, not a carry to the
                // square behind it (the lifted piece is out of the way of the ray, the spot it left is not).
                if (up) drop(if (onHome(p, hit.second)) interaction.selected else sq)
                continue
            }
            if (edge && holder < 0) {
                val e = interaction.press(sq)
                handle(e)
                if (interaction.holding) { holder = i; near = false; startHold(interaction.selected); if (hand && pinch != null) reachFor(p, pinch) }
            }
        }

        when (boardHands.hands) {
            1 -> boardHands.carry(boardAt[0])
            2 -> boardHands.stretch(boardAt[0], boardAt[1])
        }

        // Look and wait (no hands, no buttons): a click on the square under the gaze.
        val g = pointers.first { it.kind == Pointer.Kind.GAZE }
        val gazeSq = if (dwellOn && !handsActive && holder < 0 && g.hoverPanel == null && interaction.promotion == null)
            aim(g)?.first ?: -1 else -1
        val clickable = gazeSq >= 0 && (snap?.rules?.canPick(gazeSq) == true || interaction.targets.contains(gazeSq))
        if (clickable && gazeSq == dwellSquare) {
            dwellTime += dt
            if (dwellTime >= dwellSeconds) {
                dwellTime = 0f
                handle(interaction.press(gazeSq))
                if (interaction.holding) handle(interaction.release(gazeSq))
            }
        } else { dwellSquare = if (clickable) gazeSq else -1; dwellTime = 0f }
        dwellProgress = if (dwellSquare >= 0) (dwellTime / dwellSeconds).coerceIn(0f, 1f) else 0f

        if (newHover != hover) hover = newHover
    }

    private fun clearPointers(pointers: List<Pointer>) {
        for ((i, p) in pointers.withIndex()) { p.sceneT = 0f; wasPressed[i] = p.pressed }
        if (holder >= 0) drop(-1)
        while (boardHands.hands > 0) letGoBoard(0)
        dwellProgress = 0f
    }

    /**
     * Is board-local [l] on the frame round the squares or on the table top just past it (not on the squares)?
     * With [reach], a hand there in person: up to a little above it or below the table's edge.
     */
    private fun atFrame(l: Vec3, reach: Boolean): Boolean {
        val lim = BoardLayout.HALF + BoardLayout.TABLE_REACH
        if (abs(l.x) > lim || abs(l.z) > lim) return false
        if (abs(l.x) < 4f && abs(l.z) < 4f) return false
        return !reach || l.y in -4f..1.5f
    }

    private fun takeBoard(i: Int, at: Vec3, gain: Float) {
        when (boardHands.hands) {
            0 -> { boardHolder[0] = i; boardAt[0].set(at); boardHands.take(at, gain) }
            1 -> { boardHolder[1] = i; boardAt[1].set(at); boardHands.takeSecond(boardAt[0], at) }
            else -> return
        }
        post { onEvent?.invoke(Event.PICKED) }
    }

    private fun letGoBoard(slot: Int) {
        if (boardHands.hands == 2) {
            if (slot == 0) { boardHolder[0] = boardHolder[1]; boardAt[0].set(boardAt[1]) }
            boardHolder[1] = -1
            boardHands.letGoSecond(boardAt[0])
            return
        }
        boardHolder[0] = -1; boardHolder[1] = -1
        boardHands.letGo()
        post { onBoardMoved?.invoke() }
    }

    private fun startHold(sq: Int) {
        held = shown.firstOrNull { it.square == sq }
        heldX = layout.localX(sq); heldZ = layout.localZ(sq); heldY = CARRY_HEIGHT
        lifted = false; lift = 0f; lostFor = 0f; openFor = 0f
        marksDirty = true
        post { onEvent?.invoke(Event.PICKED) }
    }

    /** A pinch took [held]: it stays in the hand just as it was taken. */
    private fun takeInHand(p: Pointer, pinch: Vec3) {
        val h = held ?: return
        val foot = layout.toWorld(h.x, 0f, h.z)
        grabTurn = p.handTurn ?: Quat()
        grabRot = standing(h)
        grabOffset.set(grabTurn.conjugate().rotate(foot - pinch))
        handFoot.set(foot)
        handRot = grabRot
    }

    /** A pinch took [held] by pointing at it: the fingers have it by the head, and it comes to them when drawn in. */
    private fun reachFor(p: Pointer, pinch: Vec3) {
        val h = held ?: return
        grabTurn = p.handTurn ?: Quat()
        grabRot = standing(h)
        grabOffset.set(grabTurn.conjugate().rotate(Vec3(0f, -GRIP * ChessMeshes.height(abs(h.piece)) * layout.square, 0f)))
        takenAt = (pinch - p.origin).length()
        handAt = takenAt
        handFoot.set(layout.toWorld(h.x, heldY, h.z))
        handRot = grabRot
    }

    /** One frame of a piece held by pointing; the square it is over, or -1 while it is being looked at. */
    private fun carry(p: Pointer, pinch: Vec3, dt: Float, up: Boolean): Int {
        val aimed = aim(p)
        val on = layout.rayHit(p.origin, p.dir)
        val over = on != null && layout.onBoard(on.x, on.z)
        handAt += ((pinch - p.origin).length() - handAt) * (1f - kotlin.math.exp(-dt / DRAWN_IN_S))
        // The camera's guess of how far a hand is wavers: only a good way in counts, and it takes as much to undo it.
        lifted = !over || handAt < takenAt * (if (lifted) PUT_BACK else DRAWN_IN)
        lift = (lift + (if (lifted) dt else -dt) / LIFT_S).coerceIn(0f, 1f)
        if (over) { heldX = on!!.x; heldZ = on.z; heldY = CARRY_HEIGHT; p.sceneT = aimed?.second ?: 0f }
        val k = ease(lift)
        val turn = p.handTurn ?: grabTurn
        val inHand = pinch + turn.rotate(grabOffset)
        val onBoard = layout.toWorld(heldX, heldY, heldZ)
        handFoot.set(onBoard + (inHand - onBoard) * k)
        handRot = grabRot.slerp((turn * grabTurn.conjugate()).normalized() * grabRot, k)
        val sq = if (lifted) -1 else aimed?.first ?: -1
        if (up) {
            val home = lifted || (aimed != null && onHome(p, aimed.second))
            val l = layout.toLocal(handFoot)
            heldX = l.x; heldY = l.y; heldZ = l.z
            putDown(if (home) interaction.selected else sq)
        }
        return sq
    }

    /** How a piece stands on the board (knights look at the other side). */
    private fun standing(s: Shown): Quat {
        val faceAway = (s.piece > 0) == layout.whiteNear
        return Quat.axisAngle(0f, 1f, 0f, layout.yaw) * Quat.axisAngle(0f, 1f, 0f, if (faceAway) 0f else PI.toFloat())
    }

    /** Lets go of the piece in the hand onto [sq]; it glides from where the hand was to where it ends up. */
    private fun putDown(sq: Int) {
        val s = held
        val fx = heldX; val fy = heldY; val fz = heldZ; val rot = handRot
        drop(sq)
        if (s != null) { s.fromX = fx; s.fromY = fy; s.fromZ = fz; s.fromRot = rot; s.hop = 0f; s.animT = 0f }
    }

    private fun drop(sq: Int) {
        holder = -1
        handle(interaction.release(sq))
        held = null
        marksDirty = true
    }

    private fun handle(e: BoardInteraction.Effect?) {
        when (e) {
            null -> {}
            is BoardInteraction.Effect.Move -> {
                val s = snap
                val from = Position.square(e.uci.substring(0, 2)); val to = Position.square(e.uci.substring(2, 4))
                if (from == pendingFrom && to == pendingTo) {
                    // The promotion was chosen: the pawn already stands there and becomes the new piece.
                    val type = Piece.type(e.uci[4])
                    shown.firstOrNull { it.square == to }?.let { if (type != 0) it.piece = if (it.piece > 0) type else -type }
                    pendingTime = 0f
                    marksDirty = true
                } else {
                    pendingFrom = from; pendingTo = to; pendingTime = 0f
                    applyPending()
                }
                val seq = s?.seq ?: -1
                post { onMove?.invoke(e.uci, seq) }
            }
            BoardInteraction.Effect.Illegal -> post { onEvent?.invoke(Event.ILLEGAL) }
            is BoardInteraction.Effect.AskPromotion -> {
                // The pawn waits on its new square while the person chooses.
                pendingFrom = e.from; pendingTo = e.to; pendingTime = -60f
                applyPending()
                post { onEvent?.invoke(Event.PROMOTION) }
            }
            is BoardInteraction.Effect.Picked, BoardInteraction.Effect.Cleared -> {
                if (e == BoardInteraction.Effect.Cleared && pendingTo >= 0 && interaction.promotion == null) cancelPending()
            }
        }
        held = if (interaction.holding) shown.firstOrNull { it.square == interaction.selected } else null
        marksDirty = true
    }

    /** Shows the person's move at once, before the game confirms it. */
    private fun applyPending() {
        shown.removeAll { it.square == pendingTo }
        shown.firstOrNull { it.square == pendingFrom }?.let { it.square = pendingTo; it.animT = 1f; place(it) }
        marksDirty = true
    }

    private fun cancelPending() {
        pendingFrom = -1; pendingTo = -1
        snap?.let { rebuild(it, null) }
    }

    private fun takeSnapshot() {
        val s = incoming ?: return
        incoming = null
        val old = snap
        snap = s
        pendingFrom = -1; pendingTo = -1
        val flipped = old != null && old.whiteNear != s.whiteNear
        layout.whiteNear = s.whiteNear
        interaction.rules = s.rules ?: NoRules
        interaction.clear()
        if (holder >= 0) holder = -1
        held = null
        // The next move in this game: it slides there (a move made by hand is already there, but
        // its rook still slides when castling), and a taken piece fades.
        val m = s.move
        val next = old != null && !flipped && s.seq == old.seq + 1 && m != null
        rebuild(s, if (next) m else null)
        if (next && m!!.captured != 0 && (!m.byHand || m.capturedSquare != m.to)) {
            ghosts.add(Shown(m.capturedSquare, m.captured).also { place(it); it.alpha = 0.999f })
        }
        marksDirty = true
    }

    private fun rebuild(s: BoardSnapshot, move: MoveInfo?) {
        // A piece still gliding down from the hand keeps gliding when the game confirms its move.
        val gliding = shown.filter { it.animT < 1f && it.fromRot != null }
        shown.clear()
        for (sq in 0 until 64) {
            val p = s.board[sq]
            if (p == 0) continue
            val sh = Shown(sq, p); place(sh)
            if (move != null && ((sq == move.to && !move.byHand) || (sq == move.rookTo && move.rookFrom >= 0))) {
                val from = if (sq == move.to) move.from else move.rookFrom
                sh.fromX = layout.localX(from); sh.fromZ = layout.localZ(from); sh.animT = 0f
                sh.hop = if (abs(p) == Piece.KNIGHT) 1.2f else 0.35f
            } else gliding.firstOrNull { it.square == sq && it.piece == p }?.let { g ->
                sh.fromX = g.fromX; sh.fromY = g.fromY; sh.fromZ = g.fromZ; sh.fromRot = g.fromRot; sh.animT = g.animT
            }
            shown.add(sh)
        }
    }

    private fun place(s: Shown) { s.x = layout.localX(s.square); s.z = layout.localZ(s.square); s.y = 0f }

    // ================================================================ aiming

    /** The square a pointer aims at (a piece standing on it, or the board under it) and the distance in metres. */
    private fun aim(p: Pointer): Pair<Int, Float>? {
        val o = layout.toLocal(p.origin)
        val d = localDir(p.dir)
        var best = -1; var bestT = Float.MAX_VALUE
        for (s in shown) {
            if (s === held) continue
            val t = PieceHit.enter(o, d, s.x, s.z, abs(s.piece))
            if (t != null && t < bestT) { bestT = t; best = s.square }
        }
        val plane = layout.rayDistance(p.origin, p.dir)
        if (plane != null && plane < bestT) {
            val l = layout.rayHit(p.origin, p.dir)!!
            if (layout.onBoard(l.x, l.z)) { val sq = layout.squareAt(l.x, l.z); return sq to plane }
            return null
        }
        return if (best >= 0) best to bestT else null
    }

    /** Does the ray meet the held piece, as it stood on its own square, before [limit] along the ray? */
    private fun onHome(p: Pointer, limit: Float): Boolean {
        val h = held ?: return false
        val home = h.square
        val t = PieceHit.enter(layout.toLocal(p.origin), localDir(p.dir), layout.localX(home), layout.localZ(home), abs(h.piece))
        return t != null && t <= limit
    }

    private fun isOnBoard(p: Pointer): Boolean {
        val l = layout.rayHit(p.origin, p.dir) ?: return false
        return layout.onBoard(l.x, l.z)
    }

    private fun rayT(p: Pointer) = layout.rayDistance(p.origin, p.dir)

    /** The direction in board units (so distances stay in metres along the ray). */
    private fun localDir(d: Vec3): Vec3 {
        val a = layout.toLocal(layout.center + d)
        val b = layout.toLocal(layout.center)
        return a - b
    }

    /** A piece the person may take within a hand's reach of board-local [l], or -1. */
    private fun pieceNear(l: Vec3): Int {
        val rules = snap?.rules ?: return -1
        var best = -1; var bestD = 0.75f
        for (s in shown) {
            if (!rules.canPick(s.square)) continue
            val h = ChessMeshes.height(abs(s.piece))
            if (l.y < -0.3f || l.y > h + 0.9f) continue
            val dd = sqrt((l.x - s.x) * (l.x - s.x) + (l.z - s.z) * (l.z - s.z))
            if (dd < bestD) { bestD = dd; best = s.square }
        }
        return best
    }

    /** The promotion choice under the pointer (Piece type, or 0) and how far along the ray it is. */
    private fun promotionAt(p: Pointer): Pair<Int, Float> {
        val (_, to) = interaction.promotion ?: return 0 to 0f
        val o = layout.toLocal(p.origin); val d = localDir(p.dir)
        for ((k, type) in PROMOTIONS.withIndex()) {
            val c = promotionSpot(to, k)
            val cx = c.x - o.x; val cy = c.y + 0.55f - o.y; val cz = c.z - o.z
            val t = (cx * d.x + cy * d.y + cz * d.z) / (d.x * d.x + d.y * d.y + d.z * d.z)
            if (t <= 0f) continue
            val px = o.x + d.x * t - c.x; val py = o.y + d.y * t - (c.y + 0.55f); val pz = o.z + d.z * t - c.z
            if (px * px + py * py + pz * pz < 0.5f * 0.5f) return type to t
        }
        return 0 to 0f
    }

    private fun promotionSpot(to: Int, k: Int): Vec3 {
        val x = layout.localX(to); val z = layout.localZ(to)
        // In a row across the board, kept on it.
        val start = (x - 1.6f).coerceIn(-3.6f, 3.6f - 3.3f)
        return Vec3(start + k * 1.1f, 1.4f, z.coerceIn(-3.2f, 3.2f))
    }

    // ================================================================ drawing

    override fun glDraw(viewProj: FloatArray, eye: Vec3, dim: Float, light: FloatArray) {
        if (!visible) return
        if (!ready) initGl()
        uploadArt()
        if (marksDirty) uploadMarks()
        val pr = prog ?: return
        val sq = layout.square
        val q = Quat.axisAngle(0f, 1f, 0f, layout.yaw)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDepthMask(true)

        // Table and the board's sides.
        pr.use()
        pr.f3("uEye", eye.x, eye.y, eye.z)
        pr.f3("uLight", light[0], light[1], light[2])
        pr.f1("uFade", dim)
        pr.f1("uAlpha", 1f)
        pr.f3("uGlow", 0f, 0f, 0f)
        val fr = theme.frame
        material(pr, floatArrayOf(0.34f, 0.21f, 0.12f), floatArrayOf(0.22f, 0.13f, 0.07f), 1, 0.25f, 30f, 3.3f)
        tableMesh?.let { drawMesh(pr, it, viewProj, layout.toWorld(0f, -SLAB, 0f), q, sq) }
        material(pr, fr, floatArrayOf(fr[0] * 0.7f, fr[1] * 0.7f, fr[2] * 0.7f), if (theme == ChessTheme.WOOD) 1 else 2, 0.3f, 40f, 9.1f)
        // Held by the hands: the frame lights up a little.
        if (boardHeld) pr.f3("uGlow", GLOW_HOVER[0], GLOW_HOVER[1], GLOW_HOVER[2])
        slab?.let { drawMesh(pr, it, viewProj, layout.toWorld(0f, 0f, 0f), q, sq) }
        pr.f3("uGlow", 0f, 0f, 0f)

        // The top with its marks.
        boardProg?.let { bp ->
            bp.use()
            val rot = q * Quat.axisAngle(1f, 0f, 0f, (-PI / 2).toFloat())
            Mat4.trs(model, layout.toWorld(0f, 0.002f, 0f), rot, 2 * BoardLayout.HALF * sq, 2 * BoardLayout.HALF * sq, 1f)
            Mat4.mul(mvp, viewProj, model)
            bp.mat4("uMvp", mvp)
            bp.f1("uHalf", BoardLayout.HALF)
            bp.f3("uLight", light[0], light[1], light[2])
            bp.f1("uFade", dim)
            bp.f1("uFlip", if (layout.whiteNear) 0f else 1f)
            if (hover >= 0) bp.f2("uHover", (hover % 8).toFloat(), (hover / 8).toFloat()) else bp.f2("uHover", -1f, -1f)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, topTex); bp.i1("uTex", 0)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE1); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, marksTex); bp.i1("uMarks", 1)
            quad?.draw()
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        }

        // Soft shadows: the board on the table, each piece on the board.
        shadowProg?.let { sp ->
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            GLES30.glDepthMask(false)
            sp.use()
            sp.f1("uSquare", 1f)
            shadowQuad(sp, viewProj, q, 0.25f, -SLAB + 0.004f, 0.35f, 2 * BoardLayout.HALF * 1.22f, 0.55f * dim)
            sp.f1("uSquare", 0f)
            for (s in shown) {
                val (x, y, z) = posOf(s)
                // No shadow on the board for a piece held up high or away from it.
                if (y > 8f || !layout.onBoard(x, z)) continue
                val r = ChessMeshes.baseRadius(abs(s.piece)) * (2.5f + y * 0.6f)
                shadowQuad(sp, viewProj, q, x + 0.08f + y * 0.12f, 0.006f, z - 0.1f - y * 0.15f, r, (0.55f / (1f + y)) * dim * s.alpha)
            }
            GLES30.glDepthMask(true)
            GLES30.glDisable(GLES30.GL_BLEND)
        }

        // Pieces.
        pr.use()
        val selected = interaction.selected
        for (s in shown) drawPiece(pr, viewProj, q, s, if (s.square == selected) GLOW_SELECTED else if (s.square == hover && snap?.rules?.canPick(s.square) == true) GLOW_HOVER else null)
        if (ghosts.isNotEmpty()) {
            GLES30.glEnable(GLES30.GL_BLEND); GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            for (s in ghosts) drawPiece(pr, viewProj, q, s, null)
            GLES30.glDisable(GLES30.GL_BLEND)
        }
        interaction.promotion?.let { (from, to) ->
            val white = (snap?.board?.get(from) ?: 1) > 0
            for ((k, type) in PROMOTIONS.withIndex()) {
                val c = promotionSpot(to, k)
                val bob = 0.06f * sin(time * 3f + k)
                val ghost = Shown(-1, if (white) type else -type).apply { x = c.x; y = c.y + bob; z = c.z }
                drawPiece(pr, viewProj, Quat.axisAngle(0f, 1f, 0f, layout.yaw + time * 0.8f), ghost, GLOW_HOVER, upright = true)
            }
        }
    }

    private fun drawPiece(pr: Program, viewProj: FloatArray, q: Quat, s: Shown, glow: FloatArray?, upright: Boolean = false) {
        val type = abs(s.piece)
        val mesh = pieces[type] ?: return
        val white = s.piece > 0
        val t = theme
        material(pr, if (white) t.whiteBase else t.blackBase, if (white) t.whiteGrain else t.blackGrain, t.pattern, t.spec, t.shine,
            type * 1.7f + if (white) 0f else 11f)
        pr.f1("uAlpha", s.alpha)
        if (glow != null) pr.f3("uGlow", glow[0], glow[1], glow[2]) else pr.f3("uGlow", 0f, 0f, 0f)
        if (s === held && holder >= 0 && (near || lift > 0f)) {
            // In the hand: exactly where the hand has it, turned with it.
            drawMesh(pr, mesh, viewProj, handFoot, handRot, layout.square)
            pr.f1("uAlpha", 1f)
            return
        }
        val (x, y, z) = if (upright) Triple(s.x, s.y, s.z) else posOf(s)
        // Knights look at the other side.
        val faceAway = white == layout.whiteNear
        var rot = if (upright) q else q * Quat.axisAngle(0f, 1f, 0f, if (faceAway) 0f else PI.toFloat())
        val from = s.fromRot
        if (!upright && from != null && s.animT < 1f) rot = from.slerp(rot, ease(s.animT))
        drawMesh(pr, mesh, viewProj, layout.toWorld(x, y, z), rot, layout.square)
        pr.f1("uAlpha", 1f)
    }

    private fun posOf(s: Shown): Triple<Float, Float, Float> {
        if (s === held) {
            if (!near && lift > 0f && holder >= 0) { val l = layout.toLocal(handFoot); return Triple(l.x, l.y, l.z) }
            return Triple(heldX, heldY, heldZ)
        }
        if (s.animT < 1f) {
            val k = ease(s.animT)
            val x = s.fromX + (s.x - s.fromX) * k
            val z = s.fromZ + (s.z - s.fromZ) * k
            return Triple(x, s.fromY * (1f - k) + s.hop * sin(PI.toFloat() * k), z)
        }
        if (s.alpha < 1f) return Triple(s.x, -(1f - s.alpha) * 0.4f, s.z)
        return Triple(s.x, s.y, s.z)
    }

    private fun ease(t: Float): Float { val u = t.coerceIn(0f, 1f); return u * u * (3 - 2 * u) }

    private fun material(pr: Program, base: FloatArray, base2: FloatArray, pattern: Int, spec: Float, shine: Float, seed: Float) {
        pr.f3("uBase", base[0], base[1], base[2])
        pr.f3("uBase2", base2[0], base2[1], base2[2])
        pr.i1("uPattern", pattern)
        pr.f1("uSpec", spec)
        pr.f1("uShine", shine)
        pr.f1("uSeed", seed)
    }

    private fun drawMesh(pr: Program, mesh: Mesh, viewProj: FloatArray, at: Vec3, q: Quat, scale: Float) {
        Mat4.trs(model, at, q, scale, scale, scale)
        Mat4.mul(mvp, viewProj, model)
        pr.mat4("uMvp", mvp)
        pr.mat4("uModel", model)
        mesh.draw()
    }

    private fun shadowQuad(sp: Program, viewProj: FloatArray, q: Quat, x: Float, y: Float, z: Float, size: Float, strength: Float) {
        if (strength <= 0.005f) return
        val rot = q * Quat.axisAngle(1f, 0f, 0f, (-PI / 2).toFloat())
        val s = size * layout.square
        Mat4.trs(model, layout.toWorld(x, y, z), rot, s, s, 1f)
        Mat4.mul(mvp, viewProj, model)
        sp.mat4("uMvp", mvp)
        sp.f1("uStrength", strength)
        quad?.draw()
    }

    // ================================================================ GL resources

    private fun initGl() {
        val l = lib()
        prog = l.program("chess", listOf("chess.vert"), listOf("common.glsl", "chess.frag"))
        boardProg = l.program("chessboard", listOf("chessquad.vert"), listOf("chessboard.frag"))
        shadowProg = l.program("chessshadow", listOf("chessquad.vert"), listOf("chessshadow.frag"))
        for (t in Piece.PAWN..Piece.KING) pieces[t] = mesh(ChessMeshes.piece(t))
        slab = mesh(ChessMeshes.boardSlab(BoardLayout.HALF, SLAB))
        quad = Mesh.quad()
        topTex = texture(GLES30.GL_LINEAR_MIPMAP_LINEAR, GLES30.GL_LINEAR)
        // Until the picture is made: plain mid brown.
        val plain = Bitmap.createBitmap(intArrayOf(0xFF6B4A30.toInt()), 1, 1, Bitmap.Config.ARGB_8888)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, plain, 0)
        plain.recycle()
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        marksTex = texture(GLES30.GL_NEAREST, GLES30.GL_NEAREST)
        ready = true
        marksDirty = true
    }

    private fun mesh(v: FloatArray) = Mesh(v, ChessMeshes.STRIDE, listOf(0 to 3, 1 to 3))

    private fun texture(minF: Int, magF: Int): Int {
        val id = IntArray(1)
        GLES30.glGenTextures(1, id, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id[0])
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, minF)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, magF)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        return id[0]
    }

    private fun uploadArt() {
        val b = pendingArt.getAndSet(null) ?: return
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, topTex)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, b, 0)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        b.recycle()
    }

    private fun uploadMarks() {
        marksDirty = false
        val m = ByteArray(64 * 4)
        fun mark(sq: Int, kind: Int) { if (sq in 0..63) m[sq * 4] = kind.toByte() }
        val s = snap
        if (s != null) {
            if (pendingTo >= 0) { mark(pendingFrom, 1); mark(pendingTo, 1) } else { mark(s.lastFrom, 1); mark(s.lastTo, 1) }
            if (pendingTo < 0) mark(s.checkSquare, 5)
        }
        val sel = interaction.selected
        if (sel >= 0) {
            mark(sel, 2)
            for (t in interaction.targets) mark(t, if (s != null && s.board[t] != 0) 4 else 3)
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, marksTex)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, 8, 8, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.wrap(m))
    }

    /** The table reaches the floor: rebuilt when the board moves up or down a lot. */
    private fun ensureTable(floorY: Float) {
        if (!ready) return
        val h = ((layout.center.y - floorY) / layout.square - SLAB).coerceIn(6f, 30f)
        if (tableMesh != null && abs(h - tableHeight) < 0.5f) return
        tableMesh?.release()
        tableMesh = mesh(ChessMeshes.table(6.8f, h))
        tableHeight = h
    }

    override fun glRelease() {
        prog?.release(); boardProg?.release(); shadowProg?.release()
        prog = null; boardProg = null; shadowProg = null
        for (i in pieces.indices) { pieces[i]?.release(); pieces[i] = null }
        tableMesh?.release(); tableMesh = null; slab?.release(); slab = null; quad?.release(); quad = null
        if (topTex != 0) GLES30.glDeleteTextures(2, intArrayOf(topTex, marksTex), 0)
        topTex = 0; marksTex = 0
        pendingArt.getAndSet(null)?.recycle()
        ready = false
    }

    private object NoRules : BoardRules {
        override fun canPick(sq: Int) = false
        override fun targets(sq: Int) = IntArray(0)
        override fun needsPromotion(from: Int, to: Int) = false
    }

    companion object {
        /** The board's thickness, in squares. */
        const val SLAB = 0.45f
        const val ANIM = 0.32f
        /** A piece let go from the hand lower than this (squares) over the board goes on the square under it. */
        const val DROP_HEIGHT = 2.5f
        /** How high (squares) a piece carried by pointing floats over the board. */
        const val CARRY_HEIGHT = 0.7f
        /** Where the fingers have a piece taken by pointing: this far up it. */
        const val GRIP = 0.75f
        /** Drawn in to this share of the way it was taken at, a piece comes into the hand; past the other, it goes back. */
        const val DRAWN_IN = 0.75f
        const val PUT_BACK = 0.87f
        private const val DRAWN_IN_S = 0.10f
        /** Seconds from the board into the hand. */
        const val LIFT_S = 0.25f
        /** A hand out of sight this long (seconds) lets its piece go; back in sight, this long open does. */
        const val LOST_S = 0.8f
        const val BACK_S = 0.12f
        private val PROMOTIONS = intArrayOf(Piece.QUEEN, Piece.ROOK, Piece.BISHOP, Piece.KNIGHT)
        private val GLOW_SELECTED = floatArrayOf(0.10f, 0.45f, 0.25f)
        private val GLOW_HOVER = floatArrayOf(0.12f, 0.22f, 0.30f)
    }
}
