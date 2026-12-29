package com.joeysretro.joey64.launcher.host

import androidx.compose.ui.text.input.TextFieldValue
import com.joeysretro.joey64.launcher.controls.UiInput
import com.joeysretro.joey64.launcher.keyboard.SharedTextEntry
import com.joeysretro.joey64.launcher.keyboard.TextSession
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent
import com.joeysretro.joey64.platform.Scheduler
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
        assertFalse(router.hook(event(PadKey.BACK)) { false })
        assertFalse(router.unconsumedBack(event(PadKey.BACK, down = true)))
        assertTrue(router.unconsumedBack(event(PadKey.BACK, down = false)))
        assertEquals(listOf("handler"), seen)
    }

    /** A menu over a game as InGameHost has it: [backs] counts how often Back closed something. */
    private class Menu(popups: Int = 0) {
        var backs = 0
        private val never = object : Scheduler {
            override fun postDelayed(delayMs: Long, task: () -> Unit) = Scheduler.Handle {}
        }
        private val dispatcher = BackDispatcher { backs++ }
        private val router = ScreenKeyRouter(keyboard = { null }, backDispatcher = { dispatcher }, popupWindows = { popups })
        private val ui = UiInput(never, clock = { 0L }, sink = { router.unconsumedBack(it) })
        init { ui.hooks.register(key = { e -> router.hook(e) { false } }) }
        fun key(code: Int, down: Boolean, at: Long, device: Int = 1, canceled: Boolean = false) {
            ui.key(PadKeyEvent(device, code, down, downTime = at, time = at, canceled = canceled, fromPad = true))
        }
    }

    @Test fun theReleaseOfTheBackThatOpenedTheMenuLeavesItOpen() {
        val menu = Menu()
        menu.key(PadKey.BACK, down = false, at = 100) // its press opened the menu, over the game
        assertEquals(0, menu.backs)
        menu.key(PadKey.BACK, down = true, at = 200)
        menu.key(PadKey.BACK, down = false, at = 200)
        assertEquals(1, menu.backs)
    }

    @Test fun aBHeldWhileTheMenuOpensLeavesItOpen() {
        val menu = Menu()
        menu.key(PadKey.BUTTON_B, down = false, at = 100)
        assertEquals(0, menu.backs)
        menu.key(PadKey.BUTTON_B, down = true, at = 200)
        menu.key(PadKey.BUTTON_B, down = false, at = 200)
        assertEquals(1, menu.backs)
    }

    @Test fun aKeyboardsEscapeGoesBack() {
        val menu = Menu()
        menu.key(PadKey.ESCAPE, down = true, at = 100)
        menu.key(PadKey.ESCAPE, down = false, at = 100)
        assertEquals(1, menu.backs)
    }

    @Test fun anotherDevicesPressIsNotThisReleases() {
        val menu = Menu()
        menu.key(PadKey.BACK, down = true, at = 200, device = 2)
        menu.key(PadKey.BACK, down = false, at = 100, device = 1)
        assertEquals(0, menu.backs)
        menu.key(PadKey.BACK, down = false, at = 200, device = 2)
        assertEquals(1, menu.backs)
    }

    @Test fun aCanceledReleaseGoesNowhere() {
        val menu = Menu()
        menu.key(PadKey.BACK, down = true, at = 100)
        menu.key(PadKey.BACK, down = false, at = 100, canceled = true)
        assertEquals(0, menu.backs)
    }

    @Test fun aPopupsBackNeedsItsPressToo() {
        val menu = Menu(popups = 1)
        menu.key(PadKey.BACK, down = false, at = 100)
        assertEquals(0, menu.backs)
        menu.key(PadKey.BACK, down = true, at = 200)
        menu.key(PadKey.BACK, down = false, at = 200)
        assertEquals(1, menu.backs)
    }

    @Test fun aBNothingInThePopupTookClosesIt() {
        val menu = Menu(popups = 1)
        menu.key(PadKey.BUTTON_B, down = false, at = 100) // pressed before the popup was there
        assertEquals(0, menu.backs)
        menu.key(PadKey.BUTTON_B, down = true, at = 200)
        assertEquals(0, menu.backs)
        menu.key(PadKey.BUTTON_B, down = false, at = 200)
        assertEquals(1, menu.backs)
    }

    @Test fun aBThePopupTookIsItsOwn() {
        var backs = 0
        val router = ScreenKeyRouter(keyboard = { null }, backDispatcher = { BackDispatcher { backs++ } }, popupWindows = { 1 })
        for (down in listOf(true, false)) assertTrue(router.hook(event(PadKey.BUTTON_B, down)) { true })
        // Its press found nothing with focus, its release did: the popup has it.
        assertTrue(router.hook(event(PadKey.BUTTON_B, down = true)) { false })
        assertTrue(router.hook(event(PadKey.BUTTON_B, down = false)) { true })
        assertEquals(0, backs)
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
