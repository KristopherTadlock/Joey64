package com.joeysretro.joey64.platform

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Item 13 section 3: the system-service seams. Each has an Android actual
 * wrapping today's code (app/platform/AndroidSystemServices.kt) and a Linux
 * actual in :linuxApp. Where a device lacks a service the reading is null /
 * absent, never a made-up value (port design 7.7).
 *
 * The design's `NetworkState` is [SystemNetworkState] here: item 12 already
 * landed a `launcher.ports.NetworkState` consumer port, which these actuals
 * feed; two same-named interfaces in neighbouring packages invited the wrong
 * import at every call site.
 */

/** One battery reading; a field is null when the source does not say. */
data class Battery(val percent: Int?, val charging: Boolean?, val tempC: Double?) {
    /** The session log's battery line (LogFiles), built from the model on both platforms. */
    fun logLine(): String? {
        val pct = percent ?: return null
        val state = when (charging) {
            true -> "charging"
            false -> "on battery"
            null -> "charge state unknown"
        }
        val temp = tempC?.let { ", $it C" } ?: ""
        return "battery: $pct%, $state$temp"
    }
}

interface PowerInfo {
    /** The battery now, or null when the device has none. */
    fun battery(): Battery?
}

object NoPowerInfo : PowerInfo {
    override fun battery(): Battery? = null
}

interface ThermalInfo {
    /** The hottest zone in Celsius, null when unmeasured. */
    fun hottestC(): Double?

    /** AThermal's scale (thermal.h): 0 none .. 6 shutdown, -1 unknown. */
    fun status(): Int
}

object NoThermalInfo : ThermalInfo {
    override fun hottestC(): Double? = null
    override fun status(): Int = -1
}

/** One stats-overlay reading; null fields are left out of the rows. */
data class StatsReadings(
    val cpuBusy: Int? = null,
    val gpuBusy: Int? = null,
    val ramUsedGb: Double? = null,
    val ramTotalGb: Double? = null,
)

interface StatsSources {
    /**
     * Read the wanted figures. CPU busy is a delta against the previous
     * call, so callers that show Load must call every tick even while the
     * rows are hidden (StatsOverlay's rule).
     */
    fun read(wantLoad: Boolean, wantRam: Boolean): StatsReadings
}

object NoStatsSources : StatsSources {
    override fun read(wantLoad: Boolean, wantRam: Boolean) = StatsReadings()
}

enum class WifiState { None, Disconnected, Connected }

interface SystemNetworkState {
    val online: StateFlow<Boolean>
    val wifi: StateFlow<WifiState>
}

object NoSystemNetworkState : SystemNetworkState {
    override val online: StateFlow<Boolean> = MutableStateFlow(false)
    override val wifi: StateFlow<WifiState> = MutableStateFlow(WifiState.None)
}

interface KeepAwake {
    /** Hold the screen/system awake for [why] until the handle is closed. */
    fun hold(why: String): AutoCloseable
}

object NoKeepAwake : KeepAwake {
    override fun hold(why: String): AutoCloseable = AutoCloseable {}
}

sealed interface SystemEvent {
    data object ScreenOff : SystemEvent
    data object ScreenOn : SystemEvent
    data object SleepSoon : SystemEvent
    data class Resumed(val sleptMs: Long) : SystemEvent
}

interface SystemEvents {
    val events: SharedFlow<SystemEvent>
}

object NoSystemEvents : SystemEvents {
    override val events: SharedFlow<SystemEvent> = MutableSharedFlow()
}

/**
 * The display the shell draws on, decided when the shell starts (open
 * question 4): a plug-in takes effect at the next start.
 * [panelTurn] is the panel's own turn in degrees (the ARC is 90);
 * [canTurn] is true when the shell can draw the scene at each quarter turn.
 */
data class DisplayState(
    val external: Boolean,
    val connector: String?,
    val panelTurn: Int,
    val canTurn: Boolean,
)

interface Displays {
    val current: StateFlow<DisplayState>
}

class FixedDisplays(state: DisplayState) : Displays {
    override val current: StateFlow<DisplayState> = MutableStateFlow(state)
}

interface SystemTheme {
    fun isDark(): Boolean
}

/** A KMS shell has no system theme: Match system is Dark (section 8). */
object DarkSystemTheme : SystemTheme {
    override fun isDark(): Boolean = true
}

/**
 * Microphone permission (section 2): Android's RECORD_AUDIO check/request;
 * Linux says granted and availability is the capture device itself.
 */
interface MicAccess {
    fun granted(): Boolean
    fun request() {}
}

object GrantedMicAccess : MicAccess {
    override fun granted(): Boolean = true
}

/** The bundle one platform hands the shells (JoeyPlatform.system). */
class SystemServices(
    val power: PowerInfo = NoPowerInfo,
    val thermal: ThermalInfo = NoThermalInfo,
    val stats: StatsSources = NoStatsSources,
    val network: SystemNetworkState = NoSystemNetworkState,
    val keepAwake: KeepAwake = NoKeepAwake,
    val events: SystemEvents = NoSystemEvents,
    val displays: Displays = FixedDisplays(DisplayState(false, null, 0, canTurn = false)),
    val theme: SystemTheme = DarkSystemTheme,
    val mic: MicAccess = GrantedMicAccess,
)
