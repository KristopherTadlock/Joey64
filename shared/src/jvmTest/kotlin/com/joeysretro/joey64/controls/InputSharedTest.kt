package com.joeysretro.joey64.controls

import com.joeysretro.joey64.platform.PadKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InputSharedTest {
    private fun info(
        id: Int,
        identity: String = "sdl:$id",
        name: String = "Pad $id",
        vendor: Int = 0x1234,
        product: Int = 0x5678,
        external: Boolean = true,
        virtual: Boolean = false,
        pad: Boolean = true,
        bus: Int = 3,
        keys: Set<Int> = setOf(PadKey.BUTTON_A, PadKey.BUTTON_B, PadKey.BUTTON_X, PadKey.BUTTON_Y),
    ) = PadInfo(
        id = id, identity = identity, name = name, vendor = vendor, product = product,
        external = external, virtual = virtual, pad = pad,
        hasKeys = { codes -> BooleanArray(codes.size) { codes[it] in keys } },
        axes = emptySet(), vibrator = true, bus = bus,
        deviceClass = if (pad) PadClass.PAD else PadClass.KEYBOARD,
    )

    @Test fun builtInFormulaCoversVirtualPlatformListedAndPassedOn() {
        val virtualBus = info(1, external = false, bus = 6)
        val usb = info(2, external = true, bus = 3)
        val listed = info(3, vendor = 0x2020, product = 0x0111, name = "Odin Controller")
        val passedOn = info(4, vendor = 0x2020, product = 0x0111, name = "8BitDo 64 BT")
        val rules = PadRules({ listOf(virtualBus, usb, listed, passedOn) })
        assertTrue(rules.isBuiltIn(virtualBus))
        assertFalse(rules.isBuiltIn(usb))
        assertTrue(rules.isBuiltIn(listed))
        assertFalse(rules.isBuiltIn(passedOn))
        assertFalse(rules.isPad(info(5, virtual = true)))
    }

    @Test fun connectedPadsUpsertRemoveAndDiff() {
        val connected = ConnectedPads()
        val events = ArrayList<String>()
        connected.addListener(object : ConnectedPads.Listener {
            override fun added(info: PadInfo) { events += "added ${info.id}" }
            override fun changed(info: PadInfo) { events += "changed ${info.id}" }
            override fun removed(info: PadInfo) { events += "removed ${info.id}" }
        })
        connected.upsert(info(1))
        connected.upsert(info(1, name = "Renamed"))
        connected.upsert(info(2))
        connected.remove(1)
        connected.remove(1)
        assertEquals(listOf("added 1", "changed 1", "added 2", "removed 1"), events)
        assertEquals(listOf(2), connected.devices.value.map { it.id })
        connected.replaceAll(listOf(info(3)))
        assertEquals(listOf(3), connected.devices.value.map { it.id })
    }

    @Test fun rosterKeyboardBuiltInClaimAskAndGone() {
        val builtIn = info(1, external = false, bus = 6, name = "Built in")
        val external = info(2, identity = "sdl:external", name = "External")
        val rules = PadRules({ listOf(builtIn, external) })
        val roster = PadRoster(rules) { false }
        val set = ControlsSet.defaults()
        assertEquals(PadRoster.Claim.Player(0), roster.playerFor(null, 99, PadRoster.Context(set)))
        assertEquals(PadRoster.Claim.Player(0), roster.playerFor(builtIn, builtIn.id, PadRoster.Context(set)))
        // At the launcher a first-seen external pad asks before claiming.
        assertEquals(PadRoster.Claim.AskCard, roster.playerFor(external, external.id, PadRoster.Context(set)))
        roster.forget(external.id)
        val inGame = PadRoster.Context(set, gameLoaded = true, overlayUp = false)
        val claim = roster.playerFor(external, external.id, inGame)
        assertTrue(claim is PadRoster.Claim.Player && claim.player == 1 && claim.claimed?.descriptor == "sdl:external")
        assertEquals(
            PadRoster.Gone.Pause(1, "External"),
            roster.gone(external.id, PadRoster.Context(set, gameLoaded = true, overlayUp = true)),
        )
        assertEquals(1, roster.waitingPlayer)
    }

    /** A player has one of the device's own by name, as Thimsy's players have (2026-12-26): it comes back like any other. */
    @Test fun rosterGivesABuiltInPadBackToThePlayerWhoHasIt() {
        val own = info(1, identity = "sdl:own", external = false, bus = 6, name = "Thimsy Gamepad")
        val roster = PadRoster(PadRules({ listOf(own) })) { true }
        val defaults = ControlsSet.defaults()
        val set = defaults.with(0, defaults.players[0].copy(device = DeviceChoice.Pad(own.identity, own.name)))
        val ctx = PadRoster.Context(set, gameLoaded = true, overlayUp = true, builtInPresent = true)
        assertEquals(PadRoster.Connected.Ignored, roster.connected(own, ctx, ConnectSettings())) // nobody waits for it
        roster.waitFor(0)
        assertEquals(PadRoster.Connected.Back(0), roster.connected(own, ctx, ConnectSettings()))
        assertEquals(-1, roster.waitingPlayer)
        // Player 1 on "Built-in controls": nothing waits for the pad itself, as before.
        val plain = PadRoster(PadRules({ listOf(own) })) { true }
        plain.waitFor(0)
        assertEquals(PadRoster.Connected.Ignored, plain.connected(own,
            PadRoster.Context(defaults, gameLoaded = true, overlayUp = true, builtInPresent = true), ConnectSettings()))
    }

    @Test fun rosterNetRoomNeverAsksAndSeenPadStaysUnused() {
        val external = info(2, identity = "sdl:external", name = "External")
        val rules = PadRules({ listOf(external) })
        val set = ControlsSet.defaults()
        val net = PadRoster(rules) { false }
        val claim = net.playerFor(external, external.id, PadRoster.Context(set, netRoom = true))
        assertTrue(claim is PadRoster.Claim.Player && claim.player == 1)
        val seen = PadRoster(rules) { true }
        assertEquals(
            PadRoster.Claim.NoPlayer,
            seen.playerFor(external, external.id, PadRoster.Context(set, gameLoaded = true)),
        )
    }

    private class FakeMotor(override val hasAmplitudeControl: Boolean = true) : VibratorMotor {
        val calls = ArrayList<String>()
        override fun vibrate(ms: Long, amplitude: Int) { calls += "vibrate $ms $amplitude" }
        override fun cancel() { calls += "cancel" }
    }

    @Test fun rumbleRouterChoosesMotorAndCancelsOnFallingEdge() {
        val padMotor = FakeMotor()
        val deviceMotor = FakeMotor()
        val router = RumbleRouter(object : Vibrators {
            override fun pad(deviceId: Int): VibratorMotor? = if (deviceId == 2) padMotor else null
            override fun device(): VibratorMotor? = deviceMotor
        })
        val external = info(2)
        val rules = PadRules({ listOf(external) })
        val set = ControlsSet.defaults().with(
            1,
            AutoMap.byPosition(DeviceChoice.Pad(external.identity, external.name), AutoMap.FaceCodes.POSITION),
        )
        assertEquals(padMotor, router.motorFor(1, set, mapOf(2 to 1), 2, listOf(external), rules))
        assertEquals(deviceMotor, router.motorFor(0, set, emptyMap(), -1, listOf(external), rules))
        val off = set.with(1, set.players[1].copy(rumbleOn = RumbleOn.Off))
        assertNull(router.motorFor(1, off, mapOf(2 to 1), 2, listOf(external), rules))
        router.setRumbling(0b0010, { 50 }) { if (it == 1) padMotor else null }
        router.setRumbling(0b0010, { 50 }) { padMotor }
        router.setRumbling(0, { 50 }) { null }
        assertEquals(listOf("vibrate 10000 127", "cancel"), padMotor.calls)
    }
}
