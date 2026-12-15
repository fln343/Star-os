package com.staros.vr.ui

import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import com.staros.vr.R
import com.staros.vr.StarSystem
import com.staros.vr.web.WebCatalog

/**
 * Star VR: where the games are, on the same glass as the rest of the home. The ways to play:
 * Xbox Cloud Gaming, SteamVR and Roblox VR from the PC, 3D chess, and the phone's own VR games,
 * then "ألعابك". Coming in plays [StarVrIntro] first. Real icons only (downloaded from each site);
 * chess is ours.
 */
class StarVrPage(private val sys: StarSystem, private val openPhoneGames: () -> Unit) {
    private val ctx = sys.ui
    private val lang = sys.settings.language
    private val header: View
    private val cards = ArrayList<View>()
    private val gamesRow = ctx.hbox(12)
    private val gamesBox = ctx.vbox(10)
    val view: View

    init {
        val row = ctx.hbox(14)
        WebCatalog.byId("xbox")?.let { a ->
            row.addView(card(a.name(lang), ctx.getString(R.string.vr_xbox_sub), 0xFF2FBF5A.toInt(), web = a.iconDomain) { sys.openWebApp(a) })
        }
        row.addView(card(ctx.getString(R.string.steamvr_tile), ctx.getString(R.string.vr_steam_sub), 0xFF4A8FE0.toInt(),
            web = "store.steampowered.com") { sys.openSteamVr(roblox = false) })
        row.addView(card(ctx.getString(R.string.roblox_tile), ctx.getString(R.string.vr_roblox_sub), 0xFFE0485E.toInt(),
            web = "roblox.com") { sys.openSteamVr(roblox = true) })
        row.addView(card(ctx.getString(R.string.chess_tile), ctx.getString(R.string.vr_chess_sub), 0xFF8A6CF0.toInt(),
            icon = ChessWindow.icon(ctx, ctx.dp(96))) { sys.openChess() })
        row.addView(card(ctx.getString(R.string.vr_phone), ctx.getString(R.string.vr_phone_sub), 0xFF2EC4C9.toInt(),
            glyph = Glyph.Kind.GAMEPAD) { openPhoneGames() })
        header = ctx.vbox(2) {
            addView(ctx.hbox(10) {
                addView(ctx.label("Star VR", 26f, bold = true).apply { textDirection = View.TEXT_DIRECTION_LTR })
                addView(ImageView(ctx).apply { setImageDrawable(Glyph(Glyph.Kind.STAR)) }, lp(dp(24), dp(24)))
            })
            addView(ctx.label(ctx.getString(R.string.vr_sub), 15f, Ui.TEXT2))
        }
        val col = ctx.vbox {
            setPadding(dp(28), dp(22), dp(28), dp(22))
            addView(header, lp(Ui.MATCH, Ui.WRAP))
            addView(row, lp(Ui.MATCH, dp(262)) { topMargin = dp(18) })
            addView(gamesBox, lp(Ui.MATCH, Ui.WRAP) { topMargin = dp(18) })
            addView(View(ctx), lp(1, 0, 1f))
            addView(ctx.hbox(8) {
                gravity = Gravity.CENTER
                alpha = 0.8f
                addView(ctx.glyphView(Glyph.Kind.GAMEPAD, 16))
                addView(ctx.label(ctx.getString(R.string.vr_hint), 13.5f, Ui.TEXT2, lines = 2))
            }, lp(Ui.MATCH, Ui.WRAP) { topMargin = dp(14) })
        }
        view = ctx.scroll(col).apply { isFillViewport = true }
    }

    /** "ألعابك": Xbox Cloud games played before, each opening straight into the game. */
    fun refreshGames() {
        val games = sys.recentGames
        gamesBox.removeAllViews()
        gamesRow.removeAllViews()
        if (games.isEmpty()) { gamesBox.visibility = View.GONE; return }
        gamesBox.visibility = View.VISIBLE
        val clear = ctx.pill(ctx.getString(R.string.vr_clear_games)) { sys.forgetGames() }
        clear.layoutParams = LinearLayout.LayoutParams(Ui.WRAP, ctx.dp(40))
        gamesBox.addView(sectionHead(Glyph.Kind.GAMEPAD, ctx.getString(R.string.vr_your_games), clear),
            LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        for (g in games.take(6)) {
            val icon = ctx.roundIcon().apply { setRoundPlaceholder(Glyph.Kind.GAMEPAD) }
            sys.icons.get("xbox.com") { b -> if (b != null) icon.setRoundIcon(b) }
            gamesRow.addView(ctx.hbox(10) {
                setPadding(dp(10), 0, dp(14), 0)
                background = LayerDrawable(arrayOf(ctx.pressable(22f, normal = Ui.CARD),
                    round(android.graphics.Color.TRANSPARENT, dp(22).toFloat(), dp(1), Ui.CARD_EDGE)))
                isClickable = true; isFocusable = true
                contentDescription = g.title
                addView(icon, lp(dp(40), dp(40)))
                addView(ctx.label(g.title, 14.5f, bold = true, lines = 2), lp(0, Ui.WRAP, 1f))
                setOnClickListener { sys.openRecentGame(g) }
            }, LinearLayout.LayoutParams(0, ctx.dp(62), 1f))
        }
        // Keep the tiles the same width when there are only a few.
        for (k in games.size until 3) gamesRow.addView(View(ctx), LinearLayout.LayoutParams(0, ctx.dp(62), 1f))
        gamesBox.addView(gamesRow, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
    }

    /** The page's own entrance: the title, then the cards one after another. */
    fun onShown() {
        refreshGames()
        val d = DecelerateInterpolator(1.6f)
        header.alpha = 0f; header.translationY = ctx.dp(12).toFloat()
        header.animate().alpha(1f).translationY(0f).setDuration(420).setInterpolator(d).start()
        cards.forEachIndexed { i, v ->
            v.alpha = 0f; v.translationY = ctx.dp(30).toFloat(); v.scaleX = 0.96f; v.scaleY = 0.96f
            v.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(120L + i * 70L).setDuration(460).setInterpolator(d).start()
        }
    }

    /** Same title row as the apps page: a line icon, the name, a soft line fading out, [end]. */
    private fun sectionHead(g: Glyph.Kind, title: String, end: View?) = ctx.hbox(10) {
        val rtl = ctx.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        setPadding(dp(4), dp(2), dp(4), dp(2))
        addView(ctx.glyphView(g, 20))
        addView(ctx.label(title, 19f, bold = true))
        addView(View(ctx).apply {
            background = GradientDrawable(if (rtl) GradientDrawable.Orientation.RIGHT_LEFT else GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0x4DFFFFFF, 0x00FFFFFF))
        }, lp(0, dp(1), 1f) { marginStart = dp(12); if (end != null) marginEnd = dp(12) })
        if (end != null) addView(end)
    }

    /**
     * A way to play: a glass card with a soft glow of its colour behind a big round real icon,
     * the name, and one line about it.
     */
    private fun card(name: String, line: String, accent: Int, web: String? = null, icon: Bitmap? = null,
                     glyph: Glyph.Kind? = null, onClick: () -> Unit): View {
        val holder = ctx.roundIcon()
        when {
            icon != null -> holder.setRoundIcon(icon)
            glyph != null -> {
                // Ours (no site has this): the glyph in white on the card's own colour.
                holder.background = round(accent, 9999f)
                (holder.getChildAt(0) as ImageView).apply {
                    setImageDrawable(Glyph(glyph))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    holder.post { val p = (holder.width * 0.24f).toInt(); setPadding(p, p, p, p) }
                }
            }
            else -> holder.setRoundPlaceholder(Glyph.Kind.GAMEPAD)
        }
        if (web != null) sys.icons.get(web) { b -> if (b != null) holder.setRoundIcon(b) }
        val glow = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            colors = intArrayOf((accent and 0x00FFFFFF) or 0x66000000, accent and 0x00FFFFFF)
            gradientRadius = ctx.dp(120).toFloat()
            setGradientCenter(0.5f, 0.32f)
            cornerRadius = ctx.dp(28).toFloat()
        }
        val v = ctx.vbox(4) {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12), dp(24), dp(12), dp(16))
            background = LayerDrawable(arrayOf(ctx.pressable(28f, normal = Ui.CARD), glow,
                round(android.graphics.Color.TRANSPARENT, dp(28).toFloat(), dp(1), Ui.CARD_EDGE)))
            isClickable = true; isFocusable = true
            contentDescription = name
            addView(holder, lp(dp(104), dp(104)))
            addView(ctx.label(name, 18f, bold = true, lines = 1, gravity = Gravity.CENTER), lp(Ui.MATCH, Ui.WRAP) { topMargin = dp(16) })
            addView(ctx.label(line, 13.5f, Ui.TEXT2, lines = 2, gravity = Gravity.CENTER), lp(Ui.MATCH, Ui.WRAP))
            setOnClickListener { onClick() }
        }
        v.layoutParams = LinearLayout.LayoutParams(0, Ui.MATCH, 1f)
        cards.add(v)
        return v
    }
}
