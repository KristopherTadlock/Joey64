package com.joeysretro.joey64.launcher.library
import android.content.Context
/** Android's players table (item 7): bundled assets. */
fun LibraryViews.players(context: Context): Map<String, Int> =
    players(object : com.joeysretro.joey64.platform.BundledAssets {
        override fun open(name: String) = context.assets.open(name)
    })
