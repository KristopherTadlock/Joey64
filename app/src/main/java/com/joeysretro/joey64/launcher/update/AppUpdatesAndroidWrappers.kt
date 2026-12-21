package com.joeysretro.joey64.launcher.update

import android.content.Context
import com.joeysretro.joey64.platform.androidOnlineEnv

/** Android's Context entry points over the shared env-based updater (item 12). */
fun AppUpdates.installedVersion(context: Context): String = installedVersion(androidOnlineEnv(context))
