package com.joeysretro.joey64.achievements

import android.content.Context
import com.joeysretro.joey64.platform.kv
import kotlinx.coroutines.flow.StateFlow

/** Android's RaSettings entry points over the shared kv-based ones (item 8). */
fun RaSettings.options(context: Context): StateFlow<RaOptions?> = options { context.kv(it) }
fun RaSettings.current(context: Context): RaOptions = current { context.kv(it) }
fun RaSettings.reload(context: Context) = reload { context.kv(it) }
fun RaSettings.update(context: Context, change: (RaOptions) -> RaOptions) = update({ context.kv(it) }, change)
fun RaSettings.newSignIn(context: Context) = newSignIn { context.kv(it) }
fun RaSettings.setHardcore(context: Context, on: Boolean) = setHardcore({ context.kv(it) }, on)
