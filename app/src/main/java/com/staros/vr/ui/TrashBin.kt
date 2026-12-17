package com.staros.vr.ui

import android.view.Gravity
import android.widget.ImageView
import com.staros.vr.R
import com.staros.vr.StarSystem
import com.staros.vr.VrWindow
import com.staros.vr.panel.Panel
import com.staros.vr.panel.PanelGeometry
import com.staros.vr.panel.TrashDrop

/** The bin that comes up under a screen you hold and bring down: let go over it and the screen closes. UI thread. */
class TrashBin(sys: StarSystem) {
    private val ctx = sys.ui
    private val icon = ImageView(ctx).apply { setImageDrawable(Glyph(Glyph.Kind.TRASH)) }
    private val label = ctx.label(ctx.getString(R.string.trash_drop), 17f, bold = true, gravity = Gravity.CENTER)
    val window: VrWindow = sys.open(Panel.Kind.DIALOG, ctx.vbox(8) {
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(16), dp(16), dp(14))
        background = ctx.glass(40f, Ui.BG, Ui.BAR)
        addView(icon, lp(dp(84), dp(84)))
        addView(label, lp(Ui.MATCH, Ui.WRAP))
    }, 220, 200, PanelGeometry(pitch = TrashDrop.BIN_PITCH, distance = TrashDrop.BIN_DISTANCE, width = 0.32f, aspect = 200f / 220f),
        visible = false)

    /** Red, "let go", while the held screen is over it. */
    fun showOver(over: Boolean) {
        icon.setColorFilter(if (over) 0xFFFF5A5A.toInt() else 0xFFFFFFFF.toInt())
        label.text = ctx.getString(if (over) R.string.trash_let_go else R.string.trash_drop)
    }
}
