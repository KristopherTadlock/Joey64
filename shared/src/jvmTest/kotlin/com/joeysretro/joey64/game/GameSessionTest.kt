package com.joeysretro.joey64.game

import com.joeysretro.joey64.controls.HotkeyAction
import com.joeysretro.joey64.controls.Hotkeys
import com.joeysretro.joey64.controls.QuitTo
import com.joeysretro.joey64.host.GameHost
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent
import java.io.File
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Records GameHost calls; returns type defaults (loadGame/loadCore true via [answers]). */
class FakeGameHost(private val answers: Map<String, Any?> = emptyMap()) {
    val calls = ArrayList<String>()
    val host: GameHost = Proxy.newProxyInstance(
        javaClass.classLoader, arrayOf(GameHost::class.java),
    ) { _, m, args ->
        calls += m.name + (args?.joinToString(",", "(", ")") { a: Any? -> "$a" } ?: "()")
        answers[m.name] ?: when (m.returnType) {
            Boolean::class.javaPrimitiveType -> true
            Int::class.javaPrimitiveType -> 0
            Long::class.javaPrimitiveType -> 0L
            Double::class.javaPrimitiveType -> 0.0
            String::class.java -> ""
            IntArray::class.java -> IntArray(0)
            else -> null
        }
    } as GameHost
}

class FakeEnvSink(initial: Map<String, String> = emptyMap()) : EnvSink {
    val env = initial.toMutableMap()
    override fun set(key: String, value: String) { env[key] = value }
    override fun unset(key: String) { env.remove(key) }
    override fun get(key: String): String? = env[key]
}

class GameLaunchTest {
    @Test fun jsonRoundTripEveryField() {
        val launch = GameLaunch(
            romPath = "/cache/current.rom", saveName = "game", outsideStart = true,
            loadState = "slot:3", casualState = true, wasHardcore = true, hardcorePlay = false,
            sourceUri = "content://x", sourceName = "game.z64", title = "Game", md5 = "abc",
            knownMd5 = "def", gameCode = "NALE", stateRing = true, ddCart = "cart",
            isDisk = true, needsCart = "NALE", netplayHost = "1:2:auto", netplayJoin = "127.0.0.1:1:1",
            netplayName = "Sam", netplayKeys = "k1,k2", netplayKey = "k", playNote = "note",
            trialToken = "tok", rom = "/roms/game.z64",
            dev = DevStart(env = "A=1", opts = "k=v", sharp = true), trusted = true,
        )
        assertEquals(launch, GameLaunch.fromJson(launch.toJson(), debuggable = true))
    }

    @Test fun untrustedDropsTrustedOnlyFields() {
        val launch = GameLaunch(rom = "/roms/g.z64", romPath = "/cache/x", netplayJoin = "h:1:1",
            loadState = "auto", md5 = "abc", trusted = false)
        val back = GameLaunch.fromJson(launch.toJson())
        assertEquals(GameLaunch(rom = "/roms/g.z64"), back)
        assertEquals(GameLaunch(rom = "/roms/g.z64"), launch.untrusted())
    }

    @Test fun devSwitchesOnlyInDebugBuilds() {
        val launch = GameLaunch(trusted = true, dev = DevStart(env = "A=1"))
        assertNull(GameLaunch.fromJson(launch.toJson(), debuggable = false).dev)
        assertEquals("A=1", GameLaunch.fromJson(launch.toJson(), debuggable = true).dev?.env)
    }

    @Test fun extraNameTable() {
        // The table equals MainActivity's constants (delegated there since item 9).
        assertEquals("com.joeysretro.joey64.ROM_PATH", GameLaunch.EXTRA_ROM_PATH)
        assertEquals("com.joeysretro.joey64.TRIAL_TOKEN", GameLaunch.EXTRA_TRIAL_TOKEN)
        assertEquals("com.joeysretro.joey64.launcher.IS_DISK", GameLaunch.EXTRA_IS_DISK)
        assertEquals(24, GameLaunch.TRUSTED_KEYS.size)
        assertEquals(GameLaunch.TRUSTED_KEYS.size, GameLaunch.TRUSTED_KEYS.toSet().size)
    }
}

class GameEnvTest {
    @Test fun phase1ClearsNetplayAndDevWins() {
        val launch = GameLaunch(trusted = true, dev = DevStart(env = "N64_FRAMESKIP=9"))
        val plan = GameEnv.phase1(launch, listOf("N64_OLD"),
            mapOf("N64_FRAMESKIP" to "1", "N64_RUNAHEAD" to "2", "N64_PRESET" to "x")) { it == "N64_PRESET" }
        val sink = FakeEnvSink(mapOf("N64_NETPLAY" to "old", "N64_OLD" to "1", "N64_PRESET" to "keep"))
        GameEnv(sink).apply(plan)
        assertNull(sink.env["N64_NETPLAY"]) // room cleared for a game without one
        assertNull(sink.env["N64_OLD"])
        assertEquals("9", sink.env["N64_FRAMESKIP"]) // dev wins over settings
        assertEquals("2", sink.env["N64_RUNAHEAD"])
        assertEquals("keep", sink.env["N64_PRESET"]) // already set wins
    }

    @Test fun phase1RoomFromTrustedLaunchOnly() {
        val trusted = GameEnv.phase1(GameLaunch(trusted = true, netplayHost = "9:2:auto"),
            emptyList(), emptyMap()) { false }
        assertTrue(trusted.contains(EnvWrite("N64_NETPLAY_SERVE", "9:2:auto")))
        val untrusted = GameEnv.phase1(GameLaunch(trusted = false, netplayHost = "9:2:auto"),
            emptyList(), emptyMap()) { false }
        assertFalse(untrusted.any { it.key == "N64_NETPLAY_SERVE" && it.value != null })
    }

    @Test fun phase2DevWinsAndUnsets() {
        val plan = GameEnv.phase2("N64_MOUSE=2", GameEnv.Phase2(
            gameCode = "NALE", mouse = true, cacheHome = "/cache", room = true, rollbackCap = 3))
        assertFalse(plan.any { it.key == "N64_MOUSE" })
        assertTrue(plan.contains(EnvWrite("N64_GAME_CODE", "NALE")))
        assertTrue(plan.contains(EnvWrite("N64_NETPLAY_RB_CAP", "3")))
        assertTrue(plan.contains(EnvWrite("N64_VRU_MODEL", null)))
        val noRoom = GameEnv.phase2(null, GameEnv.Phase2(room = false, rollbackCap = 3))
        assertFalse(noRoom.any { it.key == "N64_NETPLAY_RB_CAP" })
    }

    @Test fun sinkRefusesAfterStartAndViewTracksWrites() {
        val sink = FakeEnvSink(mapOf("N64_X" to "preset"))
        val env = GameEnv(sink)
        env.apply(listOf(EnvWrite("N64_X", "written")))
        assertEquals("written", env.view("N64_X"))
        env.markStarted()
        assertFalse(env.apply(listOf(EnvWrite("N64_X", "late"))))
        assertEquals("written", sink.env["N64_X"])
    }

    @Test fun noSystemGetenvN64InShared() {
        val root = File("src/jvmCommonMain")
        if (!root.exists()) return
        val offenders = root.walkTopDown().filter { it.extension == "kt" }
            .filter { it.readText().contains("System.getenv(\"N64_") }.map { it.path }.toList()
        assertEquals(emptyList<String>(), offenders)
    }
}

class CoreOptionsTest {
    @Test fun setOptionBeforeStartLiveAfter() {
        val fake = FakeGameHost()
        val options = CoreOptions(fake.host, upscaleCap = { 2 })
        options.set(CoreOptions.UPSCALE_KEY, "8x")
        options.setAll(mapOf("a" to "1", "b" to "2"), devOpts = "b=9")
        options.setDevOpts("b=9")
        options.markStarted()
        options.set("a", "3")
        assertEquals(
            listOf("setOption(${CoreOptions.UPSCALE_KEY},2x)", "setOption(a,1)", "setOption(b,9)"),
            fake.calls.filter { it.startsWith("setOption(") },
        )
        assertTrue(fake.calls.any { it.startsWith("setOptionsLive") })
    }
}

class SessionTest {
    private class Harness(
        val launch: GameLaunch = GameLaunch(trusted = true, romPath = "/r"),
        answers: Map<String, Any?> = emptyMap(),
        val gpuSettings: List<com.joeysretro.joey64.GpuRules.Setting> = emptyList(),
    ) {
        val fake = FakeGameHost(answers)
        val sink = FakeEnvSink()
        val ends = ArrayList<SessionEnd>()
        val order = ArrayList<String>()
        var loadCoreOk = true
        var launchOk = true
        var stopOk = true
        var writesOk = true
        val timers = ArrayList<() -> Unit>()
        val work = object : GameSession.Work {
            override fun reserve() = true.also { order += "reserve" }
            override fun stores() { order += "stores" }
            override fun settingsEnv() = mapOf("N64_RUNAHEAD" to "1")
            override fun coreOptions(options: CoreOptions, env: GameEnv, parallel: Boolean) { order += "coreOptions"; options.set("k", "v") }
            override fun loadCore() = loadCoreOk.also { order += "loadCore" }
            override fun prepare() { order += "prepare" }
            override fun launch(env: GameEnv, options: CoreOptions): Boolean {
                order += "launch"
                env.apply(GameEnv.phase2(null, GameEnv.Phase2(gameCode = "NALE")))
                return launchOk
            }
            override fun started() { order += "started" }
            override fun pause(paused: Boolean) { order += "pause($paused)" }
            override fun saveRecovery(why: String) = true.also { order += "recovery($why)" }
            override fun quitSave(save: QuitRules.QuitSave) = true.also { order += "quitSave($save)" }
            override fun clearRecovery() { order += "clearRecovery" }
            override fun pushSaveRam(last: Boolean) { order += if (last) "last push" else "push" }
            override fun stopHost() = stopOk.also { order += "stop" }
            override fun awaitWrites() = writesOk.also { order += "awaitWrites" }
            override fun releaseFolder() { order += "release" }
        }
        val hooks = GameHooks(
            exit = object : SessionExit {
                override fun close(end: SessionEnd) { ends += end }
                override fun restart(next: GameLaunch) { order += "restart" }
                override fun endProcess() { order += "endProcess" }
            },
            envSink = sink,
            gpu = object : GpuSetup {
                override fun beforeCore() = "parallel".also { order += "gpu" }
                override fun settings() = gpuSettings
            },
            ticker = object : Ticker {
                override fun after(delayMs: Long, run: () -> Unit): Ticker.Handle {
                    timers += run
                    return object : Ticker.Handle { override fun cancel() { timers -= run } }
                }
            },
        )
        val session = GameSession(launch, GamePlatform.Android, fake.host, hooks, work)
    }

    @Test fun startOrder() {
        val h = Harness()
        h.session.begin()
        assertEquals(GameSession.Phase.WaitingSurface, h.session.phase)
        h.session.surfaceReady(true)
        assertEquals(listOf("reserve", "stores", "gpu", "coreOptions", "loadCore", "prepare", "launch", "started"), h.order)
        assertTrue(h.fake.calls.contains("setRenderer(true)"))
        assertTrue(h.fake.calls.contains("start()"))
        assertEquals("NALE", h.sink.env["N64_GAME_CODE"])
        assertEquals(GameSession.Phase.Running, h.session.phase)
    }

    @Test fun failedLoadCoreClosesFailed() {
        val h = Harness(); h.loadCoreOk = false
        h.session.begin()
        assertEquals(listOf<SessionEnd>(SessionEnd.Failed("load")), h.ends)
    }

    @Test fun quitRulesAndEnd() {
        assertEquals(QuitRules.QuitSave.Room, QuitRules.quitSave(true, 0, false, true))
        assertEquals(QuitRules.QuitSave.Stuck, QuitRules.quitSave(false, 2001, false, true))
        assertEquals(QuitRules.QuitSave.StartLoadFailed, QuitRules.quitSave(false, 0, true, true))
        assertEquals(QuitRules.QuitSave.SaveOnQuitOff, QuitRules.quitSave(false, 0, false, false))
        assertEquals(QuitRules.QuitSave.Take, QuitRules.quitSave(false, 2000, false, true))
        val h = Harness()
        h.session.begin(); h.session.surfaceReady(true)
        h.session.quit(QuitTo.Exit)
        assertEquals(listOf<SessionEnd>(SessionEnd.Exit), h.ends)
    }

    @Test fun lifecycleHiddenShown() {
        val h = Harness()
        h.session.begin(); h.session.surfaceReady(true)
        h.session.hidden()
        assertTrue(h.order.contains("pause(true)"))
        h.session.shown()
        assertTrue(h.order.contains("pause(false)"))
        h.session.pauseHotkeyHeld = true
        h.order.clear(); h.session.hidden(); h.session.shown()
        assertFalse(h.order.contains("pause(false)"))
    }

    private fun running(answers: Map<String, Any?> = emptyMap()) =
        Harness(answers = answers).also { it.session.begin(); it.session.surfaceReady(true); it.order.clear() }

    @Test fun aStopByTheSystemSavesThenStopsAndEndsClean() {
        val h = running()
        h.session.hidden().get()
        assertTrue(h.session.end())
        assertEquals(listOf("pause(true)", "recovery(background)", "push", "stop", "last push", "awaitWrites", "release"), h.order)
        // Asked again (a second signal), it does nothing twice.
        assertTrue(h.session.end())
        assertEquals(1, h.order.count { it == "stop" })
    }

    @Test fun aFailedLastSaveIsNoCleanEnd() {
        val h = running(); h.stopOk = false
        assertFalse(h.session.end())
        // What's left is still done, and the process is ended for a core that is stuck.
        assertEquals(listOf("stop", "last push", "awaitWrites", "release", "endProcess"), h.order)
        val w = running(); w.writesOk = false
        assertFalse(w.session.end())
        assertFalse("endProcess" in w.order)
    }

    @Test fun quitKeepsTheRecoveryStateUntilItsOwnSaveIsIn() {
        val h = running()
        h.session.quit(QuitTo.Library)
        assertTrue("quitSave(Take)" in h.order)
        assertFalse("clearRecovery" in h.order) // the write clears it, once it's done
        assertTrue(h.session.keepRecovery)
        // Going to the background while it quits saves nothing over it.
        h.order.clear(); h.session.hidden()
        assertFalse(h.order.any { it.startsWith("recovery") })
        assertTrue(QuitRules.keepRecovery(QuitRules.QuitSave.StartLoadFailed))
        assertTrue(QuitRules.keepRecovery(QuitRules.QuitSave.Stuck))
        assertFalse(QuitRules.keepRecovery(QuitRules.QuitSave.SaveOnQuitOff))
    }

    @Test fun theCoreStoppingByItselfEndsThePlay() {
        val h = running(mapOf("coreShutDown" to 3, "framesDrawn" to 500))
        h.timers.toList().forEach { it() }
        assertEquals(listOf<SessionEnd>(SessionEnd.Stopped(3)), h.ends)
        assertFalse(h.order.any { it.startsWith("quitSave") }) // no state can be taken from it
        assertTrue(h.session.keepRecovery)
        val black = running(mapOf("coreShutDown" to 3))
        black.timers.toList().forEach { it() }
        assertEquals(listOf<SessionEnd>(SessionEnd.Failed("stopped: 3")), black.ends)
    }

    @Test fun aSignalBeforeTheGameRunsStartsNothing() {
        val h = Harness()
        h.session.begin()
        assertTrue(h.session.cancelStart())
        h.session.surfaceReady(true)
        assertFalse(h.session.started)
        assertFalse(h.fake.calls.contains("start()"))
        assertFalse(running().session.cancelStart())
    }

    @Test fun gpuSettingsLeaveWhatIsSet() {
        fun st(k: String, v: String, core: Boolean = false) =
            com.joeysretro.joey64.GpuRules.Setting(key = k, value = v, rule = "test", coreOption = core)
        val h = Harness(gpuSettings = listOf(st("N64_RUNAHEAD", "9"), st("N64_PACE_BASE_US", "900"), st("core-key", "x", core = true)))
        h.session.begin()
        assertEquals("1", h.sink.env["N64_RUNAHEAD"]) // the player's setting
        assertEquals("900", h.sink.env["N64_PACE_BASE_US"])
        assertEquals("1", h.sink.env["N64_PACE_LEAD_TABLE"])
        assertTrue(h.fake.calls.contains("setOption(core-key,x)"))
        assertNull(h.sink.env["core-key"])
    }

    @Test fun restartLaunchRules() {
        val current = GameLaunch(trusted = true, outsideStart = true, sourceUri = "u")
        val saved = RestartRules.forSettings(current, "/rom", "save", "md5", fresh = false, saved = true, hardcoreOn = true)
        assertEquals("recovery", saved.loadState); assertTrue(saved.casualState); assertTrue(saved.wasHardcore)
        assertTrue(saved.outsideStart)
        val fresh = RestartRules.forSettings(current, "/rom", "save", null, fresh = true, saved = false, hardcoreOn = false)
        assertNull(fresh.loadState); assertFalse(fresh.outsideStart); assertFalse(fresh.casualState)
        val hc = RestartRules.inHardcore(current, "/rom", "save", "md5")
        assertTrue(hc.hardcorePlay); assertNull(hc.loadState); assertNull(hc.playNote)
        assertFalse(RestartRules.savesForRestart(fresh = false, startLoadFailed = false, room = true))
    }
}

class HotkeyInputTest {
    private class Cb : HotkeyInput.Callbacks {
        val edges = ArrayList<Pair<HotkeyAction, Boolean>>()
        var menu = 0
        var released = 0
        override fun inGame() = true
        override fun quitting() = false
        override fun menuOpen() = false
        override fun openMenu() { menu++ }
        override fun hotkeyEdge(action: HotkeyAction, down: Boolean, repeat: Boolean) { edges += action to down }
        override fun hotkeyButtonReleased() { released++ }
        override fun gameSharkHeld() = false
        override fun gameSharkRelease() {}
        override fun volumeHeld() = false
        override fun volumeRelease() {}
        override fun macroKeyUp(code: Int) = false
        override fun macroKey(device: Int, code: Int, down: Boolean, withHotkey: Boolean) = false
        override fun playerFor(device: Int) = 0
        override fun padHasNoBack(device: Int) = true
    }

    private fun ev(code: Int, down: Boolean) = PadKeyEvent(1, code, down, fromPad = true)

    @Test fun combinedAndAloneAndGamesRelease() {
        val cb = Cb(); val input = HotkeyInput(Hotkeys(), cb)
        // Save is hotkey button + R1 by default.
        assertFalse(input.key(ev(PadKey.BUTTON_R1, true))) // the game's press
        assertTrue(input.key(ev(PadKey.BUTTON_SELECT, true)))
        assertFalse(input.key(ev(PadKey.BUTTON_R1, false))) // release whose press went to the game
        assertTrue(input.key(ev(PadKey.BUTTON_R1, true)))
        assertTrue(input.key(ev(PadKey.BUTTON_R1, false)))
        assertEquals(listOf(HotkeyAction.Save to true, HotkeyAction.Save to false), cb.edges)
        assertTrue(input.key(ev(PadKey.BUTTON_SELECT, false)))
        assertEquals(1, cb.released)
        // PauseMenu alone (Back) opens on the press, swallows the release.
        assertTrue(input.key(ev(PadKey.BACK, true))); assertTrue(input.key(ev(PadKey.BACK, false)))
        assertEquals(1, cb.menu)
    }

    @Test fun pauseByY() {
        val cb = Cb(); val input = HotkeyInput(Hotkeys(), cb)
        input.key(ev(PadKey.BUTTON_SELECT, true))
        assertTrue(input.key(ev(PadKey.BUTTON_Y, true)))
        assertEquals(1, cb.menu)
    }
}

class DevControlTest {
    @Test fun verbs() {
        assertEquals(DevCommand.Stick(10, -5, 200, 1), DevControl.parse("stick 10 -5 200 1"))
        assertEquals(DevCommand.Buttons(listOf("A", "B"), 150), DevControl.parse("buttons A,B"))
        assertEquals(DevCommand.Problem("disconnect", 1, "8BitDo"), DevControl.parse("problem disconnect 1 8BitDo"))
        assertEquals(DevCommand.Dump("snap1"), DevControl.parse("dump snap1"))
        assertEquals(DevCommand.Logs, DevControl.parse("logs"))
        assertEquals(DevCommand.RaEvent("ra_event.json"), DevControl.parse("ra-event"))
        assertEquals(DevCommand.Hardcore(true), DevControl.parse("hardcore on"))
        assertEquals(DevCommand.Env("N64_X=0"), DevControl.parse("env N64_X=0"))
        assertNull(DevControl.parse("bogus"))
        assertNull(DevControl.parse("hardcore maybe"))
    }
}

class GameSettingsLiveTest {
    @Test fun askOncePerChangeNeverInRoom() {
        val live = GameSettingsLive()
        val rows = listOf(GameSettingsLive.PendingRow("v:Resolution", "Resolution", "2x"))
        assertNull(live.askRestart(rows, room = true))
        assertEquals(rows, live.askRestart(rows, room = false)?.rows)
        assertNull(live.askRestart(rows, room = false)) // asked once
        val changed = listOf(GameSettingsLive.PendingRow("v:Resolution", "Resolution", "4x"))
        assertEquals(changed, live.askRestart(changed, room = false)?.rows)
        val pak = listOf(GameSettingsLive.PendingRow("e:ExpansionPak", "Expansion Pak", "Off"))
        assertTrue(live.askRestart(pak, room = false)?.fresh == true)
    }
}
