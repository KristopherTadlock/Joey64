package com.joeysretro.joey64.launcher.controls

import android.view.InputDevice
import android.view.MotionEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Android runs the shared repeat/stick stages: framework repeats drop, joystick motion is consumed. */
class UiInputAdapterTest {
    @Test fun frameworkRepeatsAreDropped() {
        assertFalse(UiInputAdapterRules.dropKey(0))
        assertTrue(UiInputAdapterRules.dropKey(1))
        assertTrue(UiInputAdapterRules.dropKey(5))
    }

    @Test fun joystickMoveIsConsumedOtherMotionIsNot() {
        assertTrue(UiInputAdapterRules.consumeMotion(InputDevice.SOURCE_JOYSTICK, MotionEvent.ACTION_MOVE))
        assertTrue(UiInputAdapterRules.consumeMotion(
            InputDevice.SOURCE_JOYSTICK or InputDevice.SOURCE_GAMEPAD, MotionEvent.ACTION_MOVE))
        assertFalse(UiInputAdapterRules.consumeMotion(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE))
        assertFalse(UiInputAdapterRules.consumeMotion(InputDevice.SOURCE_JOYSTICK, MotionEvent.ACTION_DOWN))
    }
}
