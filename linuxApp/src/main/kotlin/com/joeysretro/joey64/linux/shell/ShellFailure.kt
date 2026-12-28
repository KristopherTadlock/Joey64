package com.joeysretro.joey64.linux.shell

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.linux.LinuxOnline
import com.joeysretro.joey64.linux.cli.ExitCode
import com.joeysretro.joey64.reports.ReportSender
import kotlin.concurrent.thread

/**
 * What nobody caught. On the shell thread it ends the program, as an uncaught exception ends an Android app: a page that
 * threw leaves a picture no key changes, and a coroutine that threw left whatever it was doing half done (RG ARC-D,
 * 2026-12-28: the library stood still for a minute and lived on). The loop asks [happened] each turn, so the window
 * closes and the settings are written on the way out with [ExitCode.CRASH]; the supervisor starts the library again.
 * Should that way out hang too, the process is stopped after [leaveMs].
 *
 * Other threads: the report, and no more. Nothing on the screen waits for them.
 */
class ShellFailure(
    private val report: (Thread, Throwable) -> Unit = { t, e -> keep(t, e) },
    private val halt: (Int) -> Unit = { Runtime.getRuntime().halt(it) },
) {
    @Volatile var thrown: Throwable? = null
        private set
    val happened: Boolean get() = thrown != null

    /** Wakes the loop, which may be asleep when another thread's part of a page fails. */
    @Volatile var wake: () -> Unit = {}

    /** How long the way out may take: a game is saved on it. */
    @Volatile var leaveMs = LEAVE_MS

    /** The calling thread is the shell thread. */
    fun install() {
        val shell = Thread.currentThread()
        Thread.setDefaultUncaughtExceptionHandler { t, e -> if (t === shell) failed(e) else report(t, e) }
    }

    /** Any thread: the program can't go on. The first one counts; what follows from it is only noise. */
    fun failed(e: Throwable) {
        synchronized(this) {
            if (thrown != null) return
            thrown = e
        }
        val ms = leaveMs
        thread(isDaemon = true, name = "j64-leave") {
            Thread.sleep(ms)
            System.err.println("joey64: the way out after a crash hangs; stopped")
            halt(ExitCode.CRASH)
        }
        report(Thread.currentThread(), e)
        runCatching { wake() }
    }

    companion object {
        const val LEAVE_MS = 5_000L
        const val GAME_LEAVE_MS = 30_000L

        /** The stack in the log, and with Send reports on kept for the next report, as LogFiles does on Android. */
        fun keep(t: Thread, e: Throwable) {
            val stack = e.stackTraceToString()
            JLog.e("Joey64Log", "uncaught exception on thread ${t.name}:\n$stack")
            runCatching { ReportSender.keepJavaCrash(LinuxOnline.env(), "thread ${t.name}\n$stack") }
        }
    }
}
