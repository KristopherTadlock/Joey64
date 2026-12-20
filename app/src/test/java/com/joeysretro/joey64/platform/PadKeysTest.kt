package com.joeysretro.joey64.platform

import android.view.KeyEvent
import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** PadKey/PadAxis are the persisted codes; they must stay Android's numbers exactly. */
class PadKeysTest {
    @Test fun keysAreAndroids() {
        assertEquals(KeyEvent.KEYCODE_HOME, PadKey.HOME)
        assertEquals(KeyEvent.KEYCODE_BACK, PadKey.BACK)
        assertEquals(KeyEvent.KEYCODE_DPAD_UP, PadKey.DPAD_UP)
        assertEquals(KeyEvent.KEYCODE_DPAD_DOWN, PadKey.DPAD_DOWN)
        assertEquals(KeyEvent.KEYCODE_DPAD_LEFT, PadKey.DPAD_LEFT)
        assertEquals(KeyEvent.KEYCODE_DPAD_RIGHT, PadKey.DPAD_RIGHT)
        assertEquals(KeyEvent.KEYCODE_DPAD_CENTER, PadKey.DPAD_CENTER)
        assertEquals(KeyEvent.KEYCODE_VOLUME_UP, PadKey.VOLUME_UP)
        assertEquals(KeyEvent.KEYCODE_VOLUME_DOWN, PadKey.VOLUME_DOWN)
        assertEquals(KeyEvent.KEYCODE_POWER, PadKey.POWER)
        assertEquals(KeyEvent.KEYCODE_ENTER, PadKey.ENTER)
        assertEquals(KeyEvent.KEYCODE_MENU, PadKey.MENU)
        assertEquals(KeyEvent.KEYCODE_PAGE_UP, PadKey.PAGE_UP)
        assertEquals(KeyEvent.KEYCODE_PAGE_DOWN, PadKey.PAGE_DOWN)
        assertEquals(KeyEvent.KEYCODE_BUTTON_A, PadKey.BUTTON_A)
        assertEquals(KeyEvent.KEYCODE_BUTTON_B, PadKey.BUTTON_B)
        assertEquals(KeyEvent.KEYCODE_BUTTON_C, PadKey.BUTTON_C)
        assertEquals(KeyEvent.KEYCODE_BUTTON_X, PadKey.BUTTON_X)
        assertEquals(KeyEvent.KEYCODE_BUTTON_Y, PadKey.BUTTON_Y)
        assertEquals(KeyEvent.KEYCODE_BUTTON_Z, PadKey.BUTTON_Z)
        assertEquals(KeyEvent.KEYCODE_BUTTON_L1, PadKey.BUTTON_L1)
        assertEquals(KeyEvent.KEYCODE_BUTTON_R1, PadKey.BUTTON_R1)
        assertEquals(KeyEvent.KEYCODE_BUTTON_L2, PadKey.BUTTON_L2)
        assertEquals(KeyEvent.KEYCODE_BUTTON_R2, PadKey.BUTTON_R2)
        assertEquals(KeyEvent.KEYCODE_BUTTON_THUMBL, PadKey.BUTTON_THUMBL)
        assertEquals(KeyEvent.KEYCODE_BUTTON_THUMBR, PadKey.BUTTON_THUMBR)
        assertEquals(KeyEvent.KEYCODE_BUTTON_START, PadKey.BUTTON_START)
        assertEquals(KeyEvent.KEYCODE_BUTTON_SELECT, PadKey.BUTTON_SELECT)
        assertEquals(KeyEvent.KEYCODE_BUTTON_MODE, PadKey.BUTTON_MODE)
        assertEquals(KeyEvent.KEYCODE_NUMPAD_ENTER, PadKey.NUMPAD_ENTER)
        assertEquals(KeyEvent.KEYCODE_BUTTON_1, PadKey.BUTTON_1)
        assertEquals(KeyEvent.KEYCODE_BUTTON_6, PadKey.BUTTON_6)
        assertEquals(KeyEvent.KEYCODE_BUTTON_7, PadKey.BUTTON_7)
        assertEquals(KeyEvent.KEYCODE_BUTTON_16, PadKey.BUTTON_16)
    }

    @Test fun gamepadButtonBoundaries() {
        // KeyEvent.isGamepadButton's ranges (the stubbed android.jar cannot
        // run it here, so the boundaries are pinned against the constants
        // keysAreAndroids already proved equal to Android's).
        for (code in listOf(PadKey.BUTTON_A, PadKey.BUTTON_MODE, PadKey.BUTTON_1, PadKey.BUTTON_16)) {
            assertTrue("$code", PadKey.isGamepadButton(code))
        }
        for (code in listOf(PadKey.BUTTON_A - 1, PadKey.BUTTON_MODE + 1, PadKey.BUTTON_1 - 1, PadKey.BUTTON_16 + 1)) {
            assertFalse("$code", PadKey.isGamepadButton(code))
        }
    }

    @Test fun axesAreAndroids() {
        assertEquals(MotionEvent.AXIS_X, PadAxis.X)
        assertEquals(MotionEvent.AXIS_Y, PadAxis.Y)
        assertEquals(MotionEvent.AXIS_Z, PadAxis.Z)
        assertEquals(MotionEvent.AXIS_RX, PadAxis.RX)
        assertEquals(MotionEvent.AXIS_RZ, PadAxis.RZ)
        assertEquals(MotionEvent.AXIS_HAT_X, PadAxis.HAT_X)
        assertEquals(MotionEvent.AXIS_HAT_Y, PadAxis.HAT_Y)
        assertEquals(MotionEvent.AXIS_LTRIGGER, PadAxis.LTRIGGER)
        assertEquals(MotionEvent.AXIS_RTRIGGER, PadAxis.RTRIGGER)
        assertEquals(MotionEvent.AXIS_GAS, PadAxis.GAS)
        assertEquals(MotionEvent.AXIS_BRAKE, PadAxis.BRAKE)
    }
}
