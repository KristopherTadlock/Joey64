package com.joeysretro.joey64.linux.game

import com.joeysretro.joey64.linux.shell.ShellScheduler

/**
 * The session thread's loop while a game runs: posted jobs, timers and
 * [work] (the input queue), and nothing else. The game draws, sounds and
 * paces on the host's own threads, so this one sleeps until something asks.
 *
 * It doesn't wait inside SDL: with the kmsdrm driver SDL_WaitEventTimeout
 * polls once a millisecond, which on a Cortex-A55 is a steady cost beside
 * the game. SDL's few events a game cares for are taken by [pump] instead,
 * every [pumpMs]. The wait allocates nothing.
 */
class SessionLoop(
    private val scheduler: ShellScheduler,
    private val pumpMs: Long = PUMP_MS,
    /** What is drawn over the game wants a turn in this many ms; null: nothing does. */
    private val drawInMs: () -> Long? = { null },
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val lock = Object()
    private val posted = ArrayDeque<() -> Unit>()
    private var woken = false
    private var stopped = false

    /** Any thread: runs [job] on the session thread, in the order posted. */
    fun post(job: () -> Unit) = synchronized(lock) { posted += job; woken = true; lock.notifyAll() }

    /** Any thread: there is work waiting. */
    fun wake() = synchronized(lock) { woken = true; lock.notifyAll() }

    /** Any thread: [run] returns after the turn it is in. */
    fun stop() = synchronized(lock) { stopped = true; lock.notifyAll() }

    /** One turn without waiting: jobs, work, timers. */
    fun turn(work: () -> Unit) {
        while (true) (synchronized(lock) { posted.removeFirstOrNull() } ?: break)()
        work()
        scheduler.runDue()
    }

    /** Turns until [stop], or until [until] says so. */
    fun run(pump: () -> Unit = {}, work: () -> Unit = {}, until: () -> Boolean = { false }) {
        var pumpAt = clockMs()
        while (true) {
            synchronized(lock) { woken = false; if (stopped) return }
            turn(work)
            if (until()) return
            val now = clockMs()
            if (now >= pumpAt) { pump(); pumpAt = now + pumpMs }
            val timer = scheduler.nextDueInMs() ?: Long.MAX_VALUE
            val wait = minOf(timer, pumpAt - clockMs(), drawInMs() ?: Long.MAX_VALUE)
            if (wait > 0) synchronized(lock) { if (!woken && !stopped) lock.wait(wait) }
        }
    }

    companion object {
        /** An unplugged audio device or a closed window is seen within this. */
        const val PUMP_MS = 500L
    }
}
