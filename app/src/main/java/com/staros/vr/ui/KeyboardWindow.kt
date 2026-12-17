package com.staros.vr.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.staros.vr.R
import com.staros.vr.StarSystem
import com.staros.vr.VrWindow
import com.staros.vr.panel.Panel
import com.staros.vr.panel.PanelGeometry
import com.staros.vr.vr.VrMath

/** Something the VR keyboard can type into (a web page field, a search box). */
interface TextTarget {
    fun insert(text: String)
    fun backspace()
    fun enter()
    val hint: String get() = ""
}

/**
 * The VR keyboard: Arabic / English / symbols. It is a normal window, so it can be grabbed,
 * moved anywhere, resized, and it remembers where you left it (relative to the window you type
 * into). Pops up by itself when a text field is selected.
 */
class KeyboardWindow(private val sys: StarSystem) {
    private val ctx = sys.ui
    var target: TextTarget? = null
        private set
    var isShowing = false
        private set
    private val keys = LinearLayout(ctx)
    private val hintView = ctx.label("", 16f, Ui.TEXT2)
    private var lang = if (sys.settings.kbLang == "en") "en" else "ar"
    private var page = Page.LETTERS
    private var shift = false
    private var nearPanel: Panel? = null
    val window: VrWindow

    private enum class Page { LETTERS, SYMBOLS, EMOJI }
    private var emojiCat = EmojiSet.Cat.SMILEYS
    private var emojiPage = 0
    /** Each category's emoji that this phone's font can draw (older phones lack the newest). */
    private val drawable = HashMap<EmojiSet.Cat, List<String>>()
    private val emojiPaint = android.graphics.Paint()

    private fun emojiOf(c: EmojiSet.Cat): List<String> =
        if (c == EmojiSet.Cat.RECENT) EmojiSet.decode(sys.settings.recentEmoji).filter { canDraw(it) }
        else drawable.getOrPut(c) { EmojiSet.of(c).filter { canDraw(it) } }

    private fun canDraw(e: String) = try { emojiPaint.hasGlyph(e) } catch (_: Throwable) { false }

    init {
        val frame = WindowFrame(ctx, ctx.getString(R.string.kb_title), focusable = false)
        val root = ctx.vbox {
            setPadding(dp(14), dp(6), dp(14), dp(14))
            addView(hintView, lp(Ui.MATCH, dp(30)))
            addView(keys, lp(Ui.MATCH, 0, 1f))
        }
        keys.orientation = LinearLayout.VERTICAL
        keys.layoutDirection = View.LAYOUT_DIRECTION_LTR
        frame.content.addView(root)
        window = sys.open(Panel.Kind.KEYBOARD, frame, 900, 400,
            PanelGeometry(distance = DISTANCE, width = WIDTH * minOf(sys.uiScale, StarSystem.KEYBOARD_MAX_SCALE), aspect = 400f / 900f, pitch = -0.5f), visible = false)
        window.frame = frame
        // Closing the keyboard only hides it.
        frame.actions = window.actions { hide() }
        sys.gl { window.panel.cornerRadius = 0.02f }
        // The keys are made on first use: building them costs startup time for a hidden window.
    }

    private var built = false

    companion object {
        /** Where the keyboard is: within reach, a little below your eyes, so your fingertips type on it. */
        const val DISTANCE = 0.42f
        /** Its width there (as big to the eye as before). */
        const val WIDTH = 0.32f
        private const val EMOJI_ROWS = 3
        private const val EMOJI_COLS = 10
        private const val EMOJI_PER_PAGE = EMOJI_ROWS * EMOJI_COLS
    }

    private fun build() {
        built = true
        keys.removeAllViews()
        val rows: List<List<String>> = when {
            page == Page.EMOJI -> {
                val list = emojiOf(emojiCat)
                val shown = EmojiSet.page(list, emojiPage, EMOJI_PER_PAGE)
                (0 until EMOJI_ROWS).map { r -> (0 until EMOJI_COLS).map { c -> shown.getOrElse(r * EMOJI_COLS + c) { "" } } } +
                    listOf(listOf("ABC", "PREV") + EmojiSet.Cat.values().map { "CAT:${it.name}" } + listOf("NEXT", "⌫"))
            }
            page == Page.SYMBOLS -> listOf(
                "1 2 3 4 5 6 7 8 9 0".split(" "),
                "@ # $ % & - + ( ) /".split(" "),
                listOf("*", "\"", "'", ":", ";", "!", "?", "=", "_", "⌫"),
                listOf("ABC", "🌐", "EMOJI", "،", " ", ".com", ".", "⏎"),
            )
            lang == "ar" -> listOf(
                "ض ص ث ق ف غ ع ه خ ح ج د".split(" "),
                "ش س ي ب ل ا ت ن م ك ط".split(" "),
                "ذ ئ ء ؤ ر ى ة و ز ظ ⌫".split(" "),
                listOf("١٢٣", "🌐", "EMOJI", "أ", " ", "إ", "آ", "⏎"),
            )
            else -> listOf(
                "q w e r t y u i o p".split(" ").map { if (shift) it.uppercase() else it },
                "a s d f g h j k l".split(" ").map { if (shift) it.uppercase() else it },
                listOf("⇧") + "z x c v b n m".split(" ").map { if (shift) it.uppercase() else it } + listOf("⌫"),
                listOf("123", "🌐", "EMOJI", ",", " ", ".", "@", "⏎"),
            )
        }
        for (row in rows) {
            val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            for (k in row) r.addView(key(k), lp(0, Ui.MATCH, weight(k)) { val m = ctx.dp(3); setMargins(m, m, m, m) })
            keys.addView(r, lp(Ui.MATCH, 0, 1f))
        }
        hintView.text = target?.hint ?: ""
    }

    private fun weight(k: String) = when (k) { " " -> 4.2f; "⏎", "⌫", "⇧", "123", "١٢٣", "ABC" -> 1.5f; ".com" -> 1.3f; else -> 1f }

    /** What a key shows: its text, or for the emoji page's own keys a category's emoji or "أب". */
    private fun shows(k: String): String = when {
        k == "ABC" && page == Page.EMOJI && lang == "ar" -> "أب"
        k.startsWith("CAT:") -> EmojiSet.Cat.valueOf(k.removePrefix("CAT:")).icon
        else -> k
    }

    @SuppressLint("SetTextI18n")
    private fun key(k: String): View {
        val glyph = when (k) {
            "⌫" -> Glyph.Kind.BACKSPACE; "⏎" -> Glyph.Kind.ENTER; "⇧" -> Glyph.Kind.SHIFT
            "🌐" -> Glyph.Kind.LANG; " " -> Glyph.Kind.SPACE; "EMOJI" -> Glyph.Kind.SMILE
            "PREV" -> Glyph.Kind.BACK; "NEXT" -> Glyph.Kind.FORWARD; else -> null
        }
        if (k.isEmpty()) return View(ctx)
        val emoji = page == Page.EMOJI && glyph == null && k != "ABC"
        val v: View = if (glyph != null) FrameLayout(ctx).apply {
            addView(ImageView(ctx).apply { setImageDrawable(Glyph(glyph, if (k == "⇧" && shift) Ui.ACCENT else Ui.TEXT)) },
                FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
        } else ctx.label(shows(k), if (emoji) 26f else if (k.length > 2) 17f else 24f, gravity = Gravity.CENTER)
        v.background = ctx.pressable(12f, normal = if (emoji && !k.startsWith("CAT:")) 0x0AFFFFFF
            else if (glyph != null || k.length > 1) 0x24FFFFFF else 0x14FFFFFF)
        v.isSelected = k == "CAT:${emojiCat.name}" && page == Page.EMOJI
        v.isClickable = true; v.isFocusable = true
        v.contentDescription = k
        v.setOnClickListener { press(k) }
        return v
    }

    private fun press(k: String) {
        val t = target
        when (k) {
            "⌫" -> t?.backspace()
            "⏎" -> t?.enter()
            "⇧" -> { shift = !shift; build() }
            "🌐" -> { lang = if (lang == "ar") "en" else "ar"; page = Page.LETTERS; sys.settings.kbLang = lang; build() }
            "123", "١٢٣" -> { page = Page.SYMBOLS; build() }
            "ABC" -> { page = Page.LETTERS; build() }
            "EMOJI" -> {
                page = Page.EMOJI; emojiPage = 0
                emojiCat = if (emojiOf(EmojiSet.Cat.RECENT).isNotEmpty()) EmojiSet.Cat.RECENT else EmojiSet.Cat.SMILEYS
                build()
            }
            "PREV", "NEXT" -> { turnEmojiPage(if (k == "NEXT") 1 else -1); build() }
            else -> {
                if (k.startsWith("CAT:")) { emojiCat = EmojiSet.Cat.valueOf(k.removePrefix("CAT:")); emojiPage = 0; build(); return }
                t?.insert(k)
                if (page == Page.EMOJI) sys.settings.recentEmoji = EmojiSet.encode(EmojiSet.used(EmojiSet.decode(sys.settings.recentEmoji), k))
                if (shift) { shift = false; build() }
            }
        }
    }

    /** Opens the emoji page (as the 😊 key does). */
    fun showEmojiPage() { if (!built) build(); press("EMOJI") }

    /** Next or previous page of emoji; past a category's end it goes on to the next category. */
    private fun turnEmojiPage(step: Int) {
        val cats = EmojiSet.Cat.values()
        val n = EmojiSet.pages(emojiOf(emojiCat).size, EMOJI_PER_PAGE)
        val p = emojiPage + step
        when {
            p in 0 until n -> emojiPage = p
            step > 0 -> { emojiCat = cats[(emojiCat.ordinal + 1) % cats.size]; emojiPage = 0 }
            else -> {
                emojiCat = cats[(emojiCat.ordinal - 1 + cats.size) % cats.size]
                emojiPage = EmojiSet.pages(emojiOf(emojiCat).size, EMOJI_PER_PAGE) - 1
            }
        }
    }

    fun show(t: TextTarget, near: Panel?) {
        target = t
        if (!built) build()
        hintView.text = t.hint
        val wasShowing = isShowing
        isShowing = true
        nearPanel = near
        val s = sys.settings
        sys.gl {
            val p = window.panel
            if (!wasShowing || near != null) {
                val ref = near ?: sys.renderer.input.focused
                val baseYaw = ref?.geometry?.yaw ?: p.target.yaw
                val g = p.target
                g.yaw = baseYaw + (s.kbYaw.takeUnless { it.isNaN() } ?: 0f)
                g.pitch = s.kbPitch.takeUnless { it.isNaN() } ?: -0.52f
                g.distance = s.kbDist.takeUnless { it.isNaN() } ?: DISTANCE
                g.width = s.kbWidth.takeUnless { it.isNaN() } ?: (WIDTH * minOf(sys.uiScale, StarSystem.KEYBOARD_MAX_SCALE))
                if (!wasShowing) p.geometry.copyFrom(g)
            }
            p.visible = true
        }
    }

    fun hide() {
        isShowing = false
        target = null
        window.setVisible(false)
    }

    /** Saves where the person put the keyboard, relative to the window they type into. */
    fun rememberPose() {
        val near = nearPanel
        sys.gl {
            val g = window.panel.target
            val baseYaw = near?.geometry?.yaw ?: 0f
            val dy = VrMath.angleDiff(g.yaw, baseYaw)
            val pitch = g.pitch; val dist = g.distance; val w = g.width
            sys.ui {
                sys.settings.kbYaw = dy; sys.settings.kbPitch = pitch
                sys.settings.kbDist = dist; sys.settings.kbWidth = w
            }
        }
    }
}

/**
 * A one-line text box for Star OS's own screens. The VR keyboard types into it (no phone
 * keyboard, no text-selection popups that cannot show in VR).
 */
@SuppressLint("ViewConstructor")
class InputField(context: Context, private val sys: StarSystem, hintText: String, private val onSubmit: (String) -> Unit,
                 private val onChange: (String) -> Unit = {}) : FrameLayout(context), TextTarget {
    private val text: TextView = context.label("", 17f)
    private val hintTv: TextView = context.label(hintText, 17f, Ui.TEXT2)
    private val icon = ImageView(context).apply { setImageDrawable(Glyph(Glyph.Kind.SEARCH, Ui.TEXT2)) }
    var value = ""
        private set
    override val hint: String = hintText
    private var caretOn = false
    private val blink = object : Runnable {
        override fun run() {
            caretOn = !caretOn && sys.keyboard.target === this@InputField
            render()
            if (sys.keyboard.target === this@InputField) postDelayed(this, 520)
        }
    }

    init {
        background = context.pressable(22f, normal = 0x1FFFFFFF)
        isClickable = true; isFocusable = true
        setPadding(dp(18), 0, dp(18), 0)
        val row = context.hbox(10) {
            addView(icon, lp(dp(22), dp(22)))
            addView(FrameLayout(context).apply { addView(hintTv); addView(text) }, lp(0, Ui.WRAP, 1f))
        }
        addView(row, LayoutParams(Ui.MATCH, Ui.MATCH))
        setOnClickListener { activate() }
    }

    fun activate() {
        sys.showKeyboard(this, null)
        removeCallbacks(blink); post(blink)
    }

    fun set(v: String) { value = v; render(); onChange(value) }

    /** The apps page's search in the approved look: smaller words and icon on a light glass pill. */
    fun compact(): InputField {
        text.textSize = 14f; hintTv.textSize = 14f
        hintTv.setTextColor(0xD9FFFFFF.toInt())
        icon.setImageDrawable(Glyph(Glyph.Kind.SEARCH, Ui.TEXT))
        icon.layoutParams = icon.layoutParams.apply { width = dp(18); height = dp(18) }
        background = context.pressable(22f, normal = 0x24FFFFFF).let { bg ->
            android.graphics.drawable.LayerDrawable(arrayOf(bg, round(android.graphics.Color.TRANSPARENT, dp(22).toFloat(), dp(1), 0x33FFFFFF)))
        }
        setPadding(dp(16), 0, dp(16), 0)
        return this
    }

    private fun render() {
        hintTv.visibility = if (value.isEmpty()) VISIBLE else GONE
        text.text = if (caretOn) "$value|" else value
        text.setTextColor(Ui.TEXT)
    }

    override fun insert(text: String) = set(value + text)
    /** Deletes the last character as a person sees it: a whole emoji (a flag, a family) at once. */
    override fun backspace() {
        if (value.isEmpty()) return
        val it = android.icu.text.BreakIterator.getCharacterInstance()
        it.setText(value)
        val cut = it.preceding(value.length).takeIf { b -> b != android.icu.text.BreakIterator.DONE }
            ?: (value.length - Character.charCount(value.codePointBefore(value.length)))
        set(value.substring(0, cut.coerceIn(0, value.length - 1)))
    }
    override fun enter() { onSubmit(value); sys.keyboard.hide() }

    init { text.setTextColor(Color.WHITE) }
}
