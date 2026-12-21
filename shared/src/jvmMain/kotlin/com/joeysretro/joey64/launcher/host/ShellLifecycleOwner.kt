package com.joeysretro.joey64.launcher.host

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry

/**
 * Item 6 section 4.2: the shell-driven lifecycle owner on Linux, provided
 * as LocalLifecycleOwner by ScreenHost. The shell drives it:
 * launcher start ON_CREATE, first frame ON_START/ON_RESUME, suspend
 * ON_PAUSE/ON_STOP, resume ON_START/ON_RESUME, game hand-off
 * ON_PAUSE/ON_STOP (saved state written) then ON_DESTROY, quit the same
 * without the saved state.
 */
class ShellLifecycleOwner : LifecycleOwner {
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    // Each step is state-guarded: a double suspend or a resume without
    // one is a no-op, not an illegal transition.
    fun create() { if (registry.currentState == Lifecycle.State.INITIALIZED) registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE) }
    fun start() { if (registry.currentState == Lifecycle.State.CREATED) registry.handleLifecycleEvent(Lifecycle.Event.ON_START) }
    fun resume() { if (registry.currentState == Lifecycle.State.STARTED) registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME) }
    fun pause() { if (registry.currentState == Lifecycle.State.RESUMED) registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE) }
    fun stop() { if (registry.currentState == Lifecycle.State.STARTED) registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP) }
    fun destroy() { if (registry.currentState != Lifecycle.State.DESTROYED) registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY) }

    /** First frame presented. */
    fun presented() { start(); resume() }
    /** Suspend begins (item 13). */
    fun suspend() { pause(); stop() }
    /** Resume from suspend (item 13). */
    fun resumed() { start(); resume() }
    /** Game hand-off / quit: pause, stop, destroy (saved state is the caller's, between stop and destroy). */
    fun finish(beforeDestroy: () -> Unit = {}) {
        if (registry.currentState.isAtLeast(Lifecycle.State.RESUMED)) pause()
        if (registry.currentState.isAtLeast(Lifecycle.State.STARTED)) stop()
        beforeDestroy()
        destroy()
    }
}
