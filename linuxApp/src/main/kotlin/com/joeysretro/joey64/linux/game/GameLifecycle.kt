package com.joeysretro.joey64.linux.game

import java.util.concurrent.CompletableFuture
import java.util.concurrent.Future

/**
 * Suspend/resume and signal lifecycle (design 03 section 8). This machine
 * holds only the Linux triggers and their order; the work -- pause, save RAM,
 * recovery state, surface detach/attach, pad and audio re-enumeration -- is
 * the shared session's, through [Hooks] (item 9 implements it; item 13 adds
 * the power/lid signal sources).
 *
 * SIGTERM/SIGINT mirror Android background-then-kill: Pausing, Backgrounded
 * (recovery state and save RAM written, no quit save), then teardown and
 * exit 0 inside the supervisor's close grace (12 s).
 */
class GameLifecycle(
    private val hooks: Hooks,
    private val onTeardown: () -> Unit,
    private val log: (String) -> Unit = {},
) {
    enum class State { RUNNING, PAUSING, BACKGROUNDED, DETACHED, SUSPENDED, RESUMING }

    interface Hooks {
        /** Pause and write recovery state/save RAM; completes when safe to sleep/die. */
        fun hidden(): Future<*>

        /** Surface is back and shown; unpause unless a menu/hotkey pause holds. */
        fun shown()

        fun detachSurface()
        fun attachSurface()

        /** Whether a menu or hotkey pause should survive a resume. */
        fun pauseHeld(): Boolean = false
    }

    @Volatile
    var state: State = State.RUNNING
        private set

    private var wasPausedByMenu = false

    @Synchronized
    fun suspendNotice(deadlineMs: Long) {
        if (state != State.RUNNING && state != State.DETACHED) return
        log("lifecycle: suspend notice (deadline ${deadlineMs}ms)")
        state = State.PAUSING
        wasPausedByMenu = hooks.pauseHeld()
        awaitHidden()
        hooks.detachSurface()
        state = State.SUSPENDED
        log("lifecycle: suspended")
    }

    @Synchronized
    fun resumedNotice() = resume("resumed notice")

    /** The >2s CLOCK_BOOTTIME/MONOTONIC jump detector fires this (section 8). */
    @Synchronized
    fun resumeDetected() = resume("clock jump")

    private fun resume(why: String) {
        if (state != State.SUSPENDED && state != State.DETACHED &&
            state != State.BACKGROUNDED
        ) return
        log("lifecycle: resuming ($why), menu pause held=$wasPausedByMenu")
        state = State.RESUMING
        hooks.attachSurface()
        hooks.shown()
        state = State.RUNNING
    }

    /** DRM master lost without a suspend (VT switch): detach, poll for return. */
    @Synchronized
    fun masterLost() {
        if (state != State.RUNNING) return
        log("lifecycle: DRM master lost")
        state = State.DETACHED
        hooks.detachSurface()
    }

    /** Polled at 4 Hz while [State.DETACHED]; true when master is back. */
    @Synchronized
    fun masterReturned(isMaster: Boolean): Boolean {
        if (state != State.DETACHED || !isMaster) return false
        resume("DRM master returned")
        return true
    }

    /** SIGTERM/SIGINT: background, then teardown. No quit save (section 8). */
    @Synchronized
    fun terminate(signal: String) {
        if (state == State.BACKGROUNDED) return
        log("lifecycle: $signal, backgrounding")
        state = State.PAUSING
        awaitHidden()
        state = State.BACKGROUNDED
        onTeardown()
    }

    private fun awaitHidden() {
        try {
            hooks.hidden().get()
        } catch (t: Throwable) {
            // A failed save must not wedge suspend or the supervisor's grace.
            log("lifecycle: hidden() failed: ${t.message}")
        }
    }

    companion object {
        const val MASTER_POLL_HZ = 4
        const val RESUME_JUMP_NS = 2_000_000_000L

        /** True when boottime ran ahead of monotonic by more than the jump. */
        fun resumeJumped(bootDeltaNs: Long, monoDeltaNs: Long): Boolean =
            bootDeltaNs - monoDeltaNs > RESUME_JUMP_NS
    }
}

/** No-op hooks until item 9's session; records nothing, saves nothing. */
object NoOpLifecycleHooks : GameLifecycle.Hooks {
    override fun hidden(): Future<*> = CompletableFuture.completedFuture(Unit)
    override fun shown() {}
    override fun detachSurface() {}
    override fun attachSurface() {}
}
