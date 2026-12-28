package com.joeysretro.joey64.linux.shell

import com.joeysretro.joey64.linux.cli.ExitCode
import com.joeysretro.joey64.linux.run.RunContract
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProcessEndTest {
    private val asked = ProcessEnd.asked
    @AfterTest fun restore() { ProcessEnd.asked = asked }

    @Test fun `a release's own archives - no end writes one`() {
        for (archive in listOf("", null)) for (code in listOf(0, 10, 11, 12, 13, ExitCode.CRASH)) for (byASignal in listOf(true, false))
            assertFalse(ProcessEnd.writesArchive(archive, code, byASignal), "$archive $code $byASignal")
    }

    @Test fun `without one, an end by itself writes it and an end somebody waits for doesn't`() {
        assertTrue(ProcessEnd.writesArchive("first", RunContract.EXIT_LEAVE, asked = false))
        assertTrue(ProcessEnd.writesArchive("first", RunContract.EXIT_START_GAME, asked = false))
        assertFalse(ProcessEnd.writesArchive("first", RunContract.EXIT_LEAVE, asked = true))
    }

    @Test fun `the run that makes the release's archive writes it however it ends, but for a crash`() {
        assertTrue(ProcessEnd.writesArchive("make", RunContract.EXIT_LEAVE, asked = true))
        assertTrue(ProcessEnd.writesArchive("make", RunContract.EXIT_LEAVE, asked = false))
        for (archive in listOf("make", "first")) assertFalse(ProcessEnd.writesArchive(archive, ExitCode.CRASH, asked = false))
    }

    @Test fun `a game that didn't start and a window that didn't open write none`() {
        for (archive in listOf("make", "first")) for (code in listOf(ExitCode.INTERNAL_NOT_STARTED, ExitCode.INTERNAL_NO_DISPLAY))
            assertFalse(ProcessEnd.writesArchive(archive, code, asked = false), "$archive $code")
    }

    private val did = Collections.synchronizedList(mutableListOf<String>())
    private fun signal(leaveMs: Long, flush: () -> Unit = {}) =
        CloseSignal(flush = { did += "flush"; flush() }, end = { did += "end $it" }, leaveMs = leaveMs)

    @Test fun `a signal before the window's loop runs writes the settings and ends at once`() {
        signal(leaveMs = 60_000).came()
        assertEquals(listOf("flush", "end 0"), did)
        assertTrue(ProcessEnd.asked)
    }

    @Test fun `a signal ends the loop, which has its time to close the window`() {
        val left = CountDownLatch(1)
        val signal = signal(leaveMs = 60_000).also { it.leave = { did += "leave"; left.countDown() } }
        val t = thread(isDaemon = true) { signal.came() }
        assertTrue(left.await(10, TimeUnit.SECONDS))
        t.join(200)
        assertEquals(listOf("leave"), did)
        t.interrupt()
    }

    @Test fun `a loop that doesn't answer is not waited for`() {
        signal(leaveMs = 50).also { it.leave = { did += "leave" } }.came()
        assertEquals(listOf("leave", "flush", "end 0"), did)
    }

    @Test fun `what breaks on the way doesn't keep the process`() {
        signal(leaveMs = 0, flush = { error("a full disk") }).also { it.leave = { error("no window") } }.came()
        assertEquals(listOf("flush", "end 0"), did)
    }
}
