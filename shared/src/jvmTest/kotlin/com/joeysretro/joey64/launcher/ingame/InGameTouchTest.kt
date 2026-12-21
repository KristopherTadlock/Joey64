package com.joeysretro.joey64.launcher.ingame

import androidx.compose.ui.geometry.Rect
import com.joeysretro.joey64.touch.TouchControl
import com.joeysretro.joey64.touch.TouchControls
import com.joeysretro.joey64.touch.TouchSettings
import com.joeysretro.joey64.touch.TouchShow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InGameTouchTest {
    private class Harness(
        val routeToTouchControls: Boolean = true,
        val hasTouchscreen: Boolean = true,
    ) {
        val ticker = ManualTicker()
        val model = InGameUiModel(clock = { ticker.now }, ticker = ticker)
        val opened = mutableListOf<InGameUiModel.Tap>()
        val inputs = mutableListOf<Pair<Int, Pair<Float, Float>?>>()
        val controls = TouchControls(
            ticker = ticker,
            host = object : TouchControls.Host {
                override fun onTouchInput(bits: Int, stick: Pair<Float, Float>?) { inputs += bits to stick }
                override fun onTouchAction(c: TouchControl, down: Boolean) {}
                override fun onEmptyTap(downX: Float, downY: Float, upX: Float, upY: Float) {
                    router.emptyTap(downX, downY, upX, upY)
                }
            },
        )
        val router: InGameTouch = InGameTouch(
            model = model,
            touchControls = { controls },
            touchActive = { model.screen == null },
            hasTouchscreen = { hasTouchscreen },
            routeToTouchControls = routeToTouchControls,
            openTap = { opened += it },
        )

        init {
            model.touchControls = controls
            controls.resize(832f, 374f)
        }

        fun showAchievement() {
            model.show(InGamePopup("ach-7", InGamePopup.Kind.Achievement, "Unlocked", "x", ""))
            model.popupBox = Rect(0f, 0f, 200f, 60f)
        }

        fun finger(action: InGameTouch.Action, x: Float, y: Float, first: Boolean = false, last: Boolean = false) =
            router.finger(InGameTouch.Finger(1, action, x, y, first = first, last = last))
    }

    @Test fun `down and up on the same pop-up opens achievements`() {
        val h = Harness(routeToTouchControls = false)
        h.showAchievement()
        assertEquals(InGameTouch.Result.TapOpened, h.finger(InGameTouch.Action.Down, 50f, 30f, first = true))
        assertEquals(InGameTouch.Result.TapOpened, h.finger(InGameTouch.Action.Up, 50f, 30f, last = true))
        assertEquals(1, h.opened.size)
        assertTrue(h.opened.single() is InGameUiModel.Tap.Popup)
    }

    @Test fun `down on one and up on another does nothing`() {
        val h = Harness(routeToTouchControls = false)
        h.showAchievement()
        h.finger(InGameTouch.Action.Down, 50f, 30f, first = true)
        h.finger(InGameTouch.Action.Up, 400f, 200f, last = true)
        assertTrue(h.opened.isEmpty())
    }

    @Test fun `cancel clears the tap`() {
        val h = Harness(routeToTouchControls = false)
        h.showAchievement()
        h.finger(InGameTouch.Action.Down, 50f, 30f, first = true)
        h.finger(InGameTouch.Action.Cancel, 50f, 30f)
        h.finger(InGameTouch.Action.Up, 50f, 30f, last = true)
        assertTrue(h.opened.isEmpty())
    }

    @Test fun `sign-in expired opens sign-in`() {
        val h = Harness(routeToTouchControls = false)
        h.model.show(InGamePopup("ra", InGamePopup.Kind.Account, "", "Sign-in expired", ""))
        h.model.popupBox = Rect(0f, 0f, 200f, 60f)
        h.finger(InGameTouch.Action.Down, 50f, 30f, first = true)
        h.finger(InGameTouch.Action.Up, 50f, 30f, last = true)
        assertEquals(1, h.opened.size)
        assertTrue(InGameTouch.signsIn(h.opened.single()))
    }

    @Test fun `a plain pop-up tap does nothing`() {
        val h = Harness(routeToTouchControls = false)
        h.model.show(InGamePopup("saved", InGamePopup.Kind.Saved, "", "Slot 1 saved", ""))
        h.model.popupBox = Rect(0f, 0f, 200f, 60f)
        assertEquals(InGameTouch.Result.Pass, h.finger(InGameTouch.Action.Down, 50f, 30f, first = true))
        assertEquals(InGameTouch.Result.Pass, h.finger(InGameTouch.Action.Up, 50f, 30f, last = true))
        assertTrue(h.opened.isEmpty())
    }

    @Test fun `nothing is taken for taps while a screen is up`() {
        val h = Harness()
        h.showAchievement()
        h.model.screen = PauseScreen.Menu()
        assertEquals(InGameTouch.Result.Scene, h.finger(InGameTouch.Action.Down, 50f, 30f, first = true))
        assertEquals(InGameTouch.Result.Scene, h.finger(InGameTouch.Action.Up, 50f, 30f, last = true))
        assertTrue(h.opened.isEmpty())
        assertFalse(h.router.emptyTap(50f, 30f, 50f, 30f))
    }

    @Test fun `no touchscreen takes nothing`() {
        val h = Harness(hasTouchscreen = false)
        h.showAchievement()
        assertEquals(InGameTouch.Result.Pass, h.finger(InGameTouch.Action.Down, 50f, 30f, first = true))
        assertTrue(h.opened.isEmpty())
    }

    @Test fun `shown controls take fingers and an empty tap opens the pop-up under them`() {
        val h = Harness()
        h.showAchievement()
        h.controls.apply(TouchSettings(show = TouchShow.Always), controllerConnected = false)
        h.controls.setActive(true)
        assertTrue(h.controls.showing)
        // A finger on no control, down and up over the pop-up box: the empty tap opens it.
        h.model.popupBox = Rect(350f, 150f, 550f, 210f)
        assertEquals(InGameTouch.Result.Touch, h.finger(InGameTouch.Action.Down, 416f, 187f, first = true))
        assertEquals(InGameTouch.Result.Touch, h.finger(InGameTouch.Action.Up, 416f, 187f, last = true))
        assertEquals(1, h.opened.size)
    }

    @Test fun `a touch while controls are hidden shows them and goes no further`() {
        val h = Harness()
        h.controls.apply(TouchSettings(show = TouchShow.NoController), controllerConnected = true)
        h.controls.setActive(true)
        assertTrue(h.controls.hidden)
        assertFalse(h.controls.showing)
        assertEquals(InGameTouch.Result.HiddenShown, h.finger(InGameTouch.Action.Down, 400f, 200f, first = true))
        assertTrue(h.controls.showing)
        assertTrue(h.inputs.isEmpty())
    }

    @Test fun `never shown controls pass touches through`() {
        val h = Harness()
        h.controls.apply(TouchSettings(show = TouchShow.Never), controllerConnected = false)
        h.controls.setActive(true)
        assertEquals(InGameTouch.Result.Pass, h.finger(InGameTouch.Action.Down, 400f, 200f, first = true))
    }

    @Test fun `badges and timer open achievements, newest badge first`() {
        assertTrue(InGameTouch.opensAchievements(InGameUiModel.Tap.Badges(7)))
        assertTrue(InGameTouch.opensAchievements(InGameUiModel.Tap.Timer))
        assertFalse(
            InGameTouch.opensAchievements(
                InGameUiModel.Tap.Popup(InGamePopup("v", InGamePopup.Kind.Volume, "", "50%", ""))))
    }
}
