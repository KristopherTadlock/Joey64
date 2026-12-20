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
    override fun setText(text: String, label: String?) {
        val manager = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText(label, text))
    }
}

/** Needs an Activity context: no NEW_TASK flag, matching the call sites this replaced. */
class AndroidUrlOpener(private val context: Context) : UrlOpener {
    override fun open(url: String) {
        try {
            context.startActivity(
                android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        } catch (e: Exception) { /* no browser */ }
    }
}

/** Needs an Activity context, as AndroidUrlOpener does. */
class AndroidShareService(private val context: Context) : ShareService {
    override fun shareFile(file: java.io.File, mime: String, title: String) {
        // getUriForFile throws for a file outside the provider paths; the
        // hand-rolled share this replaces caught that too.
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".launch", file)
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType(mime)
                .putExtra(android.content.Intent.EXTRA_STREAM, uri)
                .putExtra(android.content.Intent.EXTRA_SUBJECT, title)
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(android.content.Intent.createChooser(send, null)
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }
    }
}
