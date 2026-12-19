package com.staros.vr.data

import android.content.Context
import android.content.SharedPreferences

/** Every setting the person can change, stored on the phone only. */
class Settings(context: Context) {
    private val p: SharedPreferences = context.getSharedPreferences("star_settings", Context.MODE_PRIVATE)

    private fun b(k: String, d: Boolean) = p.getBoolean(k, d)
    private fun f(k: String, d: Float) = p.getFloat(k, d)
    private fun i(k: String, d: Int) = p.getInt(k, d)
    private fun s(k: String, d: String) = p.getString(k, d) ?: d
    private fun put(block: SharedPreferences.Editor.() -> Unit) = p.edit().apply(block).apply()

    var language: String get() = s("language", "ar"); set(v) = put { putString("language", v) }
    var languageChosen: Boolean get() = b("languageChosen", false); set(v) = put { putBoolean("languageChosen", v) }
    /** The first-launch headset page ("جهّز نظارتك") was done; it never shows again. */
    var headsetSet: Boolean get() = b("headsetSet", false); set(v) = put { putBoolean("headsetSet", v) }
    var onboardingDone: Boolean get() = b("onboardingDone", false); set(v) = put { putBoolean("onboardingDone", v) }
    /** A new key: the practice changed (pinch the cubes, size them with two hands, knock a stack over), so it plays once more after this update. */
    var tutorialDone: Boolean get() = b("tutorialDone5", false); set(v) = put { putBoolean("tutorialDone5", v) }
    /** The practice robot bleeds when hit hard (off: no blood). */
    var robotBlood: Boolean get() = b("robotBlood", true); set(v) = put { putBoolean("robotBlood", v) }
    /** The home's apps card: 0 play, 1 watch, 2 social, 3 programs. */
    var homeTab: Int get() = i("homeTab", 1); set(v) = put { putInt("homeTab", v) }
    /** Xbox Cloud games played (RecentGames.encode): name and xbox.com link only. */
    var recentGames: String get() = s("recentGames", ""); set(v) = put { putString("recentGames", v) }
    /** What was opened last (RecentApps.encode): keys and times only, for "كمّل من حيث وقفت". */
    var recentApps: String get() = s("recentApps", ""); set(v) = put { putString("recentApps", v) }
    /** The keyboard's last-used emoji (EmojiSet.encode). */
    var recentEmoji: String get() = s("recentEmoji", ""); set(v) = put { putString("recentEmoji", v) }
    /** A video going full screen: 0 asks where to watch, 1 goes straight to [cinemaPlace], 2 stays as it is. */
    var cinemaOnFullscreen: Int get() = i("cinemaOnFullscreen", 0); set(v) = put { putInt("cinemaOnFullscreen", v) }
    /** Where "straight to the cinema" takes you (CinemaPlaces.CHOICES). */
    var cinemaPlace: String get() = s("cinemaPlace", "cinema"); set(v) = put { putString("cinemaPlace", v) }

    // Viewer (headset lenses)
    var viewer: String get() = s("viewer", "vrbox"); set(v) = put { putString("viewer", v) }
    var k1: Float get() = f("k1", Float.NaN); set(v) = put { putFloat("k1", v) }
    var k2: Float get() = f("k2", Float.NaN); set(v) = put { putFloat("k2", v) }
    var screenToLens: Float get() = f("screenToLens", Float.NaN); set(v) = put { putFloat("screenToLens", v) }
    var verticalOffset: Float get() = f("verticalOffset", Float.NaN); set(v) = put { putFloat("verticalOffset", v) }
    var ipd: Float get() = f("ipd", 63f); set(v) = put { putFloat("ipd", v) }

    // Place
    var environment: String get() = s("environment", "palace"); set(v) = put { putString("environment", v) }
    var ambienceVolume: Float get() = f("ambienceVolume", 0.6f); set(v) = put { putFloat("ambienceVolume", v) }
    var boundaryRadius: Float get() = f("boundaryRadius", 1.5f); set(v) = put { putFloat("boundaryRadius", v) }
    /**
     * The real room fades in when you walk away from your windows. Off by default (a new key, so the old
     * "on" does not stick): with walking always on it showed the camera in the middle of work.
     */
    var boundaryOn: Boolean get() = b("boundaryOn2", false); set(v) = put { putBoolean("boundaryOn2", v) }
    /** Windows come with you when you walk to another spot or room. */
    var windowsFollow: Boolean get() = b("windowsFollow", true); set(v) = put { putBoolean("windowsFollow", v) }
    /**
     * Extra turn of the room picture (0, 90, 180, 270), for phones whose camera reports its turn wrongly. A new key:
     * an old turn chosen while looking for another problem also turned the hands and set them off; it starts at 0.
     */
    var cameraTurn: Int get() = i("cameraTurn2", 0); set(v) = put { putInt("cameraTurn2", v) }
    /** Head turns drawn a moment ahead (HeadPredictor). */
    var headPredict: Boolean get() = b("headPredict", true); set(v) = put { putBoolean("headPredict", v) }
    /**
     * Walking with ARCore (6DoF), when the phone has it: off from the start (the owner's choice); it can be turned on
     * in settings. A new key, so the "on from the start" of 1.0.97 does not stick.
     */
    var sixDof: Boolean get() = b("sixDof5", false); set(v) = put { putBoolean("sixDof5", v) }

    // Performance ("تحسين الأداء")
    var perfPreset: String get() = s("perfPreset", "auto"); set(v) = put { putString("perfPreset", v) }
    var renderScale: Float get() = f("renderScale", 1f); set(v) = put { putFloat("renderScale", v) }
    var refresh120: Boolean get() = b("refresh120", true); set(v) = put { putBoolean("refresh120", v) }
    /** 1 = normal, 2 = sharp, 3 = sharpest (window text supersampling). */
    var textSharpness: Int get() = i("textSharpness", 2); set(v) = put { putInt("textSharpness", v) }
    var msaa: Int get() = i("msaa", 2); set(v) = put { putInt("msaa", v) }
    var handResponse: Int get() = i("handResponse", 0); set(v) = put { putInt("handResponse", v) }
    var handRate: Int get() = i("handRate", 30); set(v) = put { putInt("handRate", v) }
    var autoThrottle: Boolean get() = b("autoThrottle", true); set(v) = put { putBoolean("autoThrottle", v) }
    var showFps: Boolean get() = b("showFps", false); set(v) = put { putBoolean("showFps", v) }

    // Comfort
    var snapTurn: Int get() = i("snapTurn", 30); set(v) = put { putInt("snapTurn", v) }
    var vignette: Float get() = f("vignette", 0.25f); set(v) = put { putFloat("vignette", v) }
    var brightness: Float get() = f("brightness", 1f); set(v) = put { putFloat("brightness", v) }
    var nightShift: Float get() = f("nightShift", 0f); set(v) = put { putFloat("nightShift", v) }

    // Input
    var dwell: Boolean get() = b("dwell", true); set(v) = put { putBoolean("dwell", v) }
    var dwellSeconds: Float get() = f("dwellSeconds", 1.3f); set(v) = put { putFloat("dwellSeconds", v) }
    var hands: Boolean get() = b("hands", true); set(v) = put { putBoolean("hands", v) }
    /** Windows and hands take a little of the place's colour. */
    var envLight: Boolean get() = b("envLight", true); set(v) = put { putBoolean("envLight", v) }
    /** Web video sound comes from the window's side. */
    var spatialAudio: Boolean get() = b("spatialAudio", true); set(v) = put { putBoolean("spatialAudio", v) }
    var uiSounds: Boolean get() = b("uiSounds", true); set(v) = put { putBoolean("uiSounds", v) }
    var padRumble: Boolean get() = b("padRumble", true); set(v) = put { putBoolean("padRumble", v) }
    /** SteamVR: tracked hands act as the controllers (off = gamepad only). */
    var steamVrHands: Boolean get() = b("steamVrHands", true); set(v) = put { putBoolean("steamVrHands", v) }
    /** How your hands look: 0 ghost, 1 solid, 2 robot, 3 grey shadow. */
    /** How hands look: 0 ghost, 1 solid, 2 robot, 3 grey shadow, 4 real hand (a new key: everyone gets the real hand). */
    var handStyle: Int get() = i("handStyle3", 4); set(v) = put { putInt("handStyle3", v) }

    // Chess ("شطرنج 3D")
    /** wood or marble. */
    var chessTheme: String get() = s("chessTheme", "wood"); set(v) = put { putString("chessTheme", v) }
    /** Two players on one phone: the board turns to whoever moves. */
    var chessAutoFlip: Boolean get() = b("chessAutoFlip", true); set(v) = put { putBoolean("chessAutoFlip", v) }
    /** The computer's strength, 1..8. */
    var chessLevel: Int get() = i("chessLevel", 3); set(v) = put { putInt("chessLevel", v) }
    /** 0 white, 1 black, 2 either. */
    var chessColor: Int get() = i("chessColor", 0); set(v) = put { putInt("chessColor", v) }
    /** Index into the chess window's time choices. */
    var chessTime: Int get() = i("chessTime", 0); set(v) = put { putInt("chessTime", v) }
    var chessOnlineTime: Int get() = i("chessOnlineTime", 0); set(v) = put { putInt("chessOnlineTime", v) }
    var chessRated: Boolean get() = b("chessRated", false); set(v) = put { putBoolean("chessRated", v) }
    var chessFriend: String get() = s("chessFriend", ""); set(v) = put { putString("chessFriend", v) }
    /** Where the hands last left the board: metres per square, how far in front and how far below the eyes. */
    var chessSquare: Float get() = f("chessSquare", 0.05f); set(v) = put { putFloat("chessSquare", v) }
    var chessDistance: Float get() = f("chessDistance", 0.5f); set(v) = put { putFloat("chessDistance", v) }
    var chessBelow: Float get() = f("chessBelow", 0.42f); set(v) = put { putFloat("chessBelow", v) }

    // Windows
    /** Window size multiplier; 0 = automatic from the screen's sharpness. */
    var uiScale: Float get() = f("uiScale", 0f); set(v) = put { putFloat("uiScale", v) }
    var curvedByDefault: Boolean get() = b("curvedByDefault", false); set(v) = put { putBoolean("curvedByDefault", v) }
    /** 0 = flat .. 1 = wraps around you at its distance. */
    var curvature: Float get() = f("curvature", 0.75f); set(v) = put { putFloat("curvature", v) }

    // Keyboard pose (yaw rad, pitch rad, distance m, width m); NaN = default
    var kbYaw: Float get() = f("kbYaw", Float.NaN); set(v) = put { putFloat("kbYaw", v) }
    var kbPitch: Float get() = f("kbPitch", Float.NaN); set(v) = put { putFloat("kbPitch", v) }
    // The keyboard moved within reach of your fingertips: where it was put before is forgotten once.
    var kbDist: Float get() = f("kbDist2", Float.NaN); set(v) = put { putFloat("kbDist2", v) }
    var kbWidth: Float get() = f("kbWidth2", Float.NaN); set(v) = put { putFloat("kbWidth2", v) }
    var kbLang: String get() = s("kbLang", "ar"); set(v) = put { putString("kbLang", v) }

    // Library
    /**
     * The phone's own installed apps shown in Star OS (the owner: off; only Star OS's apps, sites and games). On, they
     * show and follow the phone live: installed ones come, uninstalled ones go.
     */
    var phoneApps: Boolean get() = b("phoneApps", false); set(v) = put { putBoolean("phoneApps", v) }
    /** How many runs have shown how to press with hands (shown the first few). */
    var pressHints: Int get() = i("pressHints3", 0); set(v) = put { putInt("pressHints3", v) }
    var pinned: Set<String> get() = p.getStringSet("pinned", emptySet())!!.toSet(); set(v) = put { putStringSet("pinned", v) }
    var hidden: Set<String> get() = p.getStringSet("hidden", emptySet())!!.toSet(); set(v) = put { putStringSet("hidden", v) }
    /** Sites and Star OS's own tiles taken off the screens (see [HiddenTiles]). */
    var hiddenTiles: Set<String> get() = p.getStringSet("hidden_tiles", emptySet())!!.toSet(); set(v) = put { putStringSet("hidden_tiles", v) }
    /** Both lists together: phone apps ([hidden]) and tiles ([hiddenTiles]). */
    var hiddenAll: HiddenTiles
        get() = HiddenTiles(hidden, hiddenTiles)
        set(v) { hidden = v.apps; hiddenTiles = v.tiles }

    // Browser
    var bookmarks: String get() = s("bookmarks", ""); set(v) = put { putString("bookmarks", v) }
    /** "مواقعك" (MySites.encode): each site's name and front-page link only. */
    var mySites: String get() = s("mySites", ""); set(v) = put { putString("mySites", v) }
    var history: String get() = s("history", ""); set(v) = put { putString("history", v) }
    var keepHistory: Boolean get() = b("keepHistory", true); set(v) = put { putBoolean("keepHistory", v) }
    var desktopSites: String get() = s("desktopSites", ""); set(v) = put { putString("desktopSites", v) }

    // PC streaming (Phase 5)
    var pcAddress: String get() = s("pcAddress", ""); set(v) = put { putString("pcAddress", v) }

    fun resetViewerCalibration() = put { remove("k1"); remove("k2"); remove("screenToLens"); remove("verticalOffset") }
}
