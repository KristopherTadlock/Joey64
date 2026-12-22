package com.joeysretro.joey64.linux.game

import com.joeysretro.joey64.game.GameLaunch
import com.joeysretro.joey64.linux.run.RunContract
import com.joeysretro.joey64.linux.shell.ShellScheduler
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SessionLoopTest {
    @Test
    fun `jobs from other threads run in order on the loop's thread, then it stops`() {
        val loop = SessionLoop(ShellScheduler())
        val seen = ArrayList<Pair<Int, Thread>>()
        thread {
            for (i in 1..3) loop.post { seen += i to Thread.currentThread() }
            loop.post { loop.stop() }
        }
        loop.run()
        assertEquals(listOf(1, 2, 3), seen.map { it.first })
        for (s in seen) assertSame(Thread.currentThread(), s.second)
    }

    @Test
    fun `a timer ends the wait`() {
        val scheduler = ShellScheduler()
        val loop = SessionLoop(scheduler, pumpMs = 60_000)
        scheduler.postDelayed(30) { loop.stop() }
        val t0 = System.nanoTime()
        loop.run()
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue(ms in 25..5_000, "$ms ms")
    }

    @Test
    fun `a wake takes the waiting work at once`() {
        val loop = SessionLoop(ShellScheduler(), pumpMs = 60_000)
        val queue = java.util.concurrent.ConcurrentLinkedQueue<Int>()
        var got: Int? = null
        thread { Thread.sleep(50); queue += 7; loop.wake() }
        val t0 = System.nanoTime()
        loop.run(work = { queue.poll()?.let { got = it; loop.stop() } })
        assertEquals(7, got)
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 5_000)
    }

    @Test
    fun `it sleeps while nothing asks`() {
        val scheduler = ShellScheduler()
        val loop = SessionLoop(scheduler, pumpMs = 100)
        var turns = 0; var pumps = 0
        scheduler.postDelayed(500) { loop.stop() }
        loop.run(pump = { pumps++ }, work = { turns++ })
        assertTrue(turns <= 12, "$turns turns in half a second")
        assertTrue(pumps in 2..6, "$pumps pumps")
    }

    @Test
    fun `a stop before the loop is kept`() {
        val loop = SessionLoop(ShellScheduler())
        loop.stop()
        loop.run(work = { error("not reached") })
    }
}

class LinuxEnvSinkTest {
    @Test
    fun `what was written is read back, though the JVM's own copy is old`() {
        val process = HashMap<String, String?>(mapOf("N64_OLD" to "start"))
        val sink = LinuxEnvSink(write = { k, v -> process[k] = v }, atStart = { if (it == "N64_OLD") "start" else null })
        assertEquals("start", sink.get("N64_OLD"))
        sink.set("N64_RUNAHEAD", "1")
        sink.unset("N64_OLD")
        assertEquals("1", sink.get("N64_RUNAHEAD"))
        assertNull(sink.get("N64_OLD"))
        assertEquals("1", process["N64_RUNAHEAD"])
        assertNull(process["N64_OLD"])
    }
}

class GameModeLaunchTest {
    @Test
    fun `next json carries a whole launch, as a trusted one`() {
        val launch = GameLaunch(rom = "/roms/a.z64", title = "A", md5 = "abc", loadState = "slot:2", trusted = true)
        val next = RunContract.Next(RunContract.MODE_GAME, extras = GameMode.extrasOf(launch))
        assertEquals(launch, GameMode.launchOf(next))
    }

    @Test
    fun `game mode with nothing named starts nothing`() {
        assertNull(GameMode.launchOf(RunContract.Next(RunContract.MODE_GAME)))
    }
}
