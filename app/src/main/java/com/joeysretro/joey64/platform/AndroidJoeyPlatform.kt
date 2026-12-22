package com.joeysretro.joey64.platform

import android.app.Application
import android.content.Context
import com.joeysretro.joey64.launcher.library.GameStarter
import com.joeysretro.joey64.launcher.host.NoGameStarter
import com.joeysretro.joey64.launcher.host.JoeyPlatform
import com.joeysretro.joey64.launcher.host.PartsJoeyPlatform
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
    connectedPads = androidConnectedPads(context),
) {
    val application: Application = context.applicationContext as Application
    override val ports = androidLibraryPorts(context)
    override val libraryDb get() = com.joeysretro.joey64.launcher.data.LibraryDb.get(context)
    override val installedAt: Long
        get() = try { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime } catch (e: Exception) { 0L }

    // Read live, as Tv.isTv/hasTouch were read per composition before: the
    // one flow's value is refreshed from today's four inputs on each read.
    private val ownCaps = kotlinx.coroutines.flow.MutableStateFlow(androidPlatformCaps(context))
    override val capsFlow: kotlinx.coroutines.flow.StateFlow<PlatformCaps>
        get() { ownCaps.value = androidPlatformCaps(context); return ownCaps }
    override val language = AndroidLanguage(context)
    override val system = androidSystemServices(context)
    override val licences get() = OSS_ENTRIES
    override val padRules: com.joeysretro.joey64.controls.PadRules by lazy {
        com.joeysretro.joey64.controls.PadRules(
            { connectedPads.devices.value },
            com.joeysretro.joey64.platform.LayoutToggle { key, xbox ->
                com.joeysretro.joey64.Controllers.layoutToggle().isXbox(key, xbox) })
    }
    override fun toast(text: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    override fun rumbleStrength(pad: com.joeysretro.joey64.controls.PadInfo?): Boolean {
        // The pad's own motor when it has one, else this device's (the Controls row's old rule).
        val padVibrator = pad?.id?.let { android.view.InputDevice.getDevice(it)?.vibrator }?.takeIf { it.hasVibrator() }
        val sys = if (android.os.Build.VERSION.SDK_INT >= 31)
            (context.getSystemService(android.content.Context.VIBRATOR_MANAGER_SERVICE) as android.os.VibratorManager).defaultVibrator
            else @Suppress("DEPRECATION") context.getSystemService(android.content.Context.VIBRATOR_SERVICE) as android.os.Vibrator
        val v = padVibrator ?: sys.takeIf { it.hasVibrator() } ?: return true
        return v.hasAmplitudeControl()
    }
}

/** One connected-pads feed per application, however many platform instances ask. */
private val connectedPadsCache = java.util.WeakHashMap<Context, com.joeysretro.joey64.controls.ConnectedPads>()
fun androidConnectedPads(context: Context): com.joeysretro.joey64.controls.ConnectedPads {
    val app = context.applicationContext
    return synchronized(connectedPadsCache) {
        connectedPadsCache.getOrPut(app) {
            com.joeysretro.joey64.controls.AndroidConnectedPads(app).pads
        }
    }
}
