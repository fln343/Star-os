package com.staros.vr.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

/**
 * Colours and small builders for Star OS's own screens: frosted glass you can see the room
 * through, white text, and a soft blue glow on what is chosen.
 */
object Ui {
    /** A window: frosted glass you see the room through, a little lighter at the top. */
    // The approved look: white over the blurred place (frosted in VR), a soft light edge.
    const val BG = 0x4F5C5D67
    const val BAR = 0x648E8F96
    /** Cards and bars that float on the place on their own (the dock). */
    const val GLASS = 0x24FFFFFF
    const val GLASS_TOP = 0x4DFFFFFF
    const val GLASS_EDGE = 0x57FFFFFF
    /** The edge of a window's glass. */
    const val WIN_EDGE = 0x61FFFFFF
    /** Round buttons and menus over a window: a little more solid so they read on any page. */
    const val MENU = 0xB8626470.toInt()
    const val MENU_TOP = 0xC27A7C88.toInt()
    const val MENU_HOVER = 0xD9909299.toInt()
    /** A sheet that opens over a page (an app's options): frosted, nearly solid, to read easily. */
    const val SHEET = 0xF0484951.toInt()
    const val SHEET_TOP = 0xF25E5F68.toInt()
    /** A card on a window (the home page's cards, a settings row). */
    const val CARD = 0x1AFFFFFF
    const val CARD_EDGE = 0x29FFFFFF
    const val CARD_HOVER = 0x2EFFFFFF
    const val CARD_PRESS = 0x4DFFFFFF
    const val TEXT = 0xFFFFFFFF.toInt()
    const val TEXT2 = 0xE6FFFFFF.toInt()
    const val ACCENT = 0xFF8FB4FF.toInt()
    const val ACCENT_BG = 0x665A82F0
    const val GLOW_A = 0xD96E96FF.toInt()
    const val GLOW_B = 0xBF3C5FE6.toInt()
    const val GLOW_EDGE = 0xB3AAC8FF.toInt()
    const val LINE = 0x2EFFFFFF
    const val DANGER = 0xFFFF7A7A.toInt()
    const val OK = 0xFF7BE0A5.toInt()
    /** Text on a light chip. */
    const val INK = 0xFF121633.toInt()

    val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
}

/**
 * The app's font: IBM Plex Sans Arabic, picked by the owner (bundled so every phone shows the
 * same letters; OFL-1.1, see licenses/). It has Latin letters too, so "Star VR" matches.
 */
object Fonts {
    const val REGULAR = "fonts/IBMPlexSansArabic-Regular.ttf"
    const val BOLD = "fonts/IBMPlexSansArabic-Bold.ttf"
    @Volatile private var regular: Typeface? = null
    @Volatile private var bold: Typeface? = null

    fun get(ctx: Context, isBold: Boolean): Typeface {
        val have = if (isBold) bold else regular
        if (have != null) return have
        val t = try {
            Typeface.createFromAsset(ctx.assets, if (isBold) BOLD else REGULAR)
        } catch (_: Throwable) {
            if (isBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        if (isBold) bold = t else regular = t
        return t
    }
}

fun Context.dp(v: Number): Int = (v.toFloat() * resources.displayMetrics.density + 0.5f).toInt()
fun View.dp(v: Number): Int = context.dp(v)

fun round(color: Int, radius: Float, strokeW: Int = 0, strokeColor: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        setColor(color); cornerRadius = radius
        if (strokeW > 0) setStroke(strokeW, strokeColor)
    }

/** Navy glass: a slightly lighter top, a thin light edge. */
fun Context.glass(radiusDp: Float, color: Int = Ui.GLASS, top: Int = Ui.GLASS_TOP): GradientDrawable =
    GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, color)).apply {
        cornerRadius = dp(radiusDp).toFloat()
        setStroke(dp(1), Ui.GLASS_EDGE)
    }

/** The blue glow of a chosen item (the home tab, the menu page you are on, a primary button). */
fun Context.glowFill(radiusDp: Float): GradientDrawable =
    GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Ui.GLOW_A, Ui.GLOW_B)).apply {
        cornerRadius = dp(radiusDp).toFloat()
        setStroke(dp(1.5f), Ui.GLOW_EDGE)
    }

/**
 * Background that lights up under the pointer, darkens when pressed, glows blue when chosen
 * ([selected] null) or takes the [selected] colour, and rings when D-pad focused.
 */
fun Context.pressable(radiusDp: Float = 14f, normal: Int = Ui.CARD, hover: Int = Ui.CARD_HOVER,
                      pressed: Int = Ui.CARD_PRESS, selected: Int? = null): Drawable {
    val r = dp(radiusDp).toFloat()
    val chosen = { if (selected == null) glowFill(radiusDp) else round(selected, r) }
    return StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), round(pressed, r))
        addState(intArrayOf(android.R.attr.state_selected), chosen())
        addState(intArrayOf(android.R.attr.state_hovered), round(hover, r))
        addState(intArrayOf(android.R.attr.state_focused), round(hover, r, dp(2), Ui.TEXT))
        addState(intArrayOf(), round(normal, r))
    }
}

fun Context.label(text: CharSequence = "", sp: Float = 16f, color: Int = Ui.TEXT, bold: Boolean = false,
                  lines: Int = 1, gravity: Int = Gravity.START or Gravity.CENTER_VERTICAL): TextView =
    TextView(this).apply {
        this.text = text
        textSize = sp
        setTextColor(color)
        typeface = Fonts.get(this@label, bold)
        if (lines > 0) { maxLines = lines; ellipsize = TextUtils.TruncateAt.END }
        this.gravity = gravity
        includeFontPadding = true
        // White text gets the soft shadow of the approved look, so it reads on any place.
        if (Color.alpha(color) > 128 && Color.luminance(color) > 0.6f) setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), 0x59000000)
    }

fun Context.glyphView(kind: Glyph.Kind, sizeDp: Int, color: Int = Ui.TEXT): ImageView =
    ImageView(this).apply {
        setImageDrawable(Glyph(kind, color))
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        scaleType = ImageView.ScaleType.FIT_CENTER
    }

/** Round icon button (window bars, toolbars). */
@SuppressLint("ClickableViewAccessibility")
fun Context.iconButton(kind: Glyph.Kind, desc: String, sizeDp: Int = 44, iconDp: Int = 24, onClick: () -> Unit): FrameLayout =
    FrameLayout(this).apply {
        background = pressable(sizeDp / 2f, normal = Color.TRANSPARENT)
        isClickable = true; isFocusable = true
        contentDescription = desc
        val iv = ImageView(context).apply { setImageDrawable(Glyph(kind)) }
        addView(iv, FrameLayout.LayoutParams(dp(iconDp), dp(iconDp), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        setOnClickListener { onClick() }
    }

/** Pill button with text and an optional icon. */
fun Context.pill(text: String, kind: Glyph.Kind? = null, primary: Boolean = false, onClick: () -> Unit): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(dp(22), 0, dp(22), 0)
        background = if (primary) primaryBackground(27f) else pressable(27f)
        isClickable = true; isFocusable = true
        val fg = Ui.TEXT
        if (kind != null) addView(ImageView(context).apply { setImageDrawable(Glyph(kind, fg)) },
            LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(10) })
        addView(label(text, 18f, fg, bold = primary))
        layoutParams = LinearLayout.LayoutParams(Ui.WRAP, dp(54))
        setOnClickListener { onClick() }
    }

/** A primary button: always the blue glow, brighter under the pointer. */
fun Context.primaryBackground(radiusDp: Float): Drawable = StateListDrawable().apply {
    val r = dp(radiusDp).toFloat()
    addState(intArrayOf(android.R.attr.state_pressed), round(0xFF3C5FE6.toInt(), r, dp(1.5f), Ui.GLOW_EDGE))
    addState(intArrayOf(android.R.attr.state_hovered), GradientDrawable(GradientDrawable.Orientation.TL_BR,
        intArrayOf(0xFF86A8FF.toInt(), 0xF04C6EF0.toInt())).apply { cornerRadius = r; setStroke(dp(1.5f), 0xFFD6E4FF.toInt()) })
    addState(intArrayOf(android.R.attr.state_focused), round(Ui.GLOW_A, r, dp(2), Ui.TEXT))
    addState(intArrayOf(), glowFill(radiusDp))
}

fun Context.vbox(spacingDp: Int = 0, block: LinearLayout.() -> Unit = {}): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        if (spacingDp > 0) { dividerDrawable = spacer(spacingDp); showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE }
        block()
    }

fun Context.hbox(spacingDp: Int = 0, block: LinearLayout.() -> Unit = {}): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        // Gaps as start margins, not dividers: Android lays dividers out on the wrong side in
        // right-to-left rows (the row shifts and its last item is cut off).
        if (spacingDp > 0) {
            val gap = dp(spacingDp)
            val row = this
            setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
                override fun onChildViewAdded(parent: View?, child: View?) = rowGaps(row, gap)
                override fun onChildViewRemoved(parent: View?, child: View?) { row.post { rowGaps(row, gap) } }
            })
        }
        block()
    }

/** First child flush with the start, every later one [gap] after the one before it. */
internal fun rowGaps(row: LinearLayout, gap: Int) {
    for (i in 0 until row.childCount) {
        val c = row.getChildAt(i)
        val lp = c.layoutParams as? ViewGroup.MarginLayoutParams ?: continue
        val want = if (i == 0) 0 else gap
        if (lp.marginStart != want) { lp.marginStart = want; c.layoutParams = lp }
    }
}

fun Context.spacer(sizeDp: Int): Drawable = GradientDrawable().apply { setSize(dp(sizeDp), dp(sizeDp)); setColor(Color.TRANSPARENT) }

fun Context.scroll(child: View): ScrollView = ScrollView(this).apply {
    isVerticalScrollBarEnabled = true
    isScrollbarFadingEnabled = true
    overScrollMode = View.OVER_SCROLL_NEVER
    addView(child, ViewGroup.LayoutParams(Ui.MATCH, Ui.WRAP))
}

fun lp(w: Int, h: Int, weight: Float = 0f, block: LinearLayout.LayoutParams.() -> Unit = {}) =
    LinearLayout.LayoutParams(w, h, weight).apply(block)

/**
 * A slider that holds on: press on it and move right or left, and the knob comes to your hand and follows it until
 * you let go (a press without moving puts it where you pressed). A plain slider in a scrolling page waits to see
 * which way you move, and the hand's small up-and-down shake made the page scroll instead; this one tells the page
 * to keep out from the first touch.
 */
class HoldSlider(context: Context) : SeekBar(context) {
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        if (isEnabled && event.actionMasked == android.view.MotionEvent.ACTION_DOWN) parent?.requestDisallowInterceptTouchEvent(true)
        return super.onTouchEvent(event)
    }
}

fun Context.slider(max: Int, value: Int, onChange: (Int) -> Unit): SeekBar = HoldSlider(this).apply {
    this.max = max
    progress = value
    // The approved look: a light line and a white round knob (big, easy to see and take).
    progressTintList = ColorStateList.valueOf(0xE6FFFFFF.toInt())
    progressBackgroundTintList = ColorStateList.valueOf(0x4DFFFFFF)
    thumb = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(0xFFFFFFFF.toInt())
        setStroke(dp(1), 0x26000000)
        setSize(dp(36), dp(36))
    }
    thumbTintList = null
    // A tall strip to press, not just the thin line.
    setPadding(dp(20), dp(22), dp(20), dp(22))
    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) onChange(p) }
        override fun onStartTrackingTouch(s: SeekBar?) {}
        override fun onStopTrackingTouch(s: SeekBar?) {}
    })
}

/** On/off switch drawn as a pill (no Material dependency). */
class Toggle(context: Context, on: Boolean, private val onChange: (Boolean) -> Unit) : FrameLayout(context) {
    var on = on
        private set
    private val knob = View(context)

    init {
        isClickable = true; isFocusable = true
        layoutParams = LinearLayout.LayoutParams(dp(62), dp(36))
        addView(knob, LayoutParams(dp(28), dp(28), Gravity.CENTER_VERTICAL))
        knob.background = round(0xFFFFFFFF.toInt(), dp(14).toFloat(), dp(1), 0x1F000000)
        render(false)
        setOnClickListener { set(!this.on, true) }
    }

    fun set(v: Boolean, notify: Boolean) {
        on = v; render(true); if (notify) onChange(v)
    }

    private fun render(animate: Boolean) {
        // The approved look: a blue pill when on, a faint one when off, a white knob.
        background = if (on) GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFF3F6FE8.toInt(), 0xFF5A8CFF.toInt())).apply {
            cornerRadius = dp(18).toFloat()
        } else round(0x40FFFFFF, dp(18).toFloat(), dp(1), 0x29FFFFFF)
        // RTL aware: "on" sits at the end side.
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val end = (dp(62) - dp(28) - dp(4)).toFloat()
        val x = if (on != rtl) end else dp(4).toFloat()
        if (animate) knob.animate().translationX(x).setDuration(140).start() else knob.translationX = x
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (changed) render(false)
    }
}

/** A row of choices where one is selected (used instead of dropdowns, which cannot show in VR). */
class Choices(context: Context, private val labels: List<String>, selected: Int, private val onPick: (Int) -> Unit) : LinearLayout(context) {
    private val items = ArrayList<TextView>()
    var selected = selected
        private set

    init {
        orientation = HORIZONTAL
        // The approved look: a faint glass track, the chosen one a white pill with dark bold words.
        background = round(0x1FFFFFFF, dp(24).toFloat(), dp(1), 0x29FFFFFF)
        setPadding(dp(4), dp(4), dp(4), dp(4))
        labels.forEachIndexed { i, s ->
            val t = context.label(s, 16f, gravity = Gravity.CENTER).apply {
                setPadding(dp(18), 0, dp(18), 0)
                background = context.pressable(20f, normal = Color.TRANSPARENT, selected = 0xF7FFFFFF.toInt())
                isClickable = true; isFocusable = true
                setOnClickListener { pick(i, true) }
            }
            items.add(t)
            addView(t, LayoutParams(Ui.WRAP, dp(40)))
        }
        pick(selected, false)
    }

    fun pick(i: Int, notify: Boolean) {
        selected = i
        items.forEachIndexed { k, t ->
            t.isSelected = k == i
            t.setTextColor(if (k == i) 0xFF15171D.toInt() else Ui.TEXT)
            t.typeface = Fonts.get(context, k == i)
        }
        if (notify) onPick(i)
    }
}
