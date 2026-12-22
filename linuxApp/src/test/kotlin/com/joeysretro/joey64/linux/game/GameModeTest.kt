package com.joeysretro.joey64.linux.game

import com.joeysretro.joey64.linux.run.RunContract
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Future
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TileDiffTest {
    private fun buffer(w: Int, h: Int): ByteBuffer =
        ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())

    @Test
    fun `unchanged frame has no dirty tiles`() {
        val a = buffer(200, 130)
        val b = buffer(200, 130)
        assertTrue(TileDiff.diff(a, b, 200, 130).all { it == 0L })
    }

    @Test
    fun `one changed pixel dirties its tile only`() {
        val a = buffer(200, 130)
        val b = buffer(200, 130)
        a.putInt((70 * 200 + 130) * 4, 0x11223344) // tile x=2, y=1
        val mask = TileDiff.diff(a, b, 200, 130)
        val index = 1 * TileDiff.tilesX(200) + 2
        assertEquals(1L shl index, mask[0])
    }

    @Test
    fun `null previous is all dirty without excess bits`() {
        val mask = TileDiff.diff(buffer(200, 130), null, 200, 130)
        val tiles = TileDiff.tilesX(200) * TileDiff.tilesY(130) // 4*3=12
        assertEquals((1L shl tiles) - 1, mask[0])
    }

    @Test
    fun `moved card dirties old and new tiles`() {
        val a = buffer(256, 128)
        val b = buffer(256, 128)
        for (y in 10 until 50) for (x in 10 until 50) b.putInt((y * 256 + x) * 4, -1)
        for (y in 10 until 50) for (x in 150 until 190) a.putInt((y * 256 + x) * 4, -1)
        val mask = TileDiff.diff(a, b, 256, 128)
        // tile (0,0) vacated, tile (2,0) occupied; nothing else.
        assertEquals((1L shl 0) or (1L shl 2), mask[0])
    }
}

class OverlayPacerTest {
    @Test
    fun `running caps at 30Hz and only when invalidated`() {
        var now = 0L
        val pacer = OverlayPacer(60) { now }
        assertFalse(pacer.shouldRender(visible = true, paused = false))
        pacer.invalidate()
        assertTrue(pacer.shouldRender(visible = true, paused = false))
        pacer.invalidate()
        now += 16_000_000 // one 60Hz frame later: still capped
        assertFalse(pacer.shouldRender(visible = true, paused = false))
        now += 18_000_000 // past 1/30s
        assertTrue(pacer.shouldRender(visible = true, paused = false))
    }

    @Test
    fun `paused renders at panel refresh, invisible never`() {
        var now = 0L
        val pacer = OverlayPacer(60) { now }
        pacer.invalidate()
        assertFalse(pacer.shouldRender(visible = false, paused = true))
        assertTrue(pacer.shouldRender(visible = true, paused = true))
        pacer.invalidate()
        now += 17_000_000
        assertTrue(pacer.shouldRender(visible = true, paused = true))
    }
}

class GameInputRouterTest {
    @Test
    fun `hotkeys first, then capture, then game`() {
        val seen = mutableListOf<String>()
        var captures = false
        val router = GameInputRouter<String>(
            hotkeys = { seen += "hotkey:$it"; it == "menu" },
            uiCaptures = { captures },
            toUi = { seen += "ui:$it" },
            toGame = { seen += "game:$it" },
        )
        assertTrue(router.padEvent("menu"))
        assertFalse(router.padEvent("a"))
        captures = true
        assertFalse(router.padEvent("a"))
        assertEquals(
            listOf("hotkey:menu", "hotkey:a", "game:a", "hotkey:a", "ui:a"), seen)
    }

    @Test
    fun `pointer hits UI first, touch controls on miss`() {
        val seen = mutableListOf<String>()
        val router = GameInputRouter<String>(
            hotkeys = { false },
            uiCaptures = { true },
            toUi = {},
            toGame = {},
            uiHitTest = { x, _ -> x < 100f },
            pointerToUi = { x, _, _ -> seen += "ui:$x" },
            pointerToTouchControls = { x, _, _ -> seen += "touch:$x" },
        )
        assertTrue(router.pointer(50f, 0f, true))
        assertFalse(router.pointer(500f, 0f, true))
        assertEquals(listOf("ui:50.0", "touch:500.0"), seen)
    }
}

class GameLifecycleTest {
    private class FakeHooks : GameLifecycle.Hooks {
        val calls = mutableListOf<String>()
        var hiddenFails = false
        override fun hidden(): Future<*> {
            calls += "hidden"
            if (hiddenFails) error("the disk is full")
            return CompletableFuture.completedFuture(Unit)
        }
        override fun shown() { calls += "shown" }
        override fun detachSurface() { calls += "detach" }
        override fun attachSurface() { calls += "attach" }
    }

    @Test
    fun `a suspend saves and keeps the game's surface`() {
        val hooks = FakeHooks()
        val lifecycle = GameLifecycle(hooks, onTeardown = {})
        lifecycle.suspendNotice("power key")
        assertEquals(GameLifecycle.State.SUSPENDED, lifecycle.state)
        lifecycle.suspendNotice("going to sleep") // the second notice of one sleep saves nothing twice
        assertEquals(listOf("hidden"), hooks.calls)
        lifecycle.resumedNotice()
        lifecycle.resumedNotice()
        assertEquals(GameLifecycle.State.RUNNING, lifecycle.state)
        assertEquals(listOf("hidden", "shown"), hooks.calls)
    }

    @Test
    fun `sigterm in a suspend still tears down`() {
        val hooks = FakeHooks()
        var tornDown = 0
        val lifecycle = GameLifecycle(hooks, onTeardown = { tornDown++ })
        lifecycle.suspendNotice("power key")
        lifecycle.terminate("SIGTERM")
        lifecycle.terminate("SIGTERM") // sent twice: once is enough
        assertEquals(1, tornDown)
    }

    @Test
    fun `a failed save on sigterm still ends the play`() {
        val hooks = FakeHooks().apply { hiddenFails = true }
        var tornDown = false
        GameLifecycle(hooks, onTeardown = { tornDown = true }).terminate("SIGTERM")
        assertTrue(tornDown)
    }

    @Test
    fun `a suspend with the display lost gives the surface back`() {
        val hooks = FakeHooks()
        val lifecycle = GameLifecycle(hooks, onTeardown = {})
        lifecycle.masterLost()
        lifecycle.suspendNotice("power key")
        lifecycle.resumedNotice()
        assertEquals(listOf("detach", "hidden", "attach", "shown"), hooks.calls)
    }

    @Test
    fun `sigterm backgrounds then tears down, no quit save hook exists`() {
        val hooks = FakeHooks()
        var tornDown = false
        val lifecycle = GameLifecycle(hooks, onTeardown = { tornDown = true })
        lifecycle.terminate("SIGTERM")
        assertEquals(GameLifecycle.State.BACKGROUNDED, lifecycle.state)
        assertEquals(listOf("hidden"), hooks.calls)
        assertTrue(tornDown)
    }

    @Test
    fun `master loss detaches and return resumes`() {
        val hooks = FakeHooks()
        val lifecycle = GameLifecycle(hooks, onTeardown = {})
        lifecycle.masterLost()
        assertEquals(GameLifecycle.State.DETACHED, lifecycle.state)
        assertFalse(lifecycle.masterReturned(isMaster = false))
        assertTrue(lifecycle.masterReturned(isMaster = true))
        assertEquals(GameLifecycle.State.RUNNING, lifecycle.state)
        assertEquals(listOf("detach", "attach", "shown"), hooks.calls)
    }

    @Test
    fun `resume jump detector threshold`() {
        assertFalse(GameLifecycle.resumeJumped(1_000_000_000, 16_000_000))
        assertTrue(GameLifecycle.resumeJumped(30_000_000_000, 16_000_000))
    }
}

class GameModeSequencerTest {
    @Test
    fun `teardown order and quit contract files`() {
        val dir = Files.createTempDirectory("joey64-seq-test").toFile()
        val order = mutableListOf<String>()
        val hooks = object : GameModeSequencer.Hooks {
            override fun sessionEnd(): Boolean { order += "session"; return true }
            override fun stopUiProduction() { order += "ui" }
            override fun detachSurface() { order += "detach" }
            override fun closeAudio() { order += "audio" }
            override fun closeControllers() { order += "pads" }
            override fun destroyWindow() { order += "window" }
            override fun quitSdl() { order += "sdl" }
        }
        val sequencer = GameModeSequencer(hooks, cacheDir = dir)
        val code = sequencer.teardown(
            GameModeSequencer.Exit.QUIT_TO_LIBRARY,
            result = RunContract.Result(RunContract.Ended.QUIT, framesDrawn = 123),
        )
        assertEquals(RunContract.EXIT_START_LAUNCHER, code)
        assertEquals(
            listOf("session", "ui", "detach", "audio", "pads", "window", "sdl"), order)
        val result = RunContract.readAndDeleteResult(dir)
        assertEquals(RunContract.Ended.QUIT, result?.ended)
        assertEquals(123L, result?.framesDrawn)
    }

    @Test
    fun `progress starts with the first picture`() {
        val dir = Files.createTempDirectory("joey64-seq-test").toFile()
        val sequencer = GameModeSequencer(object : GameModeSequencer.Hooks {}, cacheDir = dir)
        val drawn = java.util.concurrent.atomic.AtomicLong()
        val first = java.util.concurrent.CountDownLatch(1)
        sequencer.startProgress(drawn::get, first::countDown)
        try {
            assertFalse(first.await(200, java.util.concurrent.TimeUnit.MILLISECONDS))
            assertFalse(RunContract.progressFile(dir).exists())
            drawn.set(7)
            assertTrue(first.await(10, java.util.concurrent.TimeUnit.SECONDS))
            val end = System.nanoTime() + 10_000_000_000L
            while (RunContract.readProgress(dir) != 7L && System.nanoTime() < end) Thread.sleep(10)
            assertEquals(7L, RunContract.readProgress(dir))
        } finally { sequencer.stopProgress() }
    }

    private fun endWith(saved: () -> Boolean, exit: GameModeSequencer.Exit): Pair<Int, RunContract.Result?> {
        val dir = Files.createTempDirectory("joey64-seq-test").toFile()
        val sequencer = GameModeSequencer(object : GameModeSequencer.Hooks {
            override fun sessionEnd() = saved()
        }, cacheDir = dir)
        val code = sequencer.teardown(exit, result = RunContract.Result(RunContract.Ended.QUIT, framesDrawn = 9))
        return code to RunContract.readAndDeleteResult(dir)
    }

    @Test
    fun `leaving is only clean with everything saved`() {
        assertEquals(0, endWith({ true }, GameModeSequencer.Exit.LEAVE).first)
        assertEquals(70, endWith({ false }, GameModeSequencer.Exit.LEAVE).first)
        assertEquals(70, endWith({ error("no space left") }, GameModeSequencer.Exit.LEAVE).first)
    }

    @Test
    fun `the library is told of a save that may be missing`() {
        val (code, result) = endWith({ false }, GameModeSequencer.Exit.QUIT_TO_LIBRARY)
        assertEquals(RunContract.EXIT_START_LAUNCHER, code)
        assertEquals(RunContract.Ended.CRASH, result?.ended)
        assertEquals("the last save may be missing", result?.why)
    }

    /** The game's place is saved by then: a full disk may cost the restart, not the clean end. */
    @Test
    fun `a disk with no room for the contract files still ends clean`() {
        fun end(exit: GameModeSequencer.Exit, returnTo: RunContract.ReturnTo = RunContract.ReturnTo.LIBRARY): Int {
            val full = Files.createTempFile("joey64-seq-test", "").toFile() // no folder can be made in it
            return GameModeSequencer(object : GameModeSequencer.Hooks { override fun sessionEnd() = true }, cacheDir = full).teardown(exit,
                next = RunContract.Next(RunContract.MODE_GAME, RunContract.Kind.SETTINGS, returnTo),
                result = RunContract.Result(RunContract.Ended.QUIT, framesDrawn = 9))
        }
        assertEquals(RunContract.EXIT_START_LAUNCHER, end(GameModeSequencer.Exit.QUIT_TO_LIBRARY))
        assertEquals(RunContract.EXIT_START_LAUNCHER, end(GameModeSequencer.Exit.RESTART_GAME))
        assertEquals(RunContract.EXIT_LEAVE, end(GameModeSequencer.Exit.RESTART_GAME, RunContract.ReturnTo.FRONTEND))
    }

    @Test
    fun `restart writes next and exits 12, a failing step does not skip the rest`() {
        val dir = Files.createTempDirectory("joey64-seq-test").toFile()
        val order = mutableListOf<String>()
        val hooks = object : GameModeSequencer.Hooks {
            override fun closeAudio() { error("boom") }
            override fun quitSdl() { order += "sdl" }
        }
        val sequencer = GameModeSequencer(hooks, cacheDir = dir)
        val code = sequencer.teardown(
            GameModeSequencer.Exit.RESTART_GAME,
            next = RunContract.Next(
                RunContract.MODE_GAME, RunContract.Kind.SWITCH,
                extras = mapOf(RunContract.EXTRA_ROM_PATH to "/roms/b.z64"),
            ),
        )
        assertEquals(RunContract.EXIT_RESTART_GAME, code)
        assertEquals(listOf("sdl"), order)
        val next = RunContract.readAndDeleteNext(dir)
        assertEquals(RunContract.Kind.SWITCH, next?.kind)
    }
}
