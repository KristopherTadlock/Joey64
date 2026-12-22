package com.joeysretro.joey64.launcher.controls

import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Item 8: a capture registered after the router sees keys first (hooks run reverse-registration). */
class CaptureHooksTest {
    @Test fun captureSeesKeyBeforeRouterAndCancelRestores() {
        val hooks = InputHooks()
        val seen = ArrayList<String>()
        hooks.register(key = { seen += "router"; true })
        val capture = hooks.register(key = { seen += "capture"; true })
        val e = PadKeyEvent(1, PadKey.BUTTON_A, true, fromPad = true)
        assertTrue(hooks.key(e))
        assertEquals(listOf("capture"), seen)
        capture.cancel()
        assertTrue(hooks.key(e))
        assertEquals(listOf("capture", "router"), seen)
    }

    @Test fun unconsumedCaptureFallsThrough() {
        val hooks = InputHooks()
        hooks.register(key = { true })
        hooks.register(key = { false })
        assertTrue(hooks.key(PadKeyEvent(1, PadKey.BUTTON_B, true, fromPad = true)))
        val empty = InputHooks()
        assertFalse(empty.key(PadKeyEvent(1, PadKey.BUTTON_B, true, fromPad = true)))
    }
}
