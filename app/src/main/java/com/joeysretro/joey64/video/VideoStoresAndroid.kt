package com.joeysretro.joey64.video

import android.content.Context
import com.joeysretro.joey64.platform.AndroidJoeyPlatform

/** Android's video stores over the shared platform-based ones (item 8). */
fun SlangStore(context: Context): SlangStore = SlangStore(AndroidJoeyPlatform(context))
fun RaOverlayStore(context: Context): RaOverlayStore = RaOverlayStore(AndroidJoeyPlatform(context))
fun TexPackStore(context: Context): TexPackStore = TexPackStore(AndroidJoeyPlatform(context))
fun TexPackStore(context: Context, selectedTree: () -> String?): TexPackStore =
    TexPackStore(AndroidJoeyPlatform(context), selectedTree)
fun UserDrivers.allowed(context: Context): Boolean = !com.joeysretro.joey64.BuildConfig.PLAY
fun UserDrivers.dir(context: Context): java.io.File = dir(AndroidJoeyPlatform(context))
fun UserDrivers.load(context: Context): List<UserDriver> = load(AndroidJoeyPlatform(context))
fun UserDrivers.byValue(context: Context, value: String?): UserDriver? = byValue(AndroidJoeyPlatform(context), value)
fun UserDrivers.vendor(context: Context): String? = vendor(AndroidJoeyPlatform(context))
