package com.joeysretro.joey64.platform

import android.app.Activity
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.view.WindowManager
import com.joeysretro.joey64.launcher.layout.Tv
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Item 13 section 3: Android's system-service actuals, each wrapping
 * today's code (the battery intent, StatsOverlay's readers,
 * ConnectivityManager, FLAG_KEEP_SCREEN_ON, the screen-off broadcast,
 * Tv.isTv, the night-mode configuration, RECORD_AUDIO). Behaviour on
 * Android is unchanged; the seams are what Linux implements beside them.
 */

class AndroidPowerInfo(private val context: Context) : PowerInfo {
    override fun battery(): Battery? {
        val i: Intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return null
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
        return Battery(
            percent = if (level >= 0 && scale > 0) level * 100 / scale else null,
            charging = plugged || status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL,
            tempC = if (temp != Int.MIN_VALUE) temp / 10.0 else null,
        )
    }
}

class AndroidThermalInfo(private val context: Context) : ThermalInfo {
    // AThermal's status through PowerManager; the host's governor reads the
    // same scale natively. No hottest-zone figure on Android: null, as the
    // battery temperature already covers the stats Heat line.
    override fun hottestC(): Double? = null
    override fun status(): Int = try {
        if (Build.VERSION.SDK_INT >= 29)
            context.getSystemService(PowerManager::class.java)?.currentThermalStatus ?: -1
        else -1
    } catch (e: Exception) {
        -1
    }
}

class AndroidStatsSources(private val context: Context) : StatsSources {
    private val proc = ProcStats(gpuPercentFiles = ProcStats.ANDROID_GPU_FILES)

    override fun read(wantLoad: Boolean, wantRam: Boolean): StatsReadings {
        // CPU is read every tick the caller asks, shown or not: the delta
        // needs the previous reading (StatsOverlay's rule).
        val cpu = proc.cpuBusy()
        val ram = if (wantRam) ram() else null
        return StatsReadings(
            cpuBusy = if (wantLoad) cpu else null,
            gpuBusy = if (wantLoad) proc.gpuBusy() else null,
            ramUsedGb = ram?.first,
            ramTotalGb = ram?.second,
        )
    }

    private fun ram(): Pair<Double, Double>? = try {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val gb = 1024.0 * 1024 * 1024
        (mi.totalMem - mi.availMem) / gb to mi.totalMem / gb
    } catch (e: Exception) {
        null
    }
}

class AndroidSystemNetworkState(private val context: Context) : SystemNetworkState {
    private val _online = MutableStateFlow(probeOnline())
    private val _wifi = MutableStateFlow(probeWifi())
    override val online: StateFlow<Boolean> = _online
    override val wifi: StateFlow<WifiState> = _wifi

    init {
        try {
            context.getSystemService(ConnectivityManager::class.java)
                ?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(n: Network) = refresh()
                    override fun onLost(n: Network) = refresh()
                    override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) = refresh()
                })
        } catch (e: Exception) {
            // No callback: the flows keep their first reading, as the
            // hasInternet fallback answers from the same probe.
        }
    }

    private fun refresh() {
        _online.value = probeOnline()
        _wifi.value = probeWifi()
    }

    private fun capabilities(): NetworkCapabilities? = try {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        cm?.getNetworkCapabilities(cm.activeNetwork)
    } catch (e: Exception) {
        null
    }

    private fun probeOnline(): Boolean =
        capabilities()?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true

    private fun probeWifi(): WifiState {
        val caps = capabilities() ?: return WifiState.None
        return if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) WifiState.Connected
        else WifiState.Disconnected
    }
}

/** FLAG_KEEP_SCREEN_ON on the activity's window, held until closed. */
class AndroidKeepAwake(private val context: Context) : KeepAwake {
    override fun hold(why: String): AutoCloseable {
        val activity = context as? Activity ?: return AutoCloseable {}
        activity.runOnUiThread {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        return AutoCloseable {
            activity.runOnUiThread {
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }
}

/** The screen-off/on broadcast the launcher already registers. */
class AndroidSystemEvents(context: Context) : SystemEvents {
    private val _events = MutableSharedFlow<SystemEvent>(extraBufferCapacity = 16)
    override val events: SharedFlow<SystemEvent> = _events

    init {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_SCREEN_OFF -> _events.tryEmit(SystemEvent.ScreenOff)
                    Intent.ACTION_SCREEN_ON -> _events.tryEmit(SystemEvent.ScreenOn)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        try {
            if (Build.VERSION.SDK_INT >= 33)
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else context.registerReceiver(receiver, filter)
        } catch (e: Exception) {
            // No events then; the activity callbacks still drive pause.
        }
    }
}

class AndroidDisplays(private val context: Context) : Displays {
    private val flow = MutableStateFlow(read())
    // One flow, refreshed on each access as Tv.isTv was read per composition.
    override val current: StateFlow<DisplayState>
        get() = flow.also { it.value = read() }

    private fun read(): DisplayState {
        val tv = Tv.isTv(context)
        return DisplayState(external = tv, connector = if (tv) "tv" else null,
            panelTurn = 0, canTurn = !tv)
    }
}

class AndroidSystemTheme(private val context: Context) : SystemTheme {
    override fun isDark(): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
}

/** RECORD_AUDIO: the check MainActivity makes, and its request. */
class AndroidMicAccess(private val context: Context) : MicAccess {
    override fun granted(): Boolean =
        context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    override fun request() {
        (context as? Activity)?.requestPermissions(
            arrayOf(android.Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
    }

    companion object {
        const val REQUEST_MIC = 6401 // MainActivity's voice request code
    }
}

private val systemCache = java.util.WeakHashMap<Context, SystemServices>()

/**
 * Keep-awake/mic need an activity, but the bundle is cached per process:
 * these delegate to the most recent activity that asked for the bundle,
 * so a bundle first built from the application context still works once
 * an activity exists (and never pins a dead activity: weak reference).
 */
private class ActivityBound(private val app: Context) : KeepAwake, MicAccess {
    @Volatile var activityRef: java.lang.ref.WeakReference<Activity>? = null
    private fun context(): Context = activityRef?.get() ?: app
    override fun hold(why: String): AutoCloseable = AndroidKeepAwake(context()).hold(why)
    override fun granted(): Boolean = AndroidMicAccess(context()).granted()
    override fun request() = AndroidMicAccess(context()).request()
}

private val activityBound = java.util.WeakHashMap<Context, ActivityBound>()

/** The process's Android [SystemServices] (callbacks registered once). */
fun androidSystemServices(context: Context): SystemServices {
    val app = context.applicationContext
    val bound = synchronized(activityBound) {
        activityBound.getOrPut(app) { ActivityBound(app) }
    }
    (context as? Activity)?.let { bound.activityRef = java.lang.ref.WeakReference(it) }
    synchronized(systemCache) { systemCache[app]?.let { return it } }
    val services = SystemServices(
        power = AndroidPowerInfo(app),
        thermal = AndroidThermalInfo(app),
        stats = AndroidStatsSources(app),
        network = AndroidSystemNetworkState(app),
        keepAwake = bound,
        events = AndroidSystemEvents(app),
        displays = AndroidDisplays(app),
        theme = AndroidSystemTheme(app),
        mic = bound,
    )
    synchronized(systemCache) { systemCache[app] = services }
    return services
}
