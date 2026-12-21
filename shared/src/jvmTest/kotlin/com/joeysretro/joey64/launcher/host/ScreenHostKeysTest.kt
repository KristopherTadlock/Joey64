package com.joeysretro.joey64.launcher.host

import androidx.compose.ui.text.input.TextFieldValue
import com.joeysretro.joey64.launcher.keyboard.SharedTextEntry
import com.joeysretro.joey64.launcher.keyboard.TextSession
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The key order (sections 2.5/3.3/6.4) without a scene: raw in popups, keyboard first, Back last. */
class ScreenHostKeysTest {
    private fun event(code: Int, down: Boolean = true) =
        PadKeyEvent(device = 1, code = code, down = down, downTime = 100, time = 100, fromPad = true)

    @Test fun rawCodesReachPopupAndNormalisedReachPage() {
        var popups = 1
        val router = ScreenKeyRouter(keyboard = { null }, backDispatcher = { null }, popupWindows = { popups })
        val scene = ArrayList<Int>()
        // In a popup the hook takes the raw A before the normaliser.
        assertTrue(router.hook(event(PadKey.BUTTON_A)) { scene += it.code; true })
        assertEquals(listOf(PadKey.BUTTON_A), scene)
        // On a page the hook passes, so the normaliser turns A into DPAD centre.
        popups = 0
        assertFalse(router.hook(event(PadKey.BUTTON_A)) { scene += it.code; true })
        assertEquals(listOf(PadKey.BUTTON_A), scene)
    }

    @Test fun unconsumedBackReachesDispatcher() {
        val seen = ArrayList<String>()
        val dispatcher = BackDispatcher { seen += "root" }
        dispatcher.register(true) { seen += "handler" }
        val router = ScreenKeyRouter(keyboard = { null }, backDispatcher = { dispatcher }, popupWindows = { 0 })
        assertFalse(router.unconsumedBack(event(PadKey.BACK, down = true)))
        assertTrue(router.unconsumedBack(event(PadKey.BACK, down = false)))
        assertEquals(listOf("handler"), seen)
    }

    @Test fun keyboardSeesKeysFirstAndBNeverReachesIt() {
        var value = TextFieldValue("")
        var cancelled = false
        val entry = SharedTextEntry()
        entry.open(TextSession(
            TextSession.Kind.Text, { value }, { value = it },
            onDone = {}, onCancel = { cancelled = true },
        ))
        val router = ScreenKeyRouter(keyboard = { entry }, backDispatcher = { null }, popupWindows = { 0 })
        val scene = ArrayList<Int>()
        // A types the highlighted key (q) and never reaches the scene.
        assertTrue(router.hook(event(PadKey.BUTTON_A)) { scene += it.code; true })
        assertEquals("q", value.text)
        assertEquals(emptyList(), scene)
        // B is the field intercept's: the hook passes it to the scene/normaliser.
        assertFalse(router.hook(event(PadKey.BUTTON_B)) { scene += it.code; true })
        assertFalse(cancelled)
    }

    @Test fun focusGuardRefusesDetached() {
        val router = ScreenKeyRouter(keyboard = { null }, backDispatcher = { null })
        assertFalse(router.requestRootFocus {
            throw IllegalStateException("FocusRequester is not initialized")
        })
        assertTrue(router.requestRootFocus { true })
    }
}
