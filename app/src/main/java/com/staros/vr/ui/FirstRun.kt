package com.staros.vr.ui

/**
 * The first launch ever: the headset page ("جهّز نظارتك"), then the star animation, Hello and the
 * language, then VR. Every launch after that goes straight to VR, and the headset page never shows again
 * (it stays in Settings).
 */
object FirstRun {
    enum class Step { HEADSET, WELCOME, FINISH, VR }

    fun next(done: Boolean, headsetSet: Boolean, languageChosen: Boolean): Step = when {
        done -> Step.VR
        !headsetSet -> Step.HEADSET
        !languageChosen -> Step.WELCOME
        else -> Step.FINISH
    }
}
