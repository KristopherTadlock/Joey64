package com.joeysretro.joey64.linux.game

import java.util.concurrent.Future

/**
 * Suspend/resume and signal lifecycle (design 03 section 8). This machine
 * holds only the Linux triggers and their order; the work -- pause, save RAM,
 * recovery state -- is the shared session's, through [Hooks].
 *
 * A suspend only pauses the game: the window and its GL context live through
 * it, and letting the surface go would end the context with every texture of
 * the game. Only a lost DRM master takes the surface away.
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

        fun detachSurface() {}
        fun attachSurface() {}
    }

    @Volatile
    var state: State = State.RUNNING
        private set

    @Synchronized
    fun suspendNotice(why: String) {
        if (state != State.RUNNING && state != State.DETACHED) return
        log("lifecycle: suspend notice ($why)")
        surfaceGone = state == State.DETACHED
        state = State.PAUSING
        awaitHidden()
        state = State.SUSPENDED
        log("lifecycle: suspended")
    }

    private var surfaceGone = false

    @Synchronized
    fun resumedNotice() = resume("resumed notice")

    /** The >2s CLOCK_BOOTTIME/MONOTONIC jump detector fires this (section 8). */
    @Synchronized
    fun resumeDetected() = resume("clock jump")

    private fun resume(why: String) {
        if (state != State.SUSPENDED && state != State.DETACHED &&
            state != State.BACKGROUNDED
        ) return
        log("lifecycle: resuming ($why)")
        if (state == State.DETACHED || surfaceGone) hooks.attachSurface()
        surfaceGone = false
        state = State.RESUMING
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
            // It must not wedge suspend or the supervisor's grace; whether the
            // play ends clean is the session's end() to say (GameSession.end).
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
