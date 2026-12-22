package com.joeysretro.joey64.game

import com.joeysretro.joey64.controls.ControlsStore
import com.joeysretro.joey64.controls.DeviceChoice
import com.joeysretro.joey64.controls.FastForwardMode
import com.joeysretro.joey64.controls.HotkeyAction
import com.joeysretro.joey64.controls.Hotkeys
import com.joeysretro.joey64.controls.N64Button
import com.joeysretro.joey64.controls.PadInfo
import com.joeysretro.joey64.controls.PadRules
import com.joeysretro.joey64.controls.VibratorMotor
import com.joeysretro.joey64.controls.Vibrators
import com.joeysretro.joey64.platform.AxisValues
import com.joeysretro.joey64.platform.BundledAssets
import com.joeysretro.joey64.platform.JvmKeyValueStore
import com.joeysretro.joey64.platform.PadAxis
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent
import com.joeysretro.joey64.platform.PadMotionEvent
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Time that goes on only when a test says so. */
class FakeTicker : Ticker {
    private class Job(val at: Long, val run: () -> Unit, var cancelled: Boolean = false) : Ticker.Handle {
        override fun cancel() { cancelled = true }
    }
    private val jobs = ArrayList<Job>()
    var now = 0L
        private set

    override fun after(delayMs: Long, run: () -> Unit): Ticker.Handle = Job(now + delayMs, run).also { jobs += it }

    fun pass(ms: Long) {
        val until = now + ms
        while (true) {
            val next = jobs.filter { !it.cancelled && it.at <= until }.minByOrNull { it.at } ?: break
            jobs.remove(next)
            now = next.at
            next.run()
        }
        now = until
    }
}

private const val BUILT_IN = 1

class GameControlsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val fake = FakeGameHost()
    private val ticker = FakeTicker()
    private val here = ArrayList<PadInfo>()
    private val asked = ArrayList<String>()
    private val shaken = ArrayList<String>()
    private var menu = false
    private var shown = true
    private lateinit var store: ControlsStore

    private fun pad(id: Int, external: Boolean = true) = PadInfo(id, "pad-$id", "Pad $id", 0x1234, id, external, false, true,
        { codes -> BooleanArray(codes.size) { true } },
        setOf(PadAxis.X, PadAxis.Y, PadAxis.Z, PadAxis.RZ, PadAxis.LTRIGGER, PadAxis.RTRIGGER, PadAxis.HAT_X, PadAxis.HAT_Y), true)

    private val motors = object : Vibrators {
        private fun motor(name: String) = object : VibratorMotor {
            override val hasAmplitudeControl = true
            override fun vibrate(ms: Long, amplitude: Int) { shaken += "$name on" }
            override fun cancel() { shaken += "$name off" }
        }
        private val pads = HashMap<Int, VibratorMotor>()
        override fun pad(deviceId: Int) = pads.getOrPut(deviceId) { motor("pad $deviceId") }
        override fun device() = motor("device")
    }

    private val noAssets = object : BundledAssets {
        override fun open(name: String) = "".byteInputStream()
    }

    private fun controls(hotkeys: Hotkeys? = null, vararg pads: Int = intArrayOf(BUILT_IN), before: (ControlsStore, PadRules) -> Unit = { _, _ -> }): GameControls {
        for (p in pads) here += pad(p, external = p != BUILT_IN)
        val rules = PadRules({ here })
        store = ControlsStore(tmp.newFolder())
        hotkeys?.let { store.saveHotkeys(it) }
        before(store, rules)
        val play = object : GameControls.Play {
            override fun inGame() = true
            override fun quitting() = false
            override fun shown() = shown
            override fun menuOpen() = menu
            override fun openMenu() { asked += "menu" }
            override fun hotkey(action: HotkeyAction) { asked += action.name }
            override fun volume(step: Int) { asked += "volume $step" }
        }
        val c = GameControls(fake.host, store, rules, { id -> here.firstOrNull { it.id == id } }, { here },
            JvmKeyValueStore(tmp.newFolder(), "sticks"), ticker, play, motors, hardcore = { false }, clockMs = { ticker.now })
        c.begin("game", null, noAssets, CoreOptions(fake.host))
        fake.calls.clear()
        return c
    }

    private fun GameControls.press(device: Int, code: Int) = key(PadKeyEvent(device, code, true, fromPad = true))
    private fun GameControls.letGo(device: Int, code: Int) = key(PadKeyEvent(device, code, false, fromPad = true))
    private fun GameControls.move(device: Int, vararg axes: Pair<Int, Float>) = motion(PadMotionEvent(device, AxisValues.of(*axes)))

    /** The buttons [player] holds now, as the game was last told. */
    private fun held(player: Int): Int = fake.calls.lastOrNull { it.startsWith("setButtons($player,") }
        ?.substringAfter(',')?.removeSuffix(")")?.toInt() ?: 0
    private fun stick(player: Int): Pair<Int, Int> = fake.calls.last { it.startsWith("setAnalog($player,0,") }
        .removeSuffix(")").split(',').let { it[2].toInt() to it[3].toInt() }
    private fun bit(b: N64Button) = 1 shl b.retroBit
    private fun told(call: String) = fake.calls.count { it == call }

    // ---- a player's buttons and sticks ----

    @Test fun aButtonGoesDownAndUpInTheGame() {
        val c = controls()
        assertTrue(c.press(BUILT_IN, PadKey.BUTTON_A))
        assertEquals(bit(N64Button.A), held(0))
        c.letGo(BUILT_IN, PadKey.BUTTON_A)
        assertEquals(0, held(0))
    }

    @Test fun theLeftStickIsTheStickAndTheRightOneTheCButtons() {
        val c = controls()
        c.move(BUILT_IN, PadAxis.X to 1f)
        assertTrue(stick(0).first > 20000 && stick(0).second == 0, "${stick(0)}")
        c.move(BUILT_IN, PadAxis.Y to -1f)
        assertTrue(stick(0).first == 0 && stick(0).second < -20000, "${stick(0)}")
        c.move(BUILT_IN, PadAxis.RZ to -1f)
        assertEquals(bit(N64Button.CUp), held(0))
        c.move(BUILT_IN)
        assertEquals(0, held(0))
        assertEquals(0 to 0, stick(0))
    }

    @Test fun theHatIsTheDPad() {
        val c = controls()
        c.move(BUILT_IN, PadAxis.HAT_X to -1f)
        assertEquals(bit(N64Button.DLeft), held(0))
        c.move(BUILT_IN)
        assertEquals(0, held(0))
    }

    @Test fun aTriggerWithAnAxisPressesPastItsThresholdOnly() {
        val c = controls()
        c.move(BUILT_IN, PadAxis.LTRIGGER to 0.2f)
        // The key copy many pads send at the first touch.
        c.press(BUILT_IN, PadKey.BUTTON_L2)
        assertEquals(0, held(0))
        c.move(BUILT_IN, PadAxis.LTRIGGER to 0.9f)
        assertEquals(bit(N64Button.Z), held(0))
        c.move(BUILT_IN, PadAxis.LTRIGGER to 0f)
        assertEquals(0, held(0))
    }

    @Test fun aTriggerWithNoAxisIsAKey() {
        val c = controls()
        c.press(BUILT_IN, PadKey.BUTTON_L2)
        assertEquals(bit(N64Button.Z), held(0))
    }

    // ---- players ----

    @Test fun fourControllersPlayAsFourPlayers() {
        val c = controls(null, BUILT_IN, 2, 3, 4)
        for (id in 1..4) c.press(id, PadKey.BUTTON_A)
        for (p in 0..3) assertEquals(bit(N64Button.A), held(p), "player ${p + 1}")
        assertEquals(1, told("setPortsPresent(15)"))
        c.letGo(3, PadKey.BUTTON_A)
        assertEquals(listOf(bit(N64Button.A), bit(N64Button.A), 0, bit(N64Button.A)), (0..3).map { held(it) })
    }

    @Test fun aFifthControllerIsNoOnes() {
        val c = controls(null, BUILT_IN, 2, 3, 4, 5)
        for (id in 2..4) c.press(id, PadKey.BUTTON_B)
        assertFalse(c.press(5, PadKey.BUTTON_A))
        assertEquals(0, (0..3).count { held(it) == bit(N64Button.A) })
    }

    @Test fun aControllerThatJoinsKeepsItsPlayer() {
        val c = controls()
        here += pad(2)
        c.press(2, PadKey.BUTTON_A)
        assertEquals(bit(N64Button.A), held(1))
        assertEquals(0, held(0))
        assertEquals(1, told("setPortsPresent(3)"))
        assertEquals("pad-2", assertIs<DeviceChoice.Pad>(store.all().players[1].device).descriptor)
    }

    @Test fun aControllerSeenBeforeWithNoPlayerStaysUnused() {
        val c = controls(null, BUILT_IN, 2, before = { s, _ -> s.markPadSeen("pad-2") })
        assertFalse(c.press(2, PadKey.BUTTON_A))
        assertEquals(0, told("setPortsPresent(3)"))
    }

    @Test fun aControllerThatGoesLetsGoOfItsButtonsAndNoOthers() {
        val c = controls(null, BUILT_IN, 2)
        c.press(BUILT_IN, PadKey.BUTTON_A)
        c.press(2, PadKey.BUTTON_A)
        c.move(2, PadAxis.X to 1f)
        here.removeAll { it.id == 2 }
        c.padGone(2)
        assertEquals(0, held(1))
        assertEquals(0 to 0, stick(1))
        assertEquals(bit(N64Button.A), held(0))
        // The same pad back under a new id is the same player.
        here += PadInfo(9, "pad-2", "Pad 2", 0x1234, 2, true, false, true, { codes -> BooleanArray(codes.size) { true } }, setOf(PadAxis.X), true)
        c.press(9, PadKey.BUTTON_A)
        assertEquals(bit(N64Button.A), held(1))
    }

    @Test fun aLoneControllerPlaysAsTheBuiltInPlayer() {
        val c = controls(null, 2)
        c.press(2, PadKey.BUTTON_A)
        assertEquals(bit(N64Button.A), held(0))
    }

    // ---- hotkeys ----

    @Test fun aHotkeyIsNotTheGames() {
        val c = controls()
        c.press(BUILT_IN, PadKey.BUTTON_SELECT)
        c.press(BUILT_IN, PadKey.BUTTON_R1)
        assertEquals(listOf("Save"), asked)
        assertEquals(0, held(0))
        c.letGo(BUILT_IN, PadKey.BUTTON_R1); c.letGo(BUILT_IN, PadKey.BUTTON_SELECT)
        c.press(BUILT_IN, PadKey.BUTTON_R1)
        assertEquals(bit(N64Button.R), held(0))
        assertEquals(listOf("Save"), asked)
    }

    @Test fun theHatIsHotkeysWhileTheHotkeyButtonIsHeld() {
        val c = controls()
        c.press(BUILT_IN, PadKey.BUTTON_SELECT)
        c.move(BUILT_IN, PadAxis.HAT_X to 1f)
        assertEquals(listOf("NextSlot"), asked)
        assertEquals(0, held(0))
    }

    @Test fun theVolumeRepeatsWhileItsHotkeyIsHeld() {
        val c = controls()
        c.press(BUILT_IN, PadKey.BUTTON_SELECT)
        c.press(BUILT_IN, PadKey.DPAD_UP)
        assertEquals(listOf("volume 5"), asked)
        ticker.pass(GameControls.VOLUME_FIRST_REPEAT_MS + GameControls.VOLUME_REPEAT_MS)
        assertEquals(3, asked.size)
        c.letGo(BUILT_IN, PadKey.DPAD_UP)
        ticker.pass(10_000)
        assertEquals(3, asked.size)
    }

    @Test fun heldFastForwardEndsWithTheHotkeyButton() {
        val c = controls(Hotkeys(ffMode = FastForwardMode.Hold))
        c.press(BUILT_IN, PadKey.BUTTON_SELECT)
        c.press(BUILT_IN, PadKey.BUTTON_R2)
        assertTrue(c.fastForward)
        assertEquals(1, told("setFastForward(true)"))
        c.letGo(BUILT_IN, PadKey.BUTTON_SELECT)
        assertFalse(c.fastForward)
        assertEquals(1, told("setFastForward(false)"))
    }

    @Test fun aShortGameSharkTapIsLongEnoughForTheGame() {
        val h = Hotkeys()
        val c = controls(h.copy(keys = h.keys + (HotkeyAction.GameShark to PadKey.BUTTON_THUMBL)))
        c.press(BUILT_IN, PadKey.BUTTON_SELECT)
        c.press(BUILT_IN, PadKey.BUTTON_THUMBL)
        ticker.pass(20)
        c.letGo(BUILT_IN, PadKey.BUTTON_THUMBL)
        assertEquals(1, told("setGameShark(true)"))
        assertEquals(0, told("setGameShark(false)"))
        ticker.pass(GameControls.GAMESHARK_MIN_MS)
        assertEquals(1, told("setGameShark(false)"))
    }

    // ---- turbo, pause, rumble ----

    @Test fun turboButtonsAreTheHostsAndTheHotkeyTurnsThemOff() {
        val h = Hotkeys()
        val c = controls(h.copy(keys = h.keys + (HotkeyAction.Turbo to PadKey.BUTTON_THUMBR)), BUILT_IN, before = { s, rules ->
            val first = rules.firstSet()
            s.saveAll(first.with(0, first.players[0].copy(turbo = setOf(N64Button.A), turboSpeed = 15)))
        })
        c.begin("game", null, noAssets, CoreOptions(fake.host))
        assertEquals(1, told("setTurbo(0,${bit(N64Button.A)},15)"))
        assertEquals(1, told("setTurboOn(true)"))
        c.press(BUILT_IN, PadKey.BUTTON_SELECT)
        c.press(BUILT_IN, PadKey.BUTTON_THUMBR)
        assertEquals(1, told("setTurboOn(false)"))
    }

    @Test fun rumbleShakesThePadOfItsPlayerAndStopsWithThePause() {
        val c = controls(null, BUILT_IN, 2)
        c.press(2, PadKey.BUTTON_A)
        c.rumbleChanged(2)
        assertEquals(listOf("pad 2 on"), shaken)
        c.togglePause()
        assertTrue(c.paused)
        assertEquals(1, told("pause(true)"))
        assertEquals(listOf("pad 2 on", "pad 2 off"), shaken)
        c.rumbleChanged(2)
        assertEquals(2, shaken.size)
    }

    @Test fun nothingShakesOutOfSight() {
        val c = controls()
        c.press(BUILT_IN, PadKey.BUTTON_A)
        shown = false
        c.rumbleChanged(1)
        assertEquals(emptyList(), shaken)
    }

    @Test fun aHiddenGameHoldsNothing() {
        val c = controls(Hotkeys(ffMode = FastForwardMode.Hold))
        c.press(BUILT_IN, PadKey.BUTTON_A)
        c.move(BUILT_IN, PadAxis.X to 1f)
        c.rumbleChanged(1)
        c.press(BUILT_IN, PadKey.BUTTON_SELECT)
        c.press(BUILT_IN, PadKey.BUTTON_R2)
        c.hidden()
        assertEquals(0, held(0))
        assertEquals(0 to 0, stick(0))
        assertFalse(c.fastForward)
        assertTrue(shaken.last().endsWith("off"))
    }
}
