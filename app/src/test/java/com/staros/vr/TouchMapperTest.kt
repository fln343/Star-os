package com.staros.vr

import android.view.KeyEvent
import com.staros.vr.stream.AlvrNative.Button
import com.staros.vr.stream.AlvrHud
import com.staros.vr.stream.TouchMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchMapperTest {
    private fun TouchMapper.sentMap(): Map<Int, Float> {
        val (ids, values) = changes() ?: return emptyMap()
        return ids.indices.associate { ids[it] to values[it] }
    }

    @Test fun faceButtonsGoToTheQuestLayout() {
        val m = TouchMapper(); m.changes()
        assertTrue(m.key(KeyEvent.KEYCODE_BUTTON_A, true))
        val s = m.sentMap()
        assertEquals(1f, s[Button.RIGHT_A])
        assertEquals(1f, s[Button.RIGHT_A_TOUCH])
        assertEquals(0f, s[Button.RIGHT_THUMBREST]) // the thumb left the rest
        m.key(KeyEvent.KEYCODE_BUTTON_Y, true)
        assertEquals(1f, m.sentMap()[Button.LEFT_Y])
    }

    @Test fun onlyChangesAreSent() {
        val m = TouchMapper()
        assertTrue(m.sentMap().isNotEmpty()) // first time: everything
        assertNull(m.changes())
        m.key(KeyEvent.KEYCODE_BUTTON_R1, true)
        assertEquals(mapOf(Button.RIGHT_GRIP to 1f), m.sentMap())
        m.key(KeyEvent.KEYCODE_BUTTON_R1, false)
        assertEquals(mapOf(Button.RIGHT_GRIP to 0f), m.sentMap())
    }

    @Test fun sticksPointUpLikeOpenXr() {
        val m = TouchMapper(); m.changes()
        m.axes(0f, -1f, 0.5f, 0f, 0f, 0f) // Android: pushing up is -1
        assertEquals(1f, m.value(Button.LEFT_STICK_Y), 1e-4f)
        assertTrue(m.value(Button.RIGHT_STICK_X) > 0.4f)
        assertEquals(1f, m.value(Button.LEFT_STICK_TOUCH))
        m.axes(0.05f, 0.05f, 0f, 0f, 0f, 0f) // inside the dead zone
        assertEquals(0f, m.value(Button.LEFT_STICK_Y))
        assertEquals(0f, m.value(Button.LEFT_STICK_TOUCH))
    }

    @Test fun triggersComeFromAxisOrKey() {
        val m = TouchMapper(); m.changes()
        m.axes(0f, 0f, 0f, 0f, 0f, 0.7f)
        assertEquals(0.7f, m.value(Button.RIGHT_TRIGGER), 1e-4f)
        assertEquals(1f, m.value(Button.RIGHT_TRIGGER_TOUCH))
        m.key(KeyEvent.KEYCODE_BUTTON_L2, true) // pads without analog triggers
        assertEquals(1f, m.value(Button.LEFT_TRIGGER))
        m.releaseAll()
        assertEquals(0f, m.value(Button.LEFT_TRIGGER))
        assertEquals(0f, m.value(Button.RIGHT_TRIGGER))
    }

    @Test fun unknownKeysAreNotTaken() {
        val m = TouchMapper()
        assertFalse(m.key(KeyEvent.KEYCODE_VOLUME_UP, true))
        assertFalse(m.key(KeyEvent.KEYCODE_BUTTON_SELECT, true)) // Star OS decides what Select does
    }

    @Test fun resendSendsEverythingAgain() {
        val m = TouchMapper(); m.changes()
        m.resend()
        assertEquals(Button.COUNT, m.changes()!!.first.size)
    }
}

class AlvrHudTest {
    private val sample = "ALVR v20.14.1\nhostname: 4821.client\nIP: 192.168.1.23\n\nSearching for streamer...\nOpen ALVR on your PC then click \"Trust\"\nnext to the device entry"

    @Test fun readsNameAddressAndStatus() {
        val h = AlvrHud.parse(sample)
        assertEquals("4821.client", h.hostname)
        assertEquals("192.168.1.23", h.ip)
        assertEquals(AlvrHud.Status.SEARCHING, h.status)
    }

    @Test fun knowsEveryAlvrMessage() {
        fun s(msg: String) = AlvrHud.parse("ALVR v20.14.1\nhostname: a\nIP: b\n\n$msg").status
        assertEquals(AlvrHud.Status.CONNECTED, s("Successful connection!\nPlease wait..."))
        assertEquals(AlvrHud.Status.STARTING, s("The stream will begin soon\nPlease wait..."))
        assertEquals(AlvrHud.Status.RESTARTING, s("The streamer is restarting\nPlease wait..."))
        assertEquals(AlvrHud.Status.DISCONNECTED, s("The streamer has disconnected."))
        assertEquals(AlvrHud.Status.TIMEOUT, s("Connection timeout."))
        assertEquals(AlvrHud.Status.NETWORK, s("Cannot connect to the streamer.\nNetwork error."))
        assertEquals(AlvrHud.Status.SEARCHING, s("Trying to connect to localhost..."))
        val e = AlvrHud.parse("ALVR v20.14.1\nhostname: a\nIP: b\n\nConnection error:\nversion mismatch\nCheck the PC for more details")
        assertEquals(AlvrHud.Status.ERROR, e.status)
        assertEquals("version mismatch", e.detail)
    }

    @Test fun oddTextDoesNotBreak() {
        val h = AlvrHud.parse("")
        assertEquals("", h.hostname)
        assertEquals(AlvrHud.Status.OTHER, h.status)
    }
}

class TouchMapperHandTest {
    @Test fun pinchIsTheTriggerAndAFistIsTheGrip() {
        val m = TouchMapper(); m.changes()
        m.hand(right = true, trigger = 1f, grip = 0f)
        assertEquals(1f, m.value(Button.RIGHT_TRIGGER))
        m.hand(right = false, trigger = 0f, grip = 1f)
        assertEquals(1f, m.value(Button.LEFT_GRIP))
        // The gamepad and the hand together: whichever presses more.
        m.key(KeyEvent.KEYCODE_BUTTON_R1, true)
        m.hand(right = true, trigger = 0f, grip = 0f)
        assertEquals(1f, m.value(Button.RIGHT_GRIP))
        assertEquals(0f, m.value(Button.RIGHT_TRIGGER))
    }
}
