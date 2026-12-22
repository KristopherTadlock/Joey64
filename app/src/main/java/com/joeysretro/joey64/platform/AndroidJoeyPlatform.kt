package com.joeysretro.joey64.platform

import android.app.Application
import android.content.Context
import com.joeysretro.joey64.launcher.host.GameStarter
import com.joeysretro.joey64.launcher.host.JoeyPlatform
import com.joeysretro.joey64.launcher.host.PartsJoeyPlatform
import com.joeysretro.joey64.launcher.host.UiTraits
import com.joeysretro.joey64.launcher.layout.Tv
import com.joeysretro.joey64.launcher.text.ContextWords

/**
 * Item 6 section 4.5: the Android [JoeyPlatform], built from the existing
 * classes. Models that still need the Application (their move is item 7)
 * reach it through [application]; moved code reads the seam members.
 */
class AndroidJoeyPlatform(
    private val context: Context,
    games: GameStarter = GameStarter { false },
) : PartsJoeyPlatform(
    parts = Platform.parts ?: error("AndroidShell.install not run"),
    words = ContextWords(context.applicationContext),
    kvFactory = { name -> context.applicationContext.kv(name) },
    games = games,
    traits = UiTraits(isTv = Tv.isTv(context), hasTouch = Tv.hasTouch(context)),
) {
    val application: Application = context.applicationContext as Application

    // Read live, as Tv.isTv/hasTouch were read per composition before.
    override val traits: UiTraits
        get() = UiTraits(isTv = Tv.isTv(context), hasTouch = Tv.hasTouch(context))
}
