package com.joeysretro.joey64

import android.content.Context
import com.joeysretro.joey64.platform.androidOnlineEnv

/** Android's entry points over the shared [GpuSwitches] fetch (item 12). */
object GpuSwitchesAndroid {
    fun cached(ctx: Context): Map<String, Map<String, String>> = GpuSwitches.cached(ctx.filesDir)

    /** Looks at the file again when the kept one is 15 minutes old (or missing). Network: call off the main thread. */
    fun refresh(ctx: Context) = GpuSwitches.refresh(androidOnlineEnv(ctx))
}
