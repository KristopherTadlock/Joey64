package com.joeysretro.joey64.linux.game

import com.joeysretro.joey64.controls.ConnectSettings
import com.joeysretro.joey64.controls.ControlsSet
import com.joeysretro.joey64.controls.DeviceChoice
import com.joeysretro.joey64.controls.NewPadCard
import com.joeysretro.joey64.game.Ticker
import com.joeysretro.joey64.launcher.ingame.InGamePopup
import com.joeysretro.joey64.launcher.ingame.InGameUiModel
import com.joeysretro.joey64.launcher.ingame.MenuRow
import com.joeysretro.joey64.launcher.ingame.PauseActions
import com.joeysretro.joey64.launcher.ingame.PauseScreen
import com.joeysretro.joey64.linux.shell.ShellDisplay
import com.joeysretro.joey64.linux.shell.ShellMainDispatcher
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class FakeActions : PauseActions {
    val picked = ArrayList<Int>()
    override fun newPadPick(player: Int) { picked += player }
    override fun resume() {}
    override fun openSave() {}
    override fun openLoad() {}
    override fun openGameSettings() {}
    override fun closeGameSettings() {}
    override fun restartNow() {}
    override fun restartLater() {}
    override fun openCheats() {}
    override fun closeCheats() {}
    override fun openAchievements() {}
    override fun closeAchievements() {}
    override fun closeSignIn() {}
    override fun pressGameShark() {}
    override fun reset() {}
    override fun quit() {}
    override fun backToMenu(from: MenuRow) {}
    override fun pick(save: Boolean, slot: Int) {}
}

/** Item 3's overlay texture, faked: records configure/publish/visible/clear and dirty tiles. */
internal class FakeBridge(private val w: Int, private val h: Int) : UiLayerProducer.Bridge {
    val buffers = Array(3) { ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder()) }
    var slot = 0
    var configured = 0
    var cleared = 0
    val publishes = mutableListOf<LongArray>()
    val visibility = mutableListOf<Boolean>()
    override fun configure(w: Int, h: Int): Boolean { configured++; return true }
    override fun buffer(slot: Int): ByteBuffer = buffers[slot]
    override fun acquire(): Int = slot.also { slot = (slot + 1) % 3 }
    override fun publish(slot: Int, dirtyTiles: LongArray) { publishes += dirtyTiles }
    override fun setVisible(visible: Boolean) { visibility += visible }
    override fun clear() { cleared++ }
}

class InGameSceneUpdateTest {
    internal class Harness {
        val display = ShellDisplay.of(640, 480, panelRotation = 0)
        val dispatcher = ShellMainDispatcher(Thread.currentThread()) {}
        var nowMs = 0L
        val ticker = object : Ticker {
            override fun after(delayMs: Long, run: () -> Unit) = object : Ticker.Handle {
                override fun cancel() {}
            }
        }
        val model = InGameUiModel(clock = { nowMs }, ticker = ticker, allowGpuTrial = false)
        val bridge = FakeBridge(display.logicalWidth, display.logicalHeight)
        internal val actions = FakeActions()
        val scene = InGameScene(
            display = display,
            dispatcher = dispatcher,
            platform = null,
            model = model,
            actions = actions,
            refreshHz = 60,
            hasTouchscreen = { false },
            clockMs = { nowMs },
            producerFactory = { render ->
                UiLayerProducer(display.logicalWidth, display.logicalHeight, render, bridge)
                    .takeIf { it.open() }
            },
        )

        fun tick(nano: Long = nowMs * 1_000_000) {
            // Compose delivers state writes from AWT's event thread (SceneHostTest); the real
            // loop is woken when it has. Let it finish, or a turn may come too early.
            java.awt.EventQueue.invokeAndWait {}
            dispatcher.drain()
            scene.tick(nano)
            dispatcher.drain()
        }
    }

    @Test fun `no render or upload with nothing shown, scene made on first show`() {
        val h = Harness()
        h.tick()
        assertFalse(h.scene.created)
        assertEquals(0, h.bridge.configured)
        assertTrue(h.bridge.publishes.isEmpty())
        h.model.show(InGamePopup("saved", InGamePopup.Kind.Saved, "Save state", "Slot 1 saved", ""))
        h.tick()
        assertTrue(h.scene.created)
        assertEquals(1, h.bridge.configured)
        assertTrue(h.bridge.visibility.last())
        assertTrue(h.bridge.publishes.isNotEmpty())
    }

    @Test fun `running renders at most 30 a second, paused at refresh`() {
        val h = Harness()
        h.model.show(InGamePopup("volume", InGamePopup.Kind.Volume, "", "50%", "", bar = 0.5f))
        h.tick(0)
        val first = h.bridge.publishes.size
        // A change 16 ms later (one 60 Hz frame) is capped while running.
        h.model.show(InGamePopup("volume", InGamePopup.Kind.Volume, "", "60%", "", bar = 0.6f))
        h.nowMs = 16
        h.tick(16_000_000)
        assertEquals(first, h.bridge.publishes.size)
        h.nowMs = 34
        h.tick(34_000_000)
        assertTrue(h.bridge.publishes.size > first)
        // Paused: a change renders at the next refresh.
        h.model.screen = PauseScreen.Menu()
        h.nowMs = 50
        h.tick(50_000_000)
        val pausedFirst = h.bridge.publishes.size
        h.model.title = "Other"
        h.nowMs = 67
        h.tick(67_000_000)
        assertTrue(h.bridge.publishes.size >= pausedFirst)
    }

    @Test fun `uploads cover only dirty tiles after the first`() {
        val h = Harness()
        h.model.show(InGamePopup("saved", InGamePopup.Kind.Saved, "Save state", "Slot 1 saved", ""))
        h.tick(0)
        val firstDirty = h.bridge.publishes.last().sumOf { it.countOneBits() }
        h.model.show(InGamePopup("saved", InGamePopup.Kind.Saved, "Save state", "Slot 2 saved", ""))
        h.nowMs = 100
        val before = h.bridge.publishes.size
        h.tick(100_000_000)
        assertEquals(before + 1, h.bridge.publishes.size, "the change renders on the next turn")
        val secondDirty = h.bridge.publishes.last().sumOf { it.countOneBits() }
        assertTrue(secondDirty < firstDirty, "second upload $secondDirty tiles < first $firstDirty")
    }

    @Test fun `scene disposed after five seconds with nothing shown, at once on menu close`() {
        val h = Harness()
        h.model.show(InGamePopup("saved", InGamePopup.Kind.Saved, "Save state", "Slot 1 saved", ""))
        h.tick(0)
        assertTrue(h.scene.created)
        h.model.hide("saved")
        h.nowMs = 1_000
        h.tick(1_000_000_000)
        assertTrue(h.scene.created)
        assertFalse(h.bridge.visibility.last())
        h.nowMs = 5_999
        h.tick(5_999_000_000)
        assertTrue(h.scene.created)
        h.nowMs = 6_000
        h.tick(6_000_000_000)
        assertFalse(h.scene.created)
        assertEquals(1, h.bridge.cleared)
        // Menu close with nothing else up disposes at once.
        h.model.screen = PauseScreen.Menu()
        h.nowMs = 6_050
        h.tick(6_050_000_000)
        assertTrue(h.scene.created)
        h.model.screen = null
        h.nowMs = 6_100
        h.tick(6_100_000_000)
        assertFalse(h.scene.created)
        // Showing again recreates it.
        h.model.screen = PauseScreen.Menu()
        h.tick(6_100_000_000)
        assertTrue(h.scene.created)
        assertEquals(3, h.bridge.configured)
        h.scene.close()
        assertFalse(h.scene.created)
    }

    @Test fun `pad goes to the scene only while a screen is up`() {
        val h = Harness()
        val down = PadKeyEvent(device = 1, code = PadKey.BUTTON_A, down = true)
        assertFalse(h.scene.padEvent(down))
        h.model.screen = PauseScreen.Menu()
        h.tick(0)
        assertTrue(h.scene.padEvent(down))
        h.model.screen = null
        assertFalse(h.scene.padEvent(down))
        h.scene.close()
    }

    @Test fun `the first press in a card moves in it`() {
        val h = Harness()
        val card = NewPadCard(ControlsSet.defaults(), DeviceChoice.Pad("pad", "Pad"), seen = false, layout = null, settings = ConnectSettings())
        h.model.screen = PauseScreen.NewPad(card)
        fun turns(n: Int) = repeat(n) { h.nowMs += 17; h.tick() }
        fun press(code: Int) {
            val since = h.nowMs
            for (down in listOf(true, false)) {
                h.scene.padEvent(PadKeyEvent(device = 1, code = code, down = down, downTime = since, time = h.nowMs))
                turns(3)
            }
        }
        turns(60)
        press(PadKey.DPAD_DOWN)
        press(PadKey.BUTTON_A)
        assertEquals(listOf(1), h.actions.picked)
        h.scene.close()
    }

    @Test fun `pointer taken only with a touchscreen`() {
        val h = Harness()
        val ev = com.joeysretro.joey64.platform.PointerEvent(
            com.joeysretro.joey64.platform.PointerAction.DOWN, 0,
            listOf(com.joeysretro.joey64.platform.Pointer(1, 10f, 10f)))
        assertFalse(h.scene.pointer(ev))
        h.scene.close()
    }
}

class InGameSceneFailureTest {
    /** A menu's first picture throws out of the render itself: it must cost the menu, not the game under it. */
    @Test fun `a menu that can't be drawn goes back to the game`() {
        val h = InGameSceneUpdateTest.Harness()
        var resumed = 0
        val actions = object : PauseActions by FakeActions() {
            override fun resume() { resumed++; h.model.screen = null }
        }
        val scene = InGameScene(
            display = h.display, dispatcher = h.dispatcher, platform = null, model = h.model, actions = actions,
            hasTouchscreen = { false }, clockMs = { h.nowMs },
            producerFactory = { _ ->
                UiLayerProducer(h.display.logicalWidth, h.display.logicalHeight, { _, _ -> error("a broken menu") }, h.bridge)
                    .takeIf { it.open() }
            },
        )
        h.model.screen = PauseScreen.Menu()
        assertFalse(scene.tick(0))
        assertEquals(0, resumed)
        scene.tick(16_000_000)
        assertEquals(1, resumed)
        assertFalse(scene.created)
        scene.tick(32_000_000)
        assertEquals(1, resumed, "once")
        scene.close()
    }
}

class NoGpuTrialOnLinuxTest {
    @Test fun `gpu trial cards never show on linux`() {
        val ticker = object : Ticker {
            override fun after(delayMs: Long, run: () -> Unit) = object : Ticker.Handle {
                override fun cancel() {}
            }
        }
        val model = InGameUiModel(clock = { 0L }, ticker = ticker, allowGpuTrial = false)
        model.screen = PauseScreen.GpuTry("a", "b", false, emptyList(), 0.5f)
        assertEquals(null, model.screen)
        model.screen = PauseScreen.GpuNone(emptyList(), reportsOn = true)
        assertEquals(null, model.screen)
        assertFalse(model.anythingShown.value)
        // And Linux session/scene code constructs neither card.
        val linux = java.io.File("src/main/kotlin/com/joeysretro/joey64/linux")
        val offenders = linux.walkTopDown().filter { it.extension == "kt" }
            .filter { Regex("PauseScreen\\.(GpuTry|GpuNone)\\s*\\(").containsMatchIn(it.readText()) }
            .map { it.name }.toList()
        assertEquals(emptyList(), offenders)
    }
}

class InputRoutingTest {
    @Test fun `pad to scene only while screen up, pointer only with touchscreen`() {
        val h = InGameSceneUpdateTest.Harness()
        val down = PadKeyEvent(device = 1, code = PadKey.BUTTON_A, down = true)
        assertFalse(h.scene.padEvent(down))
        h.model.screen = PauseScreen.Menu()
        h.tick(0)
        assertTrue(h.scene.padEvent(down))
        val ev = com.joeysretro.joey64.platform.PointerEvent(
            com.joeysretro.joey64.platform.PointerAction.DOWN, 0,
            listOf(com.joeysretro.joey64.platform.Pointer(1, 10f, 10f)))
        assertFalse(h.scene.pointer(ev))
        h.scene.close()
    }
}
