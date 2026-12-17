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

    /** The robot game is never shown first: after the cubes the board asks (it warns of blood); then the walk. */
    @Test fun theRobotGameIsAskedAfterTheCubesNotAtTheStart() {
        val steps = Tutorial.Step.values().toList()
        assertEquals(Tutorial.Step.WELCOME, steps.first())
        val ask = steps.indexOf(Tutorial.Step.ROBOT_ASK)
        assertEquals(steps.indexOf(Tutorial.Step.THROW) + 1, ask)
        assertEquals(ask + 1, steps.indexOf(Tutorial.Step.ROBOT))
        assertEquals(steps.indexOf(Tutorial.Step.ROBOT) + 1, steps.indexOf(Tutorial.Step.WALK))
    }
}
