package com.staros.vr

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.staros.vr.data.Settings
import com.staros.vr.ui.BootView
import com.staros.vr.ui.Choices
import com.staros.vr.ui.FirstRun
import com.staros.vr.ui.Glyph
import com.staros.vr.ui.HelloView
import com.staros.vr.ui.Ui
import com.staros.vr.ui.dp
import com.staros.vr.ui.hbox
import com.staros.vr.ui.label
import com.staros.vr.ui.lp
import com.staros.vr.ui.pill
import com.staros.vr.ui.pressable
import com.staros.vr.ui.round
import com.staros.vr.ui.slider
import com.staros.vr.ui.vbox
import com.staros.vr.vr.ViewerProfile

/**
 * Star OS's only activity. The first time: the star animation, "hello" in many languages, a
 * language picker and a short headset setup on the phone screen; then the practice game in VR. After that (and every later start) it runs in VR.
 */
class MainActivity : Activity() {
    private lateinit var settings: Settings
    private var sys: StarSystem? = null
    private var resumed = false

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(StarSystem.localeContext(base, Settings(base).language))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        immersive()
        nextStep()
    }

    /** First launch: headset page, animation + Hello + language, then VR. Later: VR straight away. */
    private fun nextStep() {
        when (FirstRun.next(settings.onboardingDone, settings.headsetSet, settings.languageChosen)) {
            FirstRun.Step.HEADSET -> showSetup()
            FirstRun.Step.WELCOME -> showBoot()
            FirstRun.Step.FINISH -> { settings.onboardingDone = true; startVr() }
            FirstRun.Step.VR -> startVr()
        }
    }

    // ---------------------------------------------------------------- first run (phone screen)
    private fun showBoot() {
        setContentView(BootView(this, solidBackground = true) { showHello() })
    }

    /** "Hello" in many languages, then the language picker. */
    private fun showHello() {
        setContentView(HelloView(this) { showLanguage() }.apply { skipHint = getString(R.string.hello_skip) })
    }

    private fun showLanguage() {
        fun card(name: String, sub: String, lang: String) = vbox(6) {
            gravity = Gravity.CENTER
            background = pressable(28f, normal = 0x14FFFFFF, hover = 0x29FFFFFF, pressed = 0x47FFFFFF)
            isClickable = true; isFocusable = true
            addView(label(name, 30f, bold = true, gravity = Gravity.CENTER), lp(Ui.MATCH, Ui.WRAP))
            addView(label(sub, 15f, Ui.TEXT2, gravity = Gravity.CENTER), lp(Ui.MATCH, Ui.WRAP))
            setOnClickListener {
                val changed = lang != settings.language
                settings.language = lang
                settings.languageChosen = true
                if (changed) recreate() else nextStep()
            }
        }
        val page = vbox(28) {
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            setPadding(dp(40), dp(24), dp(40), dp(24))
            addView(ImageView(context).apply { setImageDrawable(Glyph(Glyph.Kind.STAR)) }, lp(dp(56), dp(56)))
            addView(label(getString(R.string.hello_choose), 22f, Ui.TEXT, gravity = Gravity.CENTER), lp(Ui.MATCH, Ui.WRAP))
            addView(hbox(24) {
                addView(card("العربية", "Arabic", "ar"), lp(0, dp(150), 1f))
                addView(card("English", "الإنجليزية", "en"), lp(0, dp(150), 1f))
            }, lp(Ui.MATCH, Ui.WRAP))
        }
        page.alpha = 0f
        setContentView(scrollPage(page))
        page.animate().alpha(1f).setDuration(500).start()
    }

    private fun showSetup() {
        val presets = ViewerProfile.PRESETS
        val ipdText = label("", 16f, Ui.ACCENT)
        fun ipdLabel() { ipdText.text = getString(R.string.setup_ipd_value, settings.ipd) }
        ipdLabel()
        val page = vbox(14) {
            setBackgroundColor(Color.BLACK)
            setPadding(dp(48), dp(18), dp(48), dp(18))
            addView(label(getString(R.string.setup_title), 26f, bold = true))
            addView(label(getString(R.string.setup_body), 16f, Ui.TEXT2, lines = 4), lp(Ui.MATCH, Ui.WRAP))
            addView(hbox(16) {
                addView(label(getString(R.string.set_viewer_type), 17f), lp(0, Ui.WRAP, 1f))
                addView(Choices(context, listOf(getString(R.string.set_viewer_vrbox), getString(R.string.set_viewer_cardboard)),
                    presets.indexOfFirst { it.id == settings.viewer }.coerceAtLeast(0)) {
                    settings.viewer = presets[it].id; settings.resetViewerCalibration()
                })
            }, lp(Ui.MATCH, Ui.WRAP))
            addView(hbox(16) {
                addView(label(getString(R.string.set_ipd), 17f), lp(0, Ui.WRAP, 1f))
                addView(ipdText)
            }, lp(Ui.MATCH, Ui.WRAP))
            addView(slider(46, ((settings.ipd - 52f) * 2).toInt()) { settings.ipd = 52f + it / 2f; ipdLabel() }, lp(Ui.MATCH, Ui.WRAP))
            addView(label(getString(R.string.setup_ipd_note), 13f, Ui.TEXT2, lines = 2), lp(Ui.MATCH, Ui.WRAP))
            addView(View(context), lp(1, 0, 1f))
            addView(hbox(16) {
                addView(label(getString(R.string.setup_later), 13f, Ui.TEXT2, lines = 2), lp(0, Ui.WRAP, 1f))
                addView(pill(getString(R.string.setup_start), Glyph.Kind.PLAY, primary = true) {
                    settings.headsetSet = true
                    nextStep()
                })
            }, lp(Ui.MATCH, Ui.WRAP))
        }
        setContentView(scrollPage(page))
    }

    /** Onboarding pages scroll when the screen is shorter than they are (a 720p phone is only ~360dp tall). */
    private fun scrollPage(page: View): View = ScrollView(this).apply {
        isFillViewport = true
        setBackgroundColor(Color.BLACK)
        isVerticalScrollBarEnabled = false
        addView(page, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
    }

    // ---------------------------------------------------------------- VR
    private fun startVr() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        // Window contents live here; they draw into the VR scene, not onto the phone screen.
        val panels = FrameLayout(this)
        val gl = GLSurfaceView(this)
        gl.setZOrderMediaOverlay(true)
        root.addView(panels, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(gl, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(root)
        sys = StarSystem(this, settings, gl, panels)
        if (resumed) sys?.onResume()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val s = sys ?: return super.dispatchTouchEvent(ev)
        s.onScreenTouch(ev)
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val s = sys ?: return super.dispatchKeyEvent(event)
        return s.onKey(event) || super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        val s = sys ?: return super.dispatchGenericMotionEvent(ev)
        return s.onGenericMotion(ev) || super.dispatchGenericMotionEvent(ev)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        // The home button while Star OS is the launcher: bring the home window back.
        sys?.let { if (intent?.hasCategory(Intent.CATEGORY_HOME) == true) it.bringHome() }
    }

    @Deprecated("Activity result API; this app has no androidx")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        sys?.onActivityResult(requestCode, resultCode, data)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        sys?.onPermissionResult(requestCode, grantResults.isNotEmpty() && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        immersive()
        sys?.onResume()
    }

    override fun onPause() {
        resumed = false
        sys?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        sys?.onDestroy()
        sys = null
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    @Suppress("DEPRECATION")
    private fun immersive() {
        // Make sure the window's decor exists: on Android 11 the insets controller is null before it does.
        window.decorView
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        }
    }
}
