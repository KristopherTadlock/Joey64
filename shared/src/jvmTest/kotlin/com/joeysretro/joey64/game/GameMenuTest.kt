package com.joeysretro.joey64.game

import com.joeysretro.joey64.controls.ControlsStore
import com.joeysretro.joey64.controls.DeviceChoice
import com.joeysretro.joey64.controls.PadInfo
import com.joeysretro.joey64.launcher.FRESH
import com.joeysretro.joey64.launcher.host.PartsJoeyPlatform
import com.joeysretro.joey64.launcher.ingame.DisconnectChoice
import com.joeysretro.joey64.launcher.ingame.InGamePopup
import com.joeysretro.joey64.launcher.ingame.InGameUiModel
import com.joeysretro.joey64.launcher.ingame.PauseActions
import com.joeysretro.joey64.launcher.ingame.PauseScreen
import com.joeysretro.joey64.platform.PadAxis
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent
import com.joeysretro.joey64.saves.ContinueOnPlay
import com.joeysretro.joey64.saves.SavesOptions
import com.joeysretro.joey64.saves.SavesStore
import com.joeysretro.joey64.states.StateFormat
import com.joeysretro.joey64.states.StateSlots
import com.joeysretro.joey64.testJoeyPlatform
import com.joeysretro.joey64.video.VideoKey
import com.joeysretro.joey64.video.VideoStore
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.Executor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is over a running game: the menu and its pages, the pop-ups and the controller cards. */
class GameMenuTest {
    @get:Rule val tmp = TemporaryFolder()

    private val home by lazy { tmp.newFolder("home") }
    private val platform: PartsJoeyPlatform by lazy { testJoeyPlatform(home) }
    private val files by lazy { platform.dirs.files }
    private val rom by lazy {
        File(tmp.newFolder("roms"), "Game.z64").also { f ->
            f.writeBytes(ByteArray(0x2000) { (it * 7).toByte() }.also {
                byteArrayOf(0x80.toByte(), 0x37, 0x12, 0x40).copyInto(it)
                "A GAME              ".toByteArray().copyInto(it, 0x20)
                "NTSE".toByteArray().copyInto(it, 0x3B)
            })
        }
    }
    private val answers = hashMapOf<String, Any?>("framesRun" to 1000, "saveState" to byteArrayOf(9))
    private val fake = FakeGameHost(answers)
    private val ticker = FakeTicker()
    private val ui = InGameUiModel({ ticker.now }, ticker, allowGpuTrial = false)
    private var quits = 0
    private var padsRead = true
    private var restarted: GameLaunch? = null
    private lateinit var play: GamePlay
    private val menu: PauseActions get() = play.actions!!

    @After fun close() { play.releaseFolder() }

    private fun start(launch: GameLaunch = GameLaunch(rom = rom.absolutePath, outsideStart = true)) {
        val now = Executor { it.run() }
        play = GamePlay(platform, launch, fake.host, object : GamePlay.Shell {
            override fun core(): File? = null
            override fun screen() = 640 to 480
            override fun post(run: () -> Unit) = run()
            override fun quit() { quits++ }
            override fun restart(next: GameLaunch) { restarted = next }
            override fun padsRead() = padsRead
        }, ticker, now, now, ui = ui)
        assertTrue(play.reserve())
        play.stores()
        play.outsideStart { }
        play.prepare()
        assertTrue(play.launch(GameEnv(FakeEnvSink()), CoreOptions(fake.host)), play.refused)
        play.started()
    }

    private fun pad(id: Int, external: Boolean = true) = PadInfo(id, "pad-$id", "Pad $id", 0x7e57, id, external, false, true,
        { codes -> BooleanArray(codes.size) { true } }, setOf(PadAxis.X, PadAxis.Y), true)
    private fun key(device: Int, code: Int, down: Boolean) = play.controls.key(PadKeyEvent(device, code, down, fromPad = true))
    private fun hotkey(code: Int) {
        key(1, PadKey.BUTTON_SELECT, true); key(1, code, true); key(1, code, false); key(1, PadKey.BUTTON_SELECT, false)
    }
    /** Whether the host was last told to stop the game. */
    private val paused get() = fake.calls.last { it.startsWith("pause(") } == "pause(true)"
    private fun state(slot: Int) = File(files, "states/" + StateSlots.fileName("Game", slot))

    @Test fun aPlainStartShowsNothing() {
        platform.connectedPads.upsert(pad(1, external = false))
        start()
        assertNull(ui.screen)
        ticker.pass(20_000)
        assertFalse(ui.anythingShown.value)
    }

    @Test fun theMenuStopsTheGameAndResumeGoesOn() {
        start()
        play.openMenu()
        assertIs<PauseScreen.Menu>(ui.screen)
        assertTrue(paused)
        menu.resume()
        assertNull(ui.screen)
        assertFalse(paused)
    }

    @Test fun saveStateAsksForASlotAndKeepsItThere() {
        start()
        play.openMenu()
        menu.openSave()
        val picker = assertIs<PauseScreen.Picker>(ui.screen)
        assertTrue(picker.save)
        assertTrue(picker.slots.size > 3 && picker.slots.none { it.savedAt != null })
        menu.pick(true, 3)
        assertTrue(state(3).isFile)
        assertNull(ui.screen)
        assertFalse(paused)
        assertNotNull(ui.popup.value)
        // Load offers it, and the game is told the state.
        play.openMenu()
        menu.openLoad()
        assertEquals(3, assertIs<PauseScreen.Picker>(ui.screen).focus)
        menu.pick(false, 3)
        assertEquals(1, fake.calls.count { it.startsWith("loadState(") })
        assertFalse(paused)
    }

    @Test fun aRowOnlyTheStartReadsAsksForARestartOnce() {
        start()
        play.openMenu()
        VideoStore(File(files, "video")).saveAll(mapOf(VideoKey.Resolution to "2"))
        menu.openGameSettings()
        menu.closeGameSettings()
        menu.resume()
        assertIs<PauseScreen.Restart>(ui.screen)
        assertTrue(paused)
        menu.restartLater()
        assertFalse(paused)
        play.openMenu()
        menu.resume()
        assertNull(ui.screen)
        assertNull(restarted)
    }

    @Test fun restartNowKeepsThePlaceInTheGame() {
        start()
        play.openMenu()
        VideoStore(File(files, "video")).saveAll(mapOf(VideoKey.Resolution to "2"))
        menu.resume()
        assertIs<PauseScreen.Restart>(ui.screen)
        menu.restartNow()
        val again = assertNotNull(restarted)
        assertEquals(GameLaunch.STATE_RECOVERY, again.loadState)
        assertNull(StartPick.toAsk(platform, again), "a restart asks nothing")
        assertEquals("Game", again.saveName)
    }

    @Test fun quitInTheMenuIsTheSessionsQuit() {
        start()
        play.openMenu()
        menu.quit()
        assertEquals(1, quits)
        assertNull(ui.screen)
    }

    @Test fun hotkeysSayWhatTheyDidOverTheRunningGame() {
        platform.connectedPads.upsert(pad(1, external = false))
        start()
        ticker.pass(20_000)
        hotkey(PadKey.DPAD_DOWN)
        assertEquals(InGamePopup.Kind.Volume, ui.popup.value?.kind)
        assertFalse(fake.calls.any { it == "pause(true)" })
        ticker.pass(20_000)
        assertFalse(ui.anythingShown.value)
    }

    // ---- controllers ----

    @Test fun aNewControllerIsAskedAboutAndTheAnswerIsItsPlayer() {
        platform.connectedPads.upsert(pad(1, external = false))
        start()
        platform.connectedPads.upsert(pad(2))
        play.controls.padConnected(2)
        val card = assertIs<PauseScreen.NewPad>(ui.screen).card
        assertEquals("Pad 2", card.pad.name)
        assertEquals(0, card.focus)
        assertTrue(paused)
        menu.newPadPick(1)
        assertNull(ui.screen)
        assertFalse(paused)
        key(2, PadKey.BUTTON_A, true)
        assertTrue(fake.calls.last { it.startsWith("setButtons(") }.startsWith("setButtons(1,"))
    }

    @Test fun aPlayersControllerThatGoesStopsTheGameUntilItIsBack() {
        platform.connectedPads.upsert(pad(1, external = false))
        platform.connectedPads.upsert(pad(2))
        start()
        assertIs<PauseScreen.NewPad>(ui.screen)
        menu.newPadPick(1)
        key(2, PadKey.BUTTON_A, true)
        platform.connectedPads.remove(2)
        play.controls.padGone(2)
        assertEquals(1, assertIs<PauseScreen.Disconnected>(ui.screen).player)
        assertTrue(paused)
        platform.connectedPads.upsert(pad(2))
        play.controls.padConnected(2)
        assertNull(ui.screen)
        assertFalse(paused)
    }

    @Test fun theGameGoesOnWithoutAPlayer() {
        platform.connectedPads.upsert(pad(1, external = false))
        platform.connectedPads.upsert(pad(2))
        start()
        menu.newPadPick(1)
        key(2, PadKey.BUTTON_A, true)
        platform.connectedPads.remove(2)
        play.controls.padGone(2)
        menu.disconnectChoice(DisconnectChoice.WithoutThem)
        assertNull(ui.screen)
        assertFalse(paused)
    }

    // ---- Thimsy's own controllers: built in, and a player has one by name (RG ARC-D 2026-12-26) ----

    /** What the firmware makes of the device's buttons: a pad, but neither external nor one with a Back button. */
    private fun ownPad(id: Int, back: Boolean = false) = PadInfo(id, "sdl:own-$id", "Thimsy Gamepad", 0x5448, 1, false, false, true,
        { codes -> BooleanArray(codes.size) { back || codes[it] != PadKey.BACK } }, setOf(PadAxis.HAT_X, PadAxis.HAT_Y), true, bus = 6)
    private fun playsOn(player: Int, pad: PadInfo) = ControlsStore(File(files, "controls")).let { s ->
        s.saveAll(s.all().let { all -> all.with(player, all.players[player].copy(device = DeviceChoice.Pad(pad.identity, pad.name))) })
    }

    @Test fun theDevicesOwnControllerThatComesLateEndsTheWaitForIt() {
        playsOn(0, ownPad(1))
        start()
        assertEquals(0, assertIs<PauseScreen.Disconnected>(ui.screen).player)
        assertTrue(paused)
        platform.connectedPads.upsert(ownPad(1))
        play.controls.padConnected(1)
        assertNull(ui.screen)
        assertFalse(paused)
    }

    @Test fun anotherOfTheDevicesOwnControllersDoesNotEndTheWait() {
        playsOn(0, ownPad(1))
        start()
        platform.connectedPads.upsert(ownPad(2))
        play.controls.padConnected(2)
        assertIs<PauseScreen.Disconnected>(ui.screen)
        assertTrue(paused)
    }

    @Test fun aSlowLookAtTheControllersIsNotAMissingOne() {
        playsOn(0, ownPad(1))
        padsRead = false
        start()
        assertNull(ui.screen) // nothing is known yet: nobody is told
        platform.connectedPads.upsert(ownPad(1))
        padsRead = true
        play.padsRead()
        assertNull(ui.screen)
    }

    @Test fun aControllerThatIsNotThereIsAskedAboutOnceTheLookIsDone() {
        playsOn(0, ownPad(1))
        padsRead = false
        start()
        padsRead = true
        play.padsRead()
        assertIs<PauseScreen.Disconnected>(ui.screen)
        menu.disconnectChoice(DisconnectChoice.WithoutThem)
        play.padsRead() // asked once
        assertNull(ui.screen)
    }

    @Test fun aLookDoneBeforeTheGameIsUpAsksWhenItIs() {
        playsOn(0, ownPad(1))
        platform.connectedPads.upsert(ownPad(1))
        start()
        play.padsRead()
        assertNull(ui.screen)
    }

    @Test fun selectAndYOpenTheMenuOnAPadWithoutBack() {
        platform.connectedPads.upsert(ownPad(1))
        start()
        hotkey(PadKey.BUTTON_Y)
        assertIs<PauseScreen.Menu>(ui.screen)
    }

    @Test fun selectAndYAreNoMenuOnAPadWithBack() {
        platform.connectedPads.upsert(ownPad(1, back = true))
        start()
        hotkey(PadKey.BUTTON_Y)
        assertNull(ui.screen)
        key(1, PadKey.BACK, true); key(1, PadKey.BACK, false)
        assertIs<PauseScreen.Menu>(ui.screen)
    }

    /** The Quick Menu's "Joey64 Menu" row: Back from the firmware's keyboard, which is no pad and no player's. */
    @Test fun backFromAKeyboardOpensTheMenu() {
        platform.connectedPads.upsert(ownPad(1))
        platform.connectedPads.upsert(PadInfo(9, "sdl:keys", "Thimsy Keys", 0x5448, 2, false, false, false,
            { codes -> BooleanArray(codes.size) { codes[it] == PadKey.BACK } }, emptySet(), false, bus = 6))
        start()
        play.controls.key(PadKeyEvent(9, PadKey.BACK, true, fromPad = false))
        play.controls.key(PadKeyEvent(9, PadKey.BACK, false, fromPad = false))
        assertIs<PauseScreen.Menu>(ui.screen)
    }

    // ---- Continue on Play's question ----

    private fun ask(o: ContinueOnPlay = ContinueOnPlay.Ask, launch: GameLaunch = GameLaunch(rom = rom.absolutePath, outsideStart = true)) : List<Int>? {
        SavesStore(File(files, SavesStore.DIR)).save(SavesOptions(continueOnPlay = o))
        return StartPick.toAsk(platform, launch)?.map { it.slot }
    }

    @Test fun onlyAStartFromOutsideWithAStateIsAskedAbout() {
        start()
        assertNull(ask(), "there is no state")
        state(2).let { it.parentFile.mkdirs(); it.writeBytes(StateFormat.wrap(byteArrayOf(1, 2, 3, 4))) }
        assertEquals(listOf(2), ask())
        assertNull(ask(ContinueOnPlay.Never))
        assertNull(ask(launch = GameLaunch(rom = rom.absolutePath)), "the library asks by itself")
        assertNull(ask(launch = GameLaunch(rom = rom.absolutePath, outsideStart = true, loadState = "slot:2")), "it is answered")
    }

    @Test fun anAnswerIsTheStartAndAlwaysIsKept() {
        start()
        ask()
        val launch = GameLaunch(rom = rom.absolutePath, outsideStart = true)
        val once = StartPick.answered(platform, launch, 2, always = false)
        assertEquals("slot:2", once.loadState)
        assertFalse(once.outsideStart)
        assertNull(once.playNote)
        assertEquals(ContinueOnPlay.Ask, SavesStore(File(files, SavesStore.DIR)).read().continueOnPlay)
        val fresh = StartPick.answered(platform, launch, FRESH, always = true)
        assertNull(fresh.loadState)
        assertNotNull(fresh.playNote)
        assertEquals(ContinueOnPlay.Never, SavesStore(File(files, SavesStore.DIR)).read().continueOnPlay)
    }
}
