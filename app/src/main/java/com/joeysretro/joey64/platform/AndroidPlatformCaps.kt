package com.joeysretro.joey64.platform

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import com.joeysretro.joey64.BuildConfig
import com.joeysretro.joey64.launcher.layout.Tv
import com.joeysretro.joey64.launcher.ports.AppLanguageService
import com.joeysretro.joey64.launcher.text.AppLanguage

/**
 * Item 8 section 1: Android's caps actual. Only reads today's four inputs
 * (Tv.isTv, Tv.hasTouch, Tv.hasVibrator, BuildConfig.PLAY); the rules that
 * turn them into the record are shared ([androidCaps]), so Android shows
 * exactly the rows it showed before item 8.
 */
fun androidPlatformCaps(context: Context): PlatformCaps = androidCaps(
    tv = Tv.isTv(context),
    touch = Tv.hasTouch(context),
    motor = Tv.hasVibrator(context),
    play = BuildConfig.PLAY,
)

/** Item 8 section 5: Android's language actual, wrapping AppLanguage (LocaleManager). */
class AndroidLanguage(private val context: Context) : AppLanguageService {
    override fun choices(): List<String> = AppLanguage.choices()
    override fun chosen(): String = AppLanguage.chosen(context)
    override fun choose(tag: String) {
        var c: Context = context
        while (c !is Activity && c is ContextWrapper) c = c.baseContext
        val activity = c as? Activity
        if (activity != null) AppLanguage.choose(activity, tag) else AppLanguage.restore(context, tag)
    }
    override fun restore(tag: String) = AppLanguage.restore(context, tag)
    override fun name(tag: String): String = AppLanguage.name(tag)
}
