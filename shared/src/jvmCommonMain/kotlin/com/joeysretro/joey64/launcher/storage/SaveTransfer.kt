package com.joeysretro.joey64.launcher.storage

import com.joeysretro.joey64.launcher.host.JoeyPlatform
import com.joeysretro.joey64.states.GameStates
import com.joeysretro.joey64.states.QuitStage

/** IO thread only. Both imports and folder moves need the same settled view of saves. */
object SaveTransfer {
    fun awaitWrites() = GameStates.awaitWrites(null, GameStates.WRITE_WAIT_MS)

    fun prepare(platform: JoeyPlatform) = settle(
        ::awaitWrites,
        { platform.ports.pushAllSaves() },
        { GameStates.commitAllNow(platform) },
        { QuitStage.waiting(platform.dirs).isNotEmpty() },
    )

    fun settle(await: () -> Boolean, push: () -> Boolean, commit: () -> Unit, pending: () -> Boolean): Boolean {
        if (!await() || !push()) return false
        commit()
        // commitAllNow logs individual failures. Staged files must not disappear from the clash list.
        return !pending()
    }
}
