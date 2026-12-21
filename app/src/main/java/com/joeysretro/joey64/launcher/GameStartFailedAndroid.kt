package com.joeysretro.joey64.launcher
import android.content.Intent
import com.joeysretro.joey64.launcher.library.gameStartOf
/** Android's GameStartFailed entry points: the game screen hands its Intent back (item 7). */
fun GameStartFailed.diskNeedsBios(intent: Intent, development: Boolean = false) =
    diskNeedsBios(gameStartOf(intent), development)
fun GameStartFailed.diskNeedsCart(intent: Intent) = diskNeedsCart(gameStartOf(intent))
fun GameStartFailed.romFailed(intent: Intent, why: GameStartFailed.Why) = romFailed(gameStartOf(intent), why)
fun GameStartFailed.netEnded(intent: Intent, code: Int) = netEnded(gameStartOf(intent), code)
