package com.joeysretro.joey64.platform

import android.app.Application
import android.content.Context
import com.joeysretro.joey64.launcher.library.GameStarter
import com.joeysretro.joey64.launcher.host.NoGameStarter
import com.joeysretro.joey64.launcher.host.JoeyPlatform
import com.joeysretro.joey64.launcher.host.PartsJoeyPlatform
import com.joeysretro.joey64.launcher.host.UiTraits
import com.joeysretro.joey64.launcher.layout.Tv
import com.joeysretro.joey64.launcher.data.get
import com.joeysretro.joey64.launcher.text.ContextWords

/**
 * Item 6 section 4.5: the Android [JoeyPlatform], built from the existing
 * classes. Models that still need the Application (their move is item 7)
 * reach it through [application]; moved code reads the seam members.
 */
class AndroidJoeyPlatform(
    private val context: Context,
    games: GameStarter? = null,
) : PartsJoeyPlatform(
    parts = Platform.parts ?: error("AndroidShell.install not run"),
    words = ContextWords(context.applicationContext),
    kvFactory = { name -> context.applicationContext.kv(name) },
    games = games ?: com.joeysretro.joey64.launcher.library.AndroidGameStarter(context),
    traits = UiTraits(isTv = Tv.isTv(context), hasTouch = Tv.hasTouch(context)),
) {
    val application: Application = context.applicationContext as Application
    override val ports = androidLibraryPorts(context)
    override val libraryDb get() = com.joeysretro.joey64.launcher.data.LibraryDb.get(context)
    override val installedAt: Long
        get() = try { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime } catch (e: Exception) { 0L }

    // Read live, as Tv.isTv/hasTouch were read per composition before.
    override val traits: UiTraits
        get() = UiTraits(isTv = Tv.isTv(context), hasTouch = Tv.hasTouch(context))
}
