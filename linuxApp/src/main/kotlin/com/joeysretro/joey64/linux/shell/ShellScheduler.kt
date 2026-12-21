package com.joeysretro.joey64.linux.shell

import com.joeysretro.joey64.platform.Scheduler
import java.util.PriorityQueue

/**
 * Deadline tasks for the shell thread (item 5): hotplug settle, key repeat
 * and L2/R2 hold repeat. The shell loop asks [nextDueInMs] to bound its
 * SDL wait and calls [runDue] whenever it wakes, so no extra thread or
 * timer is needed and every task runs on the shell thread.
 */
class ShellScheduler(
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) : Scheduler {
    private class Task(val dueMs: Long, val seq: Long, val run: () -> Unit) {
        var canceled = false
    }

    private val tasks = PriorityQueue<Task>(compareBy<Task> { it.dueMs }.thenBy { it.seq })
    private var seq = 0L

    override fun postDelayed(delayMs: Long, task: () -> Unit): Scheduler.Handle {
        val t = Task(clockMs() + delayMs.coerceAtLeast(0), seq++, task)
        tasks += t
        return Scheduler.Handle { t.canceled = true }
    }

    /** Milliseconds until the next live task is due, or null when none. */
    fun nextDueInMs(): Long? {
        prune()
        val next = tasks.peek() ?: return null
        return (next.dueMs - clockMs()).coerceAtLeast(0)
    }

    /** Run every task whose deadline has passed. Tasks may post more tasks. */
    fun runDue() {
        while (true) {
            prune()
            val next = tasks.peek() ?: return
            if (next.dueMs > clockMs()) return
            tasks.poll()
            if (!next.canceled) next.run()
        }
    }

    private fun prune() {
        while (tasks.peek()?.canceled == true) tasks.poll()
    }
}
