package com.joeysretro.joey64.game

import com.joeysretro.joey64.audio.AudioStore
import com.joeysretro.joey64.launcher.host.PartsJoeyPlatform
import com.joeysretro.joey64.launcher.storage.DataFolders
import com.joeysretro.joey64.launcher.storage.SrmSync
import com.joeysretro.joey64.saves.ContinueOnPlay
import com.joeysretro.joey64.saves.SavesOptions
import com.joeysretro.joey64.saves.SavesStore
import com.joeysretro.joey64.states.GameStates
import com.joeysretro.joey64.states.StateFormat
import com.joeysretro.joey64.states.StateSlots
import com.joeysretro.joey64.testJoeyPlatform
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.Executor
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A play from a file to its end, over a real data folder and a host that only answers. */
class GamePlayTest {
    @get:Rule val tmp = TemporaryFolder()

    private val home by lazy { tmp.newFolder("home") }
    private val roms by lazy { tmp.newFolder("roms") }
    private val platform: PartsJoeyPlatform by lazy { testJoeyPlatform(home) }
    private val files by lazy { platform.dirs.files }
    private val answers = HashMap<String, Any?>()
    private val fake = FakeGameHost(answers)
    private val ticker = FakeTicker()
    private var open: GamePlay? = null
    private val now = Executor { it.run() }
    /** The state thread of the next play. */
    private var states = now
    private var onTrial = false

    @After fun close() { open?.releaseFolder() }

    private fun play(rom: File, launch: GameLaunch = GameLaunch(rom = rom.absolutePath, outsideStart = true)): GamePlay {
        open?.releaseFolder()
        val p = GamePlay(platform, launch, fake.host, object : GamePlay.Shell {
            override fun core(): File? = null
            override fun screen() = 640 to 480
            override fun post(run: () -> Unit) = run()
            override fun quit() {}
            override fun rendererOnTrial() = onTrial
        }, ticker, states, now)
        open = p
        assertTrue(p.reserve())
        p.stores()
        p.outsideStart { }
        p.prepare()
        return p
    }

    /** [play], running. */
    private fun running(rom: File = game()): GamePlay = play(rom).also {
        assertTrue(it.launch(GameEnv(FakeEnvSink()), CoreOptions(fake.host)), it.refused)
        it.started()
    }

    private fun z64() = ByteArray(0x2000) { (it * 7).toByte() }.also {
        byteArrayOf(0x80.toByte(), 0x37, 0x12, 0x40).copyInto(it)
        "A GAME              ".toByteArray().copyInto(it, 0x20)
        "NTSE".toByteArray().copyInto(it, 0x3B)
    }
    private fun swapped(b: ByteArray, n: Int) = ByteArray(b.size) { b[it / n * n + (n - 1 - it % n)] }
    private fun game(name: String = "Game.z64", bytes: ByteArray = z64()) = File(roms, name).also { it.writeBytes(bytes) }
    private fun loaded() = fake.calls.last { it.startsWith("loadGame(") }.removePrefix("loadGame(").removeSuffix(")").split(',')
    private fun saves(o: SavesOptions) = SavesStore(File(files, SavesStore.DIR)).save(o)
    private fun state(slot: Int, name: String = "Game") = File(files, "states/" + StateSlots.fileName(name, slot)).also {
        it.parentFile.mkdirs(); it.writeBytes(StateFormat.wrap(byteArrayOf(1, 2, 3, 4)))
    }
    private fun recovery(name: String = "Game") = GameStates.Recovery.find(platform.dirs, name)
    private fun statesLoaded() = fake.calls.count { it.startsWith("loadState(") }

    // ---- the file ----

    @Test fun everyByteOrderIsTheSameGameAndPlaysFromItsOwnFile() {
        val md5s = listOf(game("a.z64"), game("b.v64", swapped(z64(), 2)), game("c.n64", swapped(z64(), 4))).map { f ->
            val p = running(f)
            assertEquals(listOf(f.absolutePath, f.nameWithoutExtension, "false"), loaded())
            assertNotNull(p.md5)
        }
        assertEquals(1, md5s.toSet().size, "$md5s")
    }

    @Test fun aZipPlaysTheGameInItUnderTheZipsName() {
        val zip = File(roms, "Packed.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("readme.txt")); z.write("hello".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("inside.z64")); z.write(z64()); z.closeEntry()
        }
        running(zip)
        val (path, name) = loaded()
        assertContentEquals(z64(), File(path).readBytes())
        assertEquals("Packed", name)
    }

    @Test fun whatIsNoGameIsRefusedWithAReason() {
        assertNotNull(play(File(roms, "gone.z64")).refused)
        assertNotNull(play(game("text.z64", ByteArray(5000) { 'x'.code.toByte() })).refused)
        assertNotNull(play(game("empty.z64", ByteArray(0))).refused)
        assertFalse(open!!.launch(GameEnv(FakeEnvSink()), CoreOptions(fake.host)))
        assertEquals(0, fake.calls.count { it.startsWith("loadGame(") })
    }

    /** The core would take it for a game never saved and write a new one over it. */
    @Test fun aSaveThatIsThereAndCannotBeReadRefusesTheStart() {
        File(files, "saves/Game.srm").mkdirs() // reading a folder fails for everyone, root too
        val p = play(game())
        assertTrue(p.refused!!.contains("Game.srm"), p.refused)
        assertFalse(p.launch(GameEnv(FakeEnvSink()), CoreOptions(fake.host)))
    }

    // ---- where the game goes on from ----

    @Test fun aFirstPlayStartsFresh() {
        running()
        assertEquals(0, statesLoaded())
    }

    @Test fun askGoesOnFromTheQuitSaveWhileThereIsNothingToAskWith() {
        state(StateSlots.AUTO)
        running()
        assertEquals(1, statesLoaded())
    }

    @Test fun neverStartsFreshThoughThereIsAState() {
        saves(SavesOptions(continueOnPlay = ContinueOnPlay.Never))
        state(StateSlots.AUTO)
        running()
        assertEquals(0, statesLoaded())
    }

    @Test fun aRecoveryStateNewerThanTheQuitSaveIsTriedOnce() {
        answers["saveState"] = byteArrayOf(9)
        val first = running()
        assertTrue(first.saveRecovery("background"))
        assertTrue(first.stopHost()); assertTrue(first.awaitWrites())
        assertEquals(0, statesLoaded())
        running()
        assertEquals(1, statesLoaded())
        // That start ended without writing another: it isn't taken again.
        running()
        assertEquals(1, statesLoaded())
    }

    private fun leftWithARecoveryState() {
        answers["saveState"] = byteArrayOf(9)
        running().let { assertTrue(it.saveRecovery("background")); it.stopHost(); it.awaitWrites() }
        assertNotNull(recovery())
    }

    @Test fun aStartEndedBeforeItsStateIsLoadedDoesNotUseUpTheRecoveryState() {
        leftWithARecoveryState()
        play(game()) // closed here, still preparing
        running()
        assertEquals(1, statesLoaded())
    }

    @Test fun aGameThatPlaysOnFromItsRecoveryStateMayComeBackToIt() {
        leftWithARecoveryState()
        running().let { ticker.pass(30_000); it.stopHost() } // no picture yet
        running().stopHost()
        assertEquals(1, statesLoaded(), "no picture came of it")
        platform.kv("states").edit().remove("recovery_try/Game").commit()
        running()
        ticker.pass(9_000)
        answers["framesDrawn"] = 500
        ticker.pass(12_000)
        running() // the power went off meanwhile
        assertEquals(3, statesLoaded())
    }

    @Test fun aRendererThatShowsNothingDoesNotUseUpTheRecoveryState() {
        leftWithARecoveryState()
        onTrial = true
        val first = running() // and the driver takes the process with it
        assertEquals(1, statesLoaded())
        val again = running()
        assertEquals(2, statesLoaded())
        // The other renderer starts from the same place, not asked for it again.
        assertEquals(GameLaunch.STATE_RECOVERY, first.again().loadState)
        assertFalse(first.again().outsideStart)
        onTrial = false
        again.rendererWorks()
        running() // it did show something, and went down all the same
        assertEquals(2, statesLoaded())
    }

    // ---- never lose a save ----

    @Test fun aCleanEndIsClean() {
        val p = running()
        assertTrue(p.stopHost())
        assertTrue(p.awaitWrites())
    }

    @Test fun aSaveTheCoreCouldNotWriteIsNoCleanEnd() {
        val p = running()
        answers["saveRamFailed"] = 32768L
        assertFalse(p.stopHost())
    }

    @Test fun aCoreThatDoesNotStopIsNoCleanEnd() {
        val p = running()
        answers["stop"] = false
        assertFalse(p.stopHost())
    }

    @Test fun aRecoveryStateThatFailsIsNoCleanEndUntilOneIsKept() {
        val p = running()
        answers["framesRun"] = 1000
        assertFalse(p.saveRecovery("background"))
        assertFalse(p.awaitWrites())
        answers["saveState"] = byteArrayOf(1)
        assertTrue(p.saveRecovery("background"))
        assertTrue(p.awaitWrites())
    }

    private fun slowStates(ms: Long) {
        val thread = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it).apply { isDaemon = true } }
        states = Executor { job -> thread.execute { Thread.sleep(ms); job.run() } }
    }

    @Test fun aRecoveryStateThatComesLateCounts() {
        slowStates(2_500)
        val p = running()
        answers["framesRun"] = 1000
        answers["saveState"] = byteArrayOf(1)
        assertFalse(p.saveRecovery("background"), "the player doesn't wait for it")
        assertTrue(p.stopHost())
        assertTrue(p.awaitWrites(), "the end does")
        assertNotNull(recovery())
    }

    @Test fun aCloseByTheSystemWaitsForTheRecoveryStateWhileItMay() {
        slowStates(2_500)
        val p = running()
        answers["framesRun"] = 1000
        answers["saveState"] = byteArrayOf(1)
        p.closeWithin(20_000)
        assertTrue(p.saveRecovery("background"))
    }

    @Test fun aQuitSaveMakesUpForARecoveryStateThatFailed() {
        val p = running()
        answers["framesRun"] = 1000
        assertFalse(p.saveRecovery("background"))
        answers["saveState"] = byteArrayOf(5)
        assertTrue(p.quitSave(QuitRules.QuitSave.Take))
        assertTrue(p.stopHost())
        assertTrue(p.awaitWrites())
    }

    @Test fun aGameInItsFirstMomentsHasNoStateToLose() {
        val p = running()
        answers["framesRun"] = 10
        assertFalse(p.saveRecovery("background"))
        assertTrue(p.awaitWrites())
    }

    @Test fun aQuitSaveTakesTheRecoveryStatesPlace() {
        answers["saveState"] = byteArrayOf(5)
        val p = running()
        assertTrue(p.saveRecovery("background"))
        assertNotNull(recovery())
        assertTrue(p.quitSave(QuitRules.QuitSave.Take))
        assertTrue(p.stopHost()); assertTrue(p.awaitWrites())
        assertNull(recovery())
        assertNotNull(GameStates(platform, "Game").savedAt(StateSlots.AUTO))
    }

    @Test fun aQuitSaveThatCannotBeWrittenKeepsTheRecoveryStateAndIsNoCleanEnd() {
        answers["saveState"] = byteArrayOf(5)
        val p = running()
        assertTrue(p.saveRecovery("background"))
        // Neither Joey64's own storage nor the data folder takes it: files stand where the folders go.
        File(files, "states").let { it.deleteRecursively(); it.writeText("") }
        File(files, "quitsave").let { it.deleteRecursively(); it.writeText("") }
        p.quitSave(QuitRules.QuitSave.Take)
        p.stopHost()
        assertFalse(p.awaitWrites())
        assertNotNull(recovery())
    }

    /** A picked data folder's save is in place before the core reads it, and the played one is back in it after the stop. */
    @Test fun aPickedFoldersSaveIsPlayedAndGoesBack() {
        val card = tmp.newFolder("card")
        assertTrue(DataFolders.set(platform, card.absolutePath) { SrmSync.forget(platform::kv) })
        val theirs = File(card, "saves/Game.srm").also { it.parentFile.mkdirs(); it.writeText("from the card"); it.setLastModified(2_000_000) }
        val work = File(files, "saves/Game.srm")
        val p = play(game())
        assertEquals("from the card", work.readText())
        assertTrue(p.launch(GameEnv(FakeEnvSink()), CoreOptions(fake.host)), p.refused)
        p.started()
        work.writeText("played on"); work.setLastModified(3_000_000)
        assertTrue(p.stopHost())
        p.pushSaveRam()
        assertTrue(p.awaitWrites())
        assertEquals("played on", theirs.readText())
    }

    /** A 64DD disk's copy takes longer than a player looking on would wait. */
    @Test fun theLastCopyToAPickedFolderIsWaitedForUntilTheSystemsTimeIsUp() {
        val card = tmp.newFolder("card")
        assertTrue(DataFolders.set(platform, card.absolutePath) { SrmSync.forget(platform::kv) })
        val theirs = File(card, "saves/Game.srm")
        val work = File(files, "saves/Game.srm")
        slowStates(2_500)
        val p = running()
        work.parentFile.mkdirs(); work.writeText("played on"); work.setLastModified(3_000_000)
        assertTrue(p.stopHost())
        p.pushSaveRam()
        assertFalse(theirs.isFile)
        p.pushSaveRam(last = true)
        assertEquals("played on", theirs.readText())
        slowStates(60_000)
        val t0 = System.nanoTime()
        running().run { closeWithin(1_000); pushSaveRam(last = true) }
        assertTrue(System.nanoTime() - t0 < 10_000_000_000L)
    }

    /** A failed write is tried again by the host; the play only asks how it stands. */
    @Test fun theSaveRamIsAskedForWhileTheGameRuns() {
        running()
        val before = fake.calls.count { it == "saveRamFailed()" }
        ticker.pass(9_100)
        assertEquals(before + 3, fake.calls.count { it == "saveRamFailed()" })
    }

    // ---- hotkeys that change a setting ----

    @Test fun theVolumeStepsByFiveAndIsKept() {
        val p = running()
        val store = AudioStore(File(files, "audio"))
        val was = store.forGame("Game").volume
        val select = com.joeysretro.joey64.platform.PadKey.BUTTON_SELECT
        fun key(code: Int, down: Boolean) = p.controls.key(com.joeysretro.joey64.platform.PadKeyEvent(1, code, down, fromPad = true))
        key(select, true)
        key(com.joeysretro.joey64.platform.PadKey.DPAD_DOWN, true)
        assertEquals(was - 5, store.forGame("Game").volume)
        assertTrue(fake.calls.last { it.startsWith("setAudio(") }.startsWith("setAudio(${was - 5},"))
    }
}
