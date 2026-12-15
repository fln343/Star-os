package com.staros.vr

import com.staros.vr.ui.FirstRun
import com.staros.vr.ui.FirstRun.Step
import org.junit.Assert.assertEquals
import org.junit.Test

class FirstRunTest {
    @Test fun theVeryFirstLaunchStartsWithTheHeadsetPage() {
        assertEquals(Step.HEADSET, FirstRun.next(done = false, headsetSet = false, languageChosen = false))
    }

    @Test fun thenTheAnimationHelloAndLanguage() {
        assertEquals(Step.WELCOME, FirstRun.next(done = false, headsetSet = true, languageChosen = false))
    }

    @Test fun thenVrAndFirstRunIsOver() {
        assertEquals(Step.FINISH, FirstRun.next(done = false, headsetSet = true, languageChosen = true))
    }

    @Test fun everyLaunchAfterThatGoesStraightIn() {
        assertEquals(Step.VR, FirstRun.next(done = true, headsetSet = true, languageChosen = true))
        // People who set up before this order existed never see the headset page again.
        assertEquals(Step.VR, FirstRun.next(done = true, headsetSet = false, languageChosen = true))
    }
}
