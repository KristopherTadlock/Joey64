package com.joeysretro.joey64.linux.shell

import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.MainCoroutineDispatcher
import kotlinx.coroutines.internal.MainDispatcherFactory
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext

/**
 * Dispatchers.Main for the shell (design section 4): a queue drained by the
 * shell thread, which owns SDL, the GL context and the Compose scene.
 * Dispatching from another thread wakes the shell's SDL wait; dispatching
 * on the shell thread just enqueues (the loop drains between events), so
 * [isDispatchNeeded] is false there and coroutines resume inline.
 *
 * kotlinx-coroutines-swing is excluded from :linuxApp so this factory is
 * the only Main provider; its loadPriority is the maximum so it also wins
 * if another provider ever appears on the classpath.
 */
class ShellMainDispatcher(
    @Volatile var shellThread: Thread,
    private val wake: () -> Unit,
) : MainCoroutineDispatcher() {
    private val queue = ConcurrentLinkedQueue<Runnable>()

    @Volatile
    var wakeCount = 0
        private set

    override val immediate: MainCoroutineDispatcher get() = this

    override fun isDispatchNeeded(context: CoroutineContext): Boolean =
        Thread.currentThread() !== shellThread

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        val wasEmpty = queue.isEmpty()
        queue.add(block)
        // One wake per batch: if the queue was non-empty the loop is either
        // awake already or a wake is already in flight.
        if (wasEmpty && Thread.currentThread() !== shellThread) {
            wakeCount++
            wake()
        }
    }

    /** Run every queued task. Shell thread only. Returns how many ran. */
    fun drain(): Int {
        var ran = 0
        while (true) {
            val task = queue.poll() ?: break
            task.run()
            ran++
        }
        return ran
    }

    fun hasPending(): Boolean = queue.isNotEmpty()
}

/**
 * Registered in META-INF/services. The instance is created by coroutines'
 * ServiceLoader before main() runs, so it cannot capture the shell thread
 * or SDL yet: [install] binds them at shell start, and dispatches before
 * that (none are expected) queue until the first drain.
 */
@OptIn(InternalCoroutinesApi::class)
class ShellMainDispatcherFactory : MainDispatcherFactory {
    override val loadPriority: Int = Int.MAX_VALUE
    override fun createDispatcher(allFactories: List<MainDispatcherFactory>): MainCoroutineDispatcher = dispatcher

    companion object {
        @Volatile
        private var wakeFn: () -> Unit = {}

        val dispatcher: ShellMainDispatcher =
            ShellMainDispatcher(Thread.currentThread()) { wakeFn() }

        /** Bind the real shell thread and SDL wake. Call once, on the shell thread. */
        fun install(wake: () -> Unit) {
            dispatcher.shellThread = Thread.currentThread()
            wakeFn = wake
        }
    }
}
