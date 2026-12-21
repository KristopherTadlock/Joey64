package com.joeysretro.joey64.game

import android.os.Handler
import android.os.Looper

/** Item 9's [Ticker] on Android's main thread, for the in-game UI model and touch fade. */
class HandlerTicker(private val handler: Handler = Handler(Looper.getMainLooper())) : Ticker {
    override fun after(delayMs: Long, run: () -> Unit): Ticker.Handle {
        val r = Runnable { run() }
        handler.postDelayed(r, delayMs.coerceAtLeast(0))
        return object : Ticker.Handle {
            override fun cancel() { handler.removeCallbacks(r) }
        }
    }
}
