package com.staros.vr

import com.staros.vr.ui.Tutorial
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TutorialPlanTest {
    @Test fun theStartBoardIsToTheRightOfWhereYouFirstLooked() {
        // Yaw grows to the left, so "to the right" is a smaller yaw.
        for (look in listOf(0f, 1.2f, -2.5f)) {
            val d = Tutorial.startBoardYaw(look) - look
            assertTrue("board must be on the right, got $d", d < -0.5f && d > -1.3f)
        }
    }

    @Test fun walkingAsksForAFewStepsButStaysInReachWithoutWalking() {
        assertTrue(Tutorial.startBoardDistance(sixDof = true) in 2.5f..3.6f)
        assertTrue(Tutorial.startBoardDistance(sixDof = false) < Tutorial.startBoardDistance(sixDof = true))
    }

    @Test fun thePracticeEndsOnTheStartBoard() {
        assertEquals(Tutorial.Step.WALK, Tutorial.Step.values().last())
    }
}
