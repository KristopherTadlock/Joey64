package com.joeysretro.joey64.linux.input

import com.joeysretro.joey64.controls.PadClass
import com.joeysretro.joey64.controls.PadInfo
import com.joeysretro.joey64.platform.PadAxis
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent
import com.joeysretro.joey64.platform.PadMotionEvent
import com.joeysretro.joey64.platform.PointerAction
import com.joeysretro.joey64.platform.PointerEvent
import com.joeysretro.joey64.platform.Scheduler
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InputTest {
    private fun caps(
        path: String = "/dev/input/event0",
        name: String = "Pad",
        bus: Int = Ev.BUS_USB,
        vendor: Int = 0x1234,
        product: Int = 0x5678,
        version: Int = 1,
        uniq: String = "",
        parent: String = "/sys/devices/pad",
        keys: Set<Int> = setOf(0x130, 0x131, 0x133, 0x134, 0x136, 0x137, 0x13a, 0x13b),
        abs: Map<Int, AbsInfo> = mapOf(
            Ev.ABS_X to AbsInfo(-32768, 32767, 0, 128, 0),
            Ev.ABS_Y to AbsInfo(-32768, 32767, 0, 128, 0),
            Ev.ABS_Z to AbsInfo(0, 255, 0, 0, 0),
            Ev.ABS_RX to AbsInfo(-32768, 32767, 0, 128, 0),
            Ev.ABS_RY to AbsInfo(-32768, 32767, 0, 128, 0),
            Ev.ABS_RZ to AbsInfo(0, 255, 0, 0, 0),
            Ev.ABS_HAT0X to AbsInfo(-1, 1, 0, 0, 0),
            Ev.ABS_HAT0Y to AbsInfo(-1, 1, 0, 0, 0),
        ),
        rel: Set<Int> = emptySet(),
        props: Set<Int> = emptySet(),
        ff: Set<Int> = setOf(Ev.FF_RUMBLE),
    ) = NodeCaps(path, name, bus, vendor, product, version, uniq, parent, keys, abs, rel, props, ff)

    @Test fun classificationMatchesDesignTable() {
        assertEquals(PadClass.PAD, classify(caps()))
        assertEquals(PadClass.PAD, classify(caps(keys = setOf(Ev.BTN_DPAD_UP), abs = emptyMap())))
        assertEquals(PadClass.KEYBOARD, classify(caps(keys = setOf(Ev.KEY_A), abs = emptyMap())))
        assertEquals(PadClass.SYSTEM_KEYS, classify(caps(keys = setOf(Ev.KEY_POWER, Ev.KEY_VOLUMEUP), abs = emptyMap())))
        assertEquals(PadClass.MOUSE, classify(caps(keys = emptySet(), abs = emptyMap(), rel = setOf(0, 1))))
        assertEquals(
            PadClass.TOUCHSCREEN,
            classify(caps(
                keys = setOf(Ev.BTN_TOUCH),
                abs = mapOf(
                    Ev.ABS_MT_POSITION_X to AbsInfo(0, 1000, 0, 0, 0),
                    Ev.ABS_MT_POSITION_Y to AbsInfo(0, 1000, 0, 0, 0),
                ),
                props = setOf(Ev.INPUT_PROP_DIRECT),
            )),
        )
    }

    @Test fun identityExamplesAndUniqFiltering() {
        assertEquals(
            "sdl:06000000485400000100000000000000",
            Identity.base(Ev.BUS_VIRTUAL, 0x5448, 1, 0, "Thimsy Gamepad", ""),
        )
        assertEquals(
            "sdl:05000000c82d00001930000001000000/e4:17:d8:01:02:03",
            Identity.base(Ev.BUS_BLUETOOTH, 0x2dc8, 0x3019, 1, "Pad", "e4:17:d8:01:02:03"),
        )
        assertTrue(Identity.base(3, 1, 2, 0, "Pad", "bad uniq!").endsWith("/baduniq"))
    }

    @Test fun axisScaling() {
        val stick = AbsInfo(-100, 100, 0, 10, 0)
        assertEquals(0f, AxisScale.stick(5, stick))
        assertEquals(1f, AxisScale.stick(100, stick))
        assertEquals(-1f, AxisScale.stick(-100, stick))
        assertEquals(0.5f, AxisScale.trigger(128, AbsInfo(0, 255, 0, 0, 0)), 0.01f)
        assertEquals(-1f, AxisScale.hat(-1, AbsInfo(-1, 1, 0, 0, 0)))
        assertEquals(0f, AxisScale.hat(0, AbsInfo(-1, 1, 0, 0, 0)))
    }

    @Test fun keyLayoutsGenericVendorPrecedenceAndNames() {
        assertEquals(PadKey.BUTTON_A, KeyLayouts.generic.keys[0x130])
        assertEquals(PadKey.ESCAPE, KeyLayouts.generic.keys[1])
        assertEquals("KEYCODE_BUTTON_A", KeyLayouts.keyName(PadKey.BUTTON_A))
        assertEquals("KEYCODE_9999", KeyLayouts.keyName(9999))
        // A versioned Sony layout wins over the plain/fallback entries.
        val versioned = KeyLayouts.forDevice(1356, 1476, 32768)
        assertEquals(PadKey.BUTTON_A, versioned.keys[0x130])
        assertTrue(KeyLayouts.hasVendorLayout(1356, 1476, 32768))
        assertEquals(KeyLayouts.generic, KeyLayouts.forDevice(0x1234, 0x5678, 1))
        // PadTable's PAD/JOY numberings are Generic.kl's gamepad/joystick ranges.
        assertEquals(
            listOf(96, 97, 98, 99, 100, 101, 102, 103, 104, 105, 109, 108, 110, 106, 107),
            (0x130..0x13e).map { KeyLayouts.generic.keys[it] },
        )
        assertEquals((188..203).toList(), (0x120..0x12f).map { KeyLayouts.generic.keys[it] })
    }

    private class FakeScheduler : Scheduler {
        var now = 0L
        private data class Task(val due: Long, val run: () -> Unit) { var canceled = false }
        private val tasks = ArrayList<Task>()
        override fun postDelayed(delayMs: Long, task: () -> Unit): Scheduler.Handle {
            val t = Task(now + delayMs, task)
            tasks += t
            return Scheduler.Handle { t.canceled = true }
        }
        fun advance(ms: Long) {
            val target = now + ms
            while (true) {
                val next = tasks.filter { !it.canceled && it.due <= target }.minByOrNull { it.due } ?: break
                tasks.remove(next)
                now = next.due
                next.run()
            }
            now = target
        }
    }

    private class Listener : EvdevDevices.Listener {
        val added = ArrayList<PadInfo>()
        val removed = ArrayList<PadInfo>()
        val changed = ArrayList<PadInfo>()
        val keys = ArrayList<PadKeyEvent>()
        val motions = ArrayList<PadMotionEvent>()
        val pointers = ArrayList<PointerEvent>()
        override fun added(info: PadInfo) { added += info }
        override fun removed(info: PadInfo) { removed += info }
        override fun changed(info: PadInfo) { changed += info }
        override fun key(e: PadKeyEvent) { keys += e }
        override fun motion(e: PadMotionEvent) { motions += e }
        override fun pointer(e: PointerEvent) { pointers += e }
    }

    @Test fun hotplugSettleMergingIdentitySuffixAndReplay() {
        val scheduler = FakeScheduler()
        val listener = Listener()
        val devices = EvdevDevices(scheduler, { Triple(640, 480, 0) }, listener = listener)
        devices.nodeAdded(caps())
        devices.nodeAdded(caps(path = "/dev/input/event1", keys = setOf(Ev.KEY_A), abs = emptyMap()))
        assertTrue(listener.added.isEmpty())
        // Input is delivered before the settle announcement.
        devices.rawEvents(
            "/dev/input/event0",
            listOf(
                RawEvent("/dev/input/event0", Ev.KEY, 0x130, 1, 10),
                RawEvent("/dev/input/event0", Ev.KEY, 0x130, 2, 20),
                RawEvent("/dev/input/event0", Ev.ABS, Ev.ABS_RX, 32767, 30),
                RawEvent("/dev/input/event0", Ev.ABS, Ev.ABS_Z, 255, 30),
                RawEvent("/dev/input/event0", Ev.SYN, Ev.SYN_REPORT, 0, 30),
            ),
        )
        assertEquals(listOf(PadKey.BUTTON_A), listener.keys.map { it.code })
        assertEquals(1, listener.motions.size)
        // gamepad.rst: ABS_RX is the right stick Z, ABS_Z is LTRIGGER.
        assertEquals(1f, listener.motions.single().axes[PadAxis.Z], 0.01f)
        assertEquals(1f, listener.motions.single().axes[PadAxis.LTRIGGER], 0.01f)
        scheduler.advance(399)
        assertTrue(listener.added.isEmpty())
        scheduler.advance(1)
        assertEquals(1, listener.added.size)
        assertTrue(listener.added.single().pad)
        // Keyboard node of the merged pad plays as the same device.
        devices.rawEvents(
            "/dev/input/event1",
            listOf(RawEvent("/dev/input/event1", Ev.KEY, Ev.KEY_A, 1, 500)),
        )
        assertEquals(listener.added.single().id, listener.keys.last().device)
        // Identical second device without uniq gets #2.
        devices.nodeAdded(caps(path = "/dev/input/event2", parent = "/sys/devices/pad2"))
        scheduler.advance(400)
        assertEquals(2, listener.added.size)
        assertTrue(listener.added[1].identity.endsWith("#2"))
        devices.nodeRemoved("/dev/input/event2")
        assertEquals(1, listener.removed.size)
        // Removal before settle is never announced.
        devices.nodeAdded(caps(path = "/dev/input/event3", parent = "/sys/devices/pad3"))
        devices.nodeRemoved("/dev/input/event3")
        scheduler.advance(1000)
        assertEquals(2, listener.added.size)
    }

    /** The controller Thimsy makes on the RG ARC-D, with the key bits read there on 2026-12-26: no Back, no sticks. */
    private fun thimsyPad(player: Int = 1) = caps(
        path = "/dev/input/event${player + 3}",
        name = if (player == 1) "Thimsy Gamepad" else "Thimsy Player $player",
        bus = Ev.BUS_VIRTUAL, vendor = 0x5448, product = 1, version = player,
        parent = "/sys/devices/virtual/input/input$player",
        keys = setOf(0x130, 0x131, 0x133, 0x134) + (0x136..0x13e),
    )
    private val thimsyKeys = caps(
        path = "/dev/input/event9", name = "Thimsy Keys", bus = Ev.BUS_VIRTUAL, vendor = 0x5448, product = 2,
        parent = "/sys/devices/virtual/input/input9", keys = setOf(Ev.KEY_A, 158), abs = emptyMap(), ff = emptySet(),
    )

    @Test fun whatWasThereAtTheStartIsAnnouncedAtOnce() {
        val scheduler = FakeScheduler()
        val listener = Listener()
        val devices = EvdevDevices(scheduler, { Triple(640, 480, 0) }, listener = listener)
        for (p in 1..4) devices.nodeAdded(thimsyPad(p))
        assertTrue(listener.added.isEmpty())
        assertFalse(devices.isListed)
        devices.listed() // no time went by, as when the start keeps the thread busy
        assertTrue(devices.isListed)
        assertEquals(listOf("Thimsy Gamepad", "Thimsy Player 2", "Thimsy Player 3", "Thimsy Player 4"), listener.added.map { it.name })
        assertEquals(0L, scheduler.now)
        // The settle that was waiting doesn't announce them again; one that is plugged in later still has its own.
        scheduler.advance(400)
        assertEquals(4, listener.added.size)
        devices.nodeAdded(caps(path = "/dev/input/event20", parent = "/sys/devices/usb"))
        scheduler.advance(399)
        assertEquals(4, listener.added.size)
        scheduler.advance(1)
        assertEquals(5, listener.added.size)
    }

    @Test fun noControllerAtAllIsKnownToo() {
        val devices = EvdevDevices(FakeScheduler(), { Triple(640, 480, 0) }, listener = Listener())
        devices.listed()
        assertTrue(devices.isListed)
    }

    @Test fun thimsysPadIsBuiltInAndHasNoBack() {
        val listener = Listener()
        val devices = EvdevDevices(FakeScheduler(), { Triple(640, 480, 0) }, listener = listener)
        devices.nodeAdded(thimsyPad())
        devices.listed()
        val pad = listener.added.single()
        assertTrue(pad.pad)
        assertFalse(pad.external)
        assertFalse(pad.hasKey(PadKey.BACK)) // so Select + Y opens the menu (GameMenuTest)
        assertTrue(pad.hasKey(PadKey.BUTTON_Y))
    }

    /** Nano's Quick Menu sends KEY_BACK (158) on its keyboard. */
    @Test fun backOnThimsysKeyboardReachesTheGameAsBack() {
        val listener = Listener()
        val devices = EvdevDevices(FakeScheduler(), { Triple(640, 480, 0) }, listener = listener)
        devices.nodeAdded(thimsyKeys)
        devices.listed()
        assertFalse(listener.added.single().pad)
        for (v in listOf(1, 0)) devices.rawEvents("/dev/input/event9", listOf(
            RawEvent("/dev/input/event9", Ev.KEY, 158, v, 10L + v), RawEvent("/dev/input/event9", Ev.SYN, Ev.SYN_REPORT, 0, 10L + v)))
        assertEquals(listOf(PadKey.BACK to true, PadKey.BACK to false), listener.keys.map { it.code to it.down })
    }

    /** A game's devices are read before its window is open; the RG ARC-D's panel is 480x640, turned by 90. */
    @Test fun aTouchscreenReadBeforeTheWindowIsOpenFollowsItsTurn() {
        val listener = Listener()
        var display = Triple(640, 480, 0)
        val devices = EvdevDevices(FakeScheduler(), { display }, listener = listener)
        devices.nodeAdded(caps(path = "/dev/input/event2", name = "Goodix Capacitive TouchScreen", bus = 0x18, keys = setOf(0x14a),
            abs = mapOf(Ev.ABS_MT_SLOT to AbsInfo(0, 4, 0, 0, 0), Ev.ABS_MT_TRACKING_ID to AbsInfo(0, 65535, 0, 0, 0),
                Ev.ABS_MT_POSITION_X to AbsInfo(0, 1000, 0, 0, 0), Ev.ABS_MT_POSITION_Y to AbsInfo(0, 1000, 0, 0, 0)),
            ff = emptySet(), props = setOf(1)))
        devices.listed()
        assertEquals(PadClass.TOUCHSCREEN, listener.added.single().deviceClass)
        display = Triple(480, 640, 90)
        devices.displayChanged()
        devices.rawEvents("/dev/input/event2", listOf(
            RawEvent("t", Ev.ABS, Ev.ABS_MT_TRACKING_ID, 7, 0), RawEvent("t", Ev.ABS, Ev.ABS_MT_POSITION_X, 250, 0),
            RawEvent("t", Ev.ABS, Ev.ABS_MT_POSITION_Y, 750, 0), RawEvent("t", Ev.SYN, Ev.SYN_REPORT, 0, 0)))
        val at = listener.pointers.single().pointers.single()
        assertEquals(160f, at.x, 0.01f) // (1 - 0.75) of 640
        assertEquals(120f, at.y, 0.01f) // 0.25 of 480
    }

    @Test fun genericHidJoystickKeepsRxAxis() {
        val scheduler = FakeScheduler()
        val listener = Listener()
        val devices = EvdevDevices(scheduler, { Triple(640, 480, 0) }, listener = listener)
        // Joystick-range buttons only (0x120..), no gamepad buttons: no rst rule.
        devices.nodeAdded(caps(keys = setOf(0x120, 0x121)))
        devices.rawEvents(
            "/dev/input/event0",
            listOf(
                RawEvent("/dev/input/event0", Ev.ABS, Ev.ABS_RX, 32767, 0),
                RawEvent("/dev/input/event0", Ev.SYN, Ev.SYN_REPORT, 0, 0),
            ),
        )
        assertEquals(1f, listener.motions.single().axes[PadAxis.RX], 0.01f)
    }

    @Test fun touchProtocolBAndRotations() {
        fun down(rotation: Int): PointerEvent {
            val d = TouchDecoder(
                AbsInfo(0, 1000, 0, 0, 0), AbsInfo(0, 1000, 0, 0, 0),
                panelWidth = 640, panelHeight = 480, rotation = rotation,
            )
            var out: List<PointerEvent> = emptyList()
            for (e in listOf(
                RawEvent("t", Ev.ABS, Ev.ABS_MT_SLOT, 0, 0),
                RawEvent("t", Ev.ABS, Ev.ABS_MT_TRACKING_ID, 7, 0),
                RawEvent("t", Ev.ABS, Ev.ABS_MT_POSITION_X, 250, 0),
                RawEvent("t", Ev.ABS, Ev.ABS_MT_POSITION_Y, 500, 0),
                RawEvent("t", Ev.SYN, Ev.SYN_REPORT, 0, 0),
            )) out = d.feed(e, 1)
            return out.single()
        }
        assertEquals(PointerAction.DOWN, down(0).action)
        assertEquals(160f, down(0).pointers.single().x, 0.01f)
        assertEquals(240f, down(0).pointers.single().y, 0.01f)
        // Rotation 90: logical (1-v, u) in 480x640.
        assertEquals(240f, down(90).pointers.single().x, 0.01f)
        assertEquals(160f, down(90).pointers.single().y, 0.01f)
        assertEquals(480f, down(180).pointers.single().x, 0.01f)
        assertEquals(240f, down(270).pointers.single().x, 0.01f)
    }

    /** The four corners of an RG ARC-D (480x640 panel, picture turned 270) with either kernel's touch axes. */
    @Test fun touchCornersOnATurnedPanelInEitherFrame() {
        fun tap(xMax: Int, yMax: Int, x: Int, y: Int): Pair<Float, Float> {
            val d = TouchDecoder(
                AbsInfo(0, xMax, 0, 0, 0), AbsInfo(0, yMax, 0, 0, 0),
                panelWidth = 480, panelHeight = 640, rotation = 270,
            )
            var out: List<PointerEvent> = emptyList()
            for (e in listOf(
                RawEvent("t", Ev.ABS, Ev.ABS_MT_SLOT, 0, 0),
                RawEvent("t", Ev.ABS, Ev.ABS_MT_TRACKING_ID, 7, 0),
                RawEvent("t", Ev.ABS, Ev.ABS_MT_POSITION_X, x, 0),
                RawEvent("t", Ev.ABS, Ev.ABS_MT_POSITION_Y, y, 0),
                RawEvent("t", Ev.SYN, Ev.SYN_REPORT, 0, 0),
            )) out = d.feed(e, 1)
            return out.single().pointers.single().let { it.x to it.y }
        }
        for ((px, py) in listOf(0 to 0, 639 to 0, 0 to 479, 639 to 479)) {
            val want = (if (px > 0) 640f else 0f) to (if (py > 0) 480f else 0f)
            assertEquals(want, tap(639, 479, px, py))        // the picture's own axes
            assertEquals(want, tap(479, 639, 479 - py, px))  // the panel's
        }
    }
}
