package com.staros.vr.ui

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.staros.vr.R
import com.staros.vr.StarSystem
import com.staros.vr.web.WebCatalog

/**
 * Star VR: where the games are. "Welcome to Star VR" greets you each time you come in, then the
 * ways to play: Xbox Cloud Gaming, SteamVR and Roblox VR from the PC, 3D chess, and the phone's
 * own VR games. Real icons only (downloaded from each site); chess is ours.
 */
class StarVrPage(private val sys: StarSystem, private val openPhoneGames: () -> Unit) {
    private val ctx = sys.ui
    private val lang = sys.settings.language
    private val title = ctx.label(ctx.getString(R.string.vr_welcome), 44f, bold = true, gravity = Gravity.CENTER).apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR; textDirection = View.TEXT_DIRECTION_LTR
    }
    private val sub = ctx.label(ctx.getString(R.string.vr_sub), 18f, Ui.TEXT2, gravity = Gravity.CENTER)
    private val cards = ArrayList<View>()
    private val gamesRow = ctx.hbox(12)
    private val gamesBox = ctx.vbox(10)
    val view: View

    init {
        val row = ctx.hbox(14) { gravity = Gravity.CENTER }
        WebCatalog.byId("xbox")?.let { a ->
            row.addView(card(a.name(lang), ctx.getString(R.string.vr_xbox_sub), 0xFF1E7A3C.toInt(), 0xFF0E3A22.toInt(), null, a.iconDomain) { sys.openWebApp(a) })
        }
        row.addView(card(ctx.getString(R.string.steamvr_tile), ctx.getString(R.string.vr_steam_sub), 0xFF2C4F7C.toInt(), 0xFF131F38.toInt(),
            null, "store.steampowered.com") { sys.openSteamVr(roblox = false) })
        row.addView(card(ctx.getString(R.string.roblox_tile), ctx.getString(R.string.vr_roblox_sub), 0xFF8A2B3A.toInt(), 0xFF3A121C.toInt(),
            null, "roblox.com") { sys.openSteamVr(roblox = true) })
        row.addView(card(ctx.getString(R.string.chess_tile), ctx.getString(R.string.vr_chess_sub), 0xFF5B3FA8.toInt(), 0xFF22164A.toInt(),
            ChessWindow.icon(ctx, ctx.dp(72)), null) { sys.openChess() })
        row.addView(card(ctx.getString(R.string.vr_phone), ctx.getString(R.string.vr_phone_sub), 0xFF1F7C82.toInt(), 0xFF0C3036.toInt(),
            null, null, glyph = Glyph.Kind.GAMEPAD) { openPhoneGames() })
        val col = ctx.vbox {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), dp(34), dp(28), dp(26))
            addView(ctx.hbox(14) {
                gravity = Gravity.CENTER
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                addView(title)
                addView(ImageView(ctx).apply { setImageDrawable(Glyph(Glyph.Kind.STAR)) }, lp(dp(34), dp(34)))
            }, lp(Ui.MATCH, Ui.WRAP))
            addView(sub, lp(Ui.MATCH, Ui.WRAP) { topMargin = dp(6) })
            addView(row, lp(Ui.MATCH, dp(280)) { topMargin = dp(30) })
            addView(gamesBox, lp(Ui.MATCH, Ui.WRAP) { topMargin = dp(22) })
            addView(View(ctx), lp(1, 0, 1f))
            addView(ctx.label(ctx.getString(R.string.vr_hint), 15f, Ui.TEXT2, lines = 2, gravity = Gravity.CENTER), lp(Ui.MATCH, Ui.WRAP))
        }
        view = FrameLayout(ctx).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xEB0B1030.toInt(), 0xEB141B48.toInt(), 0xEB222A62.toInt())).apply {
                cornerRadius = dp(28).toFloat(); setStroke(dp(1), Ui.GLASS_EDGE)
            }
            clipToOutline = true
            addView(SpaceArt(ctx, planet = false, seed = 11L, starCount = 70), FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            addView(SpaceArt(ctx, planet = true, seed = 3L, starCount = 0), FrameLayout.LayoutParams(Ui.MATCH, dp(230), Gravity.BOTTOM))
            addView(ctx.scroll(col).apply { isFillViewport = true }, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        }
    }

    /** "ألعابك": Xbox Cloud games played before, each opening straight into the game. */
    fun refreshGames() {
        val games = sys.recentGames
        gamesBox.removeAllViews()
        gamesRow.removeAllViews()
        if (games.isEmpty()) { gamesBox.visibility = View.GONE; return }
        gamesBox.visibility = View.VISIBLE
        gamesBox.addView(ctx.hbox(12) {
            addView(ctx.label(ctx.getString(R.string.vr_your_games), 19f, bold = true), lp(0, Ui.WRAP, 1f))
            addView(ctx.pill(ctx.getString(R.string.vr_clear_games)) { sys.forgetGames() }.apply { layoutParams = lp(Ui.WRAP, dp(44)) })
        }, lp(Ui.MATCH, Ui.WRAP))
        for (g in games.take(6)) {
            val iv = ImageView(ctx).apply { setImageDrawable(Glyph(Glyph.Kind.GAMEPAD)) }
            sys.icons.get("xbox.com") { b -> if (b != null) iv.setImageDrawable(BitmapDrawable(ctx.resources, b)) }
            gamesRow.addView(ctx.hbox(10) {
                setPadding(dp(12), 0, dp(14), 0)
                background = ctx.pressable(18f, normal = 0x24FFFFFF)
                isClickable = true; isFocusable = true
                contentDescription = g.title
                addView(iv, lp(dp(34), dp(34)))
                addView(ctx.label(g.title, 15f, lines = 2), lp(0, Ui.WRAP, 1f))
                setOnClickListener { sys.openRecentGame(g) }
            }, lp(0, ctx.dp(64), 1f))
        }
        // Keep the tiles the same width when there are only a few.
        for (k in games.size until 3) gamesRow.addView(View(ctx), lp(0, ctx.dp(64), 1f))
        gamesBox.addView(gamesRow, lp(Ui.MATCH, Ui.WRAP))
    }

    /** Plays the greeting: the title rises in, then the cards one after another. */
    fun onShown() {
        refreshGames()
        val d = DecelerateInterpolator(1.6f)
        title.alpha = 0f; title.translationY = ctx.dp(26).toFloat(); title.scaleX = 0.94f; title.scaleY = 0.94f
        title.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(650).setInterpolator(d).start()
        sub.alpha = 0f
        sub.animate().alpha(1f).setStartDelay(250).setDuration(500).start()
        cards.forEachIndexed { i, v ->
            v.alpha = 0f; v.translationY = ctx.dp(40).toFloat()
            v.animate().alpha(1f).translationY(0f).setStartDelay(380L + i * 90L).setDuration(520).setInterpolator(d).start()
        }
    }

    private fun card(name: String, line: String, top: Int, bottom: Int, icon: Bitmap?, domain: String?,
                     glyph: Glyph.Kind? = null, onClick: () -> Unit): View {
        val iv = ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        when {
            icon != null -> iv.setImageDrawable(BitmapDrawable(ctx.resources, icon))
            glyph != null -> iv.setImageDrawable(Glyph(glyph))
            else -> iv.setImageDrawable(Glyph(Glyph.Kind.GLOBE, 0x59FFFFFF))
        }
        if (domain != null) sys.icons.get(domain) { b -> if (b != null) iv.setImageDrawable(BitmapDrawable(ctx.resources, b)) }
        val holder = FrameLayout(ctx).apply {
            background = round(0x26FFFFFF, dp(22).toFloat(), dp(1), 0x40FFFFFF)
            clipToOutline = true
            addView(iv, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))
        }
        val art = FrameLayout(ctx).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(top, bottom)).apply { cornerRadius = dp(20).toFloat() }
            addView(holder, FrameLayout.LayoutParams(dp(84), dp(84), Gravity.CENTER))
        }
        val v = ctx.vbox(6) {
            setPadding(dp(10), dp(10), dp(10), dp(14))
            background = ctx.pressable(26f, normal = 0x24FFFFFF)
            isClickable = true; isFocusable = true
            contentDescription = name
            addView(art, lp(Ui.MATCH, dp(150)))
            addView(ctx.label(name, 18f, bold = true, lines = 1, gravity = Gravity.CENTER), lp(Ui.MATCH, Ui.WRAP) { topMargin = dp(6) })
            addView(ctx.label(line, 14f, Ui.TEXT2, lines = 2, gravity = Gravity.CENTER), lp(Ui.MATCH, Ui.WRAP))
            setOnClickListener { onClick() }
        }
        v.layoutParams = LinearLayout.LayoutParams(0, Ui.MATCH, 1f)
        cards.add(v)
        return v
    }
}
