package com.joeysretro.joey64.platform

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.joeysretro.joey64.BuildConfig
import java.io.InputStream

/** The Android actuals of the seams in :shared (docs/linux-port-design.md section 4.4). */

fun AppDirs.Companion.of(context: Context): AppDirs {
    val app = context.applicationContext
    return AppDirs(app.filesDir, app.cacheDir, app.getExternalFilesDir(null))
}

val BuildInfo.Companion.current: BuildInfo
    get() = BuildInfo(
        debug = BuildConfig.DEBUG,
        play = BuildConfig.PLAY,
        versionName = BuildConfig.VERSION_NAME,
        gitCommit = BuildConfig.GIT_COMMIT,
        gitDirty = BuildConfig.GIT_DIRTY,
        buildTime = BuildConfig.BUILD_TIME,
        translations = BuildConfig.TRANSLATIONS.split(",").filter { it.isNotEmpty() },
    )

class AndroidBundledAssets(context: Context) : BundledAssets {
    private val assets = context.applicationContext.assets
    override fun open(name: String): InputStream = assets.open(name)
}

class AndroidClipboard(context: Context) : Clipboard {
    private val app = context.applicationContext
    override fun setText(text: String) {
        val manager = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText(null, text))
    }
}
