package com.joeysretro.joey64.platform

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.joeysretro.joey64.AndroidShell
import com.joeysretro.joey64.BuildConfig
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.LogFiles
import com.joeysretro.joey64.MainActivity
import com.joeysretro.joey64.RawRes
import com.joeysretro.joey64.achievements.RaProxyStatus
import com.joeysretro.joey64.launcher.data.LibraryDb
import com.joeysretro.joey64.launcher.data.get
import com.joeysretro.joey64.launcher.ports.NetworkState
import com.joeysretro.joey64.launcher.text.ContextWords
import com.joeysretro.joey64.launcher.update.Releases
import com.joeysretro.joey64.reports.CrashEvidence
import com.joeysretro.joey64.reports.DeviceModes
import com.joeysretro.joey64.reports.ReportSender
import com.joeysretro.joey64.reports.Tombstone
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.Inet4Address

/**
 * Item 12: Android's online actuals. The feature code is shared
 * (jvmCommonMain); this file holds only the Android calls behind the
 * seams, with the behaviour the Android objects had before the move:
 * the same lock names, the same exit-history reading, the same
 * MediaPlayer unlock sound, the same APK updater target.
 */

private val envCache = java.util.WeakHashMap<Context, OnlineEnv>()

/** The process [OnlineEnv] for Android, built once and installed for the no-argument call sites. */
fun androidOnlineEnv(context: Context): OnlineEnv {
    val app = context.applicationContext
    synchronized(envCache) { envCache[app]?.let { return it } }
    AndroidShell.install(app)
    val parts = Platform.parts ?: error("platform not installed")
    val env = OnlineEnv(
        parts = parts,
        kv = { name -> app.kv(name) },
        network = AndroidNetworkState(app),
        sound = AndroidSoundPlayer(app),
        netLocks = AndroidNetLocks(app),
        exitHistory = AndroidExitHistory(app),
        update = AndroidUpdateTarget(app),
        libraryDb = { LibraryDb.get(app) },
        devSwitch = { name -> BuildConfig.DEBUG && File(app.filesDir, "dev_$name").exists() },
        proxy = object : ProxyHooks {
            override fun query(): String? = RaProxyStatus.query(app)
            override fun observe(onChange: () -> Unit) = RaProxyStatus.observe(app, onChange)
        },
        words = { ContextWords(app) },
        openPicked = { ref ->
            try { app.contentResolver.openInputStream(android.net.Uri.parse(ref)) } catch (e: Exception) { null }
        },
        installedAt = {
            try { app.packageManager.getPackageInfo(app.packageName, 0).firstInstallTime }
            catch (e: Exception) { System.currentTimeMillis() }
        },
        runningPids = {
            try {
                app.getSystemService(ActivityManager::class.java)
                    ?.runningAppProcesses.orEmpty().map { it.pid }.toSet()
            } catch (e: Exception) { emptySet() }
        },
        sessionName = { try { LogFiles.session } catch (e: Exception) { "" } },
        coreFeatures = { com.joeysretro.joey64.CoreFeatures.ALL },
        setEnv = { name, value ->
            try {
                if (value == null) android.system.Os.unsetenv(name) else android.system.Os.setenv(name, value, true)
            } catch (e: Exception) { JLog.w("Joey64Online", "setenv $name: $e") }
        },
        gameRunning = { MainActivity.gameRunning },
        scrubRoots = {
            listOfNotNull(
                app.filesDir.absolutePath,
                app.getExternalFilesDir(null)?.absolutePath,
            )
        },
    )
    Online.install(env)
    synchronized(envCache) { envCache[app] = env }
    return env
}

/** ConnectivityManager: internet capability, default-network callback, the default route's gateway. */
class AndroidNetworkState(private val app: Context) : NetworkState {
    override fun hasInternet(): Boolean = try {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (e: Exception) { true }

    override fun onAvailable(listener: () -> Unit) {
        app.getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(n: Network) = listener()
            })
    }

    override fun gateway(): String? = try {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val lp = cm?.getLinkProperties(cm.activeNetwork)
        lp?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
            ?.gateway?.hostAddress
    } catch (e: Exception) { null }
}

/** The device block reports/netplay/RA read (section 5): Build fields, main screen, speed modes. */
fun androidDeviceDetails(context: Context): DeviceDetails {
    val app = context.applicationContext
    val screen = mainScreen(app)
    return DeviceDetails(
        maker = Build.MANUFACTURER,
        model = Build.MODEL,
        soc = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else null,
        board = Build.BOARD,
        hardware = Build.HARDWARE,
        os = "Android ${Build.VERSION.RELEASE}",
        androidSdk = Build.VERSION.SDK_INT,
        deviceName = try { Settings.Global.getString(app.contentResolver, "device_name") } catch (e: Exception) { null },
        speedModes = androidSpeedModes(app),
        screenW = screen?.first, screenH = screen?.second, dpi = screen?.third,
        processName = app.packageName,
    )
}

/** The main screen as layouts see it: size in pixels, long side first, and density in dpi. */
@Suppress("DEPRECATION")
private fun mainScreen(app: Context): Triple<Int, Int, Int>? = try {
    val dm = app.getSystemService(android.hardware.display.DisplayManager::class.java)
    val display = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY)
    val m = android.util.DisplayMetrics().also { display.getRealMetrics(it) }
    Triple(maxOf(m.widthPixels, m.heightPixels), minOf(m.widthPixels, m.heightPixels), m.densityDpi)
} catch (e: RuntimeException) { null }

/**
 * The device's own speed modes (DeviceModes before the move): makers keep
 * them in Settings.System under their own names; read only, never written.
 */
fun androidSpeedModes(context: Context): Map<String, String> {
    val found = sortedMapOf<String, String>()
    try {
        context.contentResolver.query(Settings.System.CONTENT_URI, arrayOf("name", "value"), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val n = c.getString(0) ?: continue
                if (DeviceModes.keep(n)) found[n] = (c.getString(1) ?: "").take(32)
            }
        }
    } catch (e: Exception) { }
    val out = LinkedHashMap<String, String>()
    for ((k, v) in found) { if (out.size >= DeviceModes.MAX) break; out[k.take(40)] = v }
    try {
        val pm = context.getSystemService(PowerManager::class.java)
        if (pm != null) out["power_saver"] = if (pm.isPowerSaveMode) "on" else "off"
    } catch (e: Exception) { }
    return out
}

/** Unlock sounds through MediaPlayer, as UnlockSound did before the move. */
class AndroidSoundPlayer(private val app: Context) : SoundPlayer {
    private val lock = Any()
    private var player: MediaPlayer? = null

    override fun play(file: File?, bundled: String?, gain: Float) {
        val res = when (bundled) {
            "unlock_chime" -> RawRes.unlock_chime
            "unlock_ping" -> RawRes.unlock_ping
            "unlock_coin" -> RawRes.unlock_coin
            else -> 0
        }
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            if (res != 0) app.resources.openRawResourceFd(res).use {
                mp.setDataSource(it.fileDescriptor, it.startOffset, it.length)
            } else {
                if (file == null || !file.isFile) { mp.release(); return }
                mp.setDataSource(file.path)
            }
            mp.setVolume(gain, gain)
            mp.setOnCompletionListener { done -> synchronized(lock) { if (player === done) player = null }; done.release() }
            mp.prepare()
            synchronized(lock) { player?.release(); player = mp }
            mp.start()
        } catch (e: Exception) {
            JLog.e("UnlockSound", "can't play ${bundled ?: file}: $e")
        }
    }

    override fun stop() = synchronized(lock) { player?.release(); player = null }

    override fun canPlay(file: File): Boolean = try {
        MediaPlayer().run { try { setDataSource(file.path); prepare(); duration } finally { release() } }
        true
    } catch (e: Exception) { false }
}

/** Netplay's Wi-Fi locks, names and reference counting as PlayTogether had them. */
class AndroidNetLocks(private val app: Context) : NetLocks {
    private var multicast: WifiManager.MulticastLock? = null
    private var lowLatency: WifiManager.WifiLock? = null

    @Synchronized
    override fun multicast(on: Boolean) {
        try {
            if (on) {
                if (multicast == null) {
                    val wifi = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                    // Some Wi-Fi drivers drop broadcasts to apps without it.
                    multicast = wifi?.createMulticastLock("joey64-rooms")?.apply { setReferenceCounted(false) }
                }
                multicast?.takeIf { !it.isHeld }?.acquire()
            } else {
                multicast?.takeIf { it.isHeld }?.release()
            }
        } catch (e: Exception) { JLog.w("PlayTogether", "multicast lock: $e") }
    }

    @Synchronized
    override fun lowLatency(on: Boolean) {
        // Held while rooms are looked for or a room is open, so the pings show what the game will get.
        try {
            if (on && lowLatency == null) {
                val wm = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
                lowLatency = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "joey64:netplay-lobby")
                    .apply { setReferenceCounted(false) }
            }
            val l = lowLatency ?: return
            if (on && !l.isHeld) { l.acquire(); JLog.i("PlayTogether", "low-latency Wi-Fi lock on (held ${l.isHeld})") }
            else if (!on && l.isHeld) { l.release(); JLog.i("PlayTogether", "low-latency Wi-Fi lock off") }
        } catch (e: Exception) { JLog.w("PlayTogether", "low-latency Wi-Fi lock: $e") }
    }
}

/** Android's exit history (ApplicationExitInfo + tombstones), as ReportSender read it before the move. */
class AndroidExitHistory(private val app: Context) : ExitHistory {
    override fun exits(
        once: Boolean,
        seenFresh: (pid: Int, at: Long, kind: String?) -> Boolean,
        stacks: List<Pair<File, JSONObject>>,
        receipts: List<Pair<File, JSONObject>>,
        used: MutableSet<File>,
        now: Long,
        clean: (String) -> String,
    ): List<ExitRecord> = ReportSender.fromApi30(Build.VERSION.SDK_INT) {
        if (Build.VERSION.SDK_INT >= 30) historyExits(once, seenFresh, stacks, receipts, used, now, clean)
        else emptyList()
    }

    @androidx.annotation.RequiresApi(30)
    private fun historyExits(
        once: Boolean,
        seenFresh: (Int, Long, String?) -> Boolean,
        stacks: List<Pair<File, JSONObject>>,
        receipts: List<Pair<File, JSONObject>>,
        used: MutableSet<File>,
        now: Long,
        clean: (String) -> String,
    ): List<ExitRecord> {
        val history = try {
            app.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 64)
        } catch (_: Exception) { emptyList() }
        return history.filter { it.processName == app.packageName }.map { x ->
            val kind = when (x.reason) {
                ApplicationExitInfo.REASON_CRASH -> "java"
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "native"
                ApplicationExitInfo.REASON_ANR -> "anr"
                else -> null
            }
            val frames = JSONArray()
            val stack = if (kind != "java") null else stacks.singleOrNull { (_, o) ->
                o.optString("process", app.packageName) == x.processName && CrashEvidence.near(o, x.pid, x.timestamp) &&
                    history.count { it.reason == x.reason && it.processName == x.processName &&
                        CrashEvidence.near(o, it.pid, it.timestamp) } == 1
            }
            stack?.let { used += it.first }
            val detail = if (!once && seenFresh(x.pid, x.timestamp, kind) && x.timestamp <= now)
                summary(x, stack?.second?.optString("stack"), frames, clean) else ""
            val alreadyCaptured = kind == "java" && stack == null && receipts.any { CrashEvidence.near(it.second, x.pid, x.timestamp) }
            ExitRecord(x.pid, x.processName, x.timestamp, ReportSender.endedOf(x.reason), ReportSender.category(x.reason),
                if (alreadyCaptured) null else kind, x.status, detail, frames, stack?.first, stack?.second?.optString("logName"))
        }
    }

    @androidx.annotation.RequiresApi(30)
    private fun summary(x: ApplicationExitInfo, stack: String?, frames: JSONArray, clean: (String) -> String): String {
        val head = when (x.reason) {
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash, signal ${x.status}"
            ApplicationExitInfo.REASON_ANR -> "not responding (ANR)"
            else -> "crash (Java)"
        }
        val detail = when (x.reason) {
            ApplicationExitInfo.REASON_ANR -> try {
                x.traceInputStream?.use { input ->
                    CrashEvidence.anrStack(input.readNBytesCompat(128 * 1024).toString(Charsets.UTF_8), x.pid, x.processName)
                }
            } catch (_: Exception) { null }
            // A Java crash has no trace in the exit record: LogFiles kept the stack when it happened.
            ApplicationExitInfo.REASON_CRASH -> stack?.let { CrashEvidence.javaStack(it) }
            // A native crash's tombstone (Android 12+): the signal and the crashing thread's backtrace.
            ApplicationExitInfo.REASON_CRASH_NATIVE -> try {
                x.traceInputStream?.use { s -> s.readNBytesCompat(8 shl 20) }?.let { Tombstone.summary(it, frames) }
            } catch (e: Exception) { null }
            else -> null
        }
        // A native crash's tombstone starts with the signal itself: "native crash" is enough above it.
        val top = if (x.reason == ApplicationExitInfo.REASON_CRASH_NATIVE && detail != null) "native crash" else head
        return clean(top + (detail?.let { "\n" + it } ?: ""))
    }

    /** At most [max] bytes of the stream (InputStream.readNBytes is Android 13+). */
    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (out.size() < max) {
            val n = read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}

/** The APK updater target: upstream feed, APK asset, package check on download. */
class AndroidUpdateTarget(private val app: Context) : UpdateTarget {
    override val installed: String
        get() = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: "0"
    override val installedCode: Long
        @Suppress("DEPRECATION")
        get() = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode }.getOrDefault(0L)
    override val feed: String
        get() = Platform.parts?.buildInfo?.updateFeed
            ?: "https://api.github.com/repos/JoeysRetroHandhelds/joey64"
    override val assetPattern: Regex = Releases.APK_ASSET
    override val canInstall: Boolean = true
    override fun verifyDownload(file: File): Boolean =
        app.packageManager.getPackageArchiveInfo(file.path, 0)?.packageName == app.packageName
}
