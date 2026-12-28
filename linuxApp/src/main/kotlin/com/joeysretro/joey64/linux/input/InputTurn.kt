package com.joeysretro.joey64.linux.input

import com.joeysretro.joey64.linux.shell.ShellScheduler
import java.util.Queue

/**
 * One turn of the library's input: what the reader queued first, then the key repeats that are due. The other way
 * round, a press and its release that both waited behind a frame longer than the repeat delay (400 ms) moved twice:
 * the repeat was due, and the release that ends it was still in the queue.
 */
class InputTurn(
    private val queue: Queue<InputAction>,
    private val scheduler: ShellScheduler,
    private val take: (InputAction) -> Unit,
) {
    fun run() {
        while (true) take(queue.poll() ?: break)
        scheduler.runDue()
    }
}
