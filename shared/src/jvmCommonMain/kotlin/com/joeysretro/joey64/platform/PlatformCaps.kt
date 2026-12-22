package com.joeysretro.joey64.platform

import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.StateFlow

/**
 * Item 8 section 1: what this build on this device can do. Settings and
 * Controls rows are hidden by these capabilities, never by checking the
 * platform, and settings search reads the same record as the tabs
 * (section 3), so a row search finds is a row the tab shows. This absorbs
 * item 6's UiTraits (its isTv and hasTouch are [tv] and [touchscreen]).
 */
data class PlatformCaps(
    val kind: PlatformKind,
    /** Android TV, or a Linux shell drawing on an external display (item 13). */
    val tv: Boolean,
    /** Touch controls' chip and page. */
    val touchscreen: Boolean,
    /** Rumble on's "This device". */
    val deviceMotor: Boolean,
    /** Fill the camera cutout. */
    val displayCutout: Boolean,
    /** Screen orientation can turn the screen (item 13 on Linux). */
    val screenTurn: Boolean,
    /** About's Check for updates (false in the Play build). */
    val updateCheck: Boolean,
    /** An update can be installed by the app (false on Linux: notify-only, D6). */
    val selfInstall: Boolean,
    /** GPU driver row, Add a driver, GPU driver notes (D6). */
    val userDrivers: Boolean,
    /** Play alongside other apps. */
    val audioFocus: Boolean,
    /** Thermal fallback. */
    val thermalGovernor: Boolean,
    /** Offline unlocks' RAOfflineProxy choice (D6). */
    val raOfflineProxy: Boolean,
    /** Texture-pack conversion's notification question. */
    val notificationAsk: Boolean,
    /** Item 11 section 4: which Video rows do something on this device. */
    val video: com.joeysretro.joey64.video.VideoCaps = com.joeysretro.joey64.video.VideoCaps.ANDROID,
)

/**
 * Android's caps from today's four inputs (Tv.isTv, Tv.hasTouch,
 * Tv.hasVibrator, BuildConfig.PLAY), reproducing exactly the rows Android
 * showed before item 8. The rules live here, shared, so PlatformCapsTest
 * runs them on the JVM; :app only reads the four inputs.
 */
fun androidCaps(tv: Boolean, touch: Boolean, motor: Boolean, play: Boolean) = PlatformCaps(
    kind = PlatformKind.Android,
    tv = tv,
    touchscreen = touch,
    deviceMotor = motor,
    displayCutout = !tv,
    screenTurn = !tv,
    updateCheck = !play,
    selfInstall = true,
    userDrivers = !play,
    audioFocus = true,
    thermalGovernor = true,
    raOfflineProxy = true,
    notificationAsk = true,
)

/**
 * Linux's caps (item 8 section 1): [touchscreen] when item 5 finds a
 * touchscreen, [deviceMotor] when it finds a built-in force-feedback
 * motor; [tv] and [screenTurn] start false and item 13 sets them from
 * the display. The D6 rows and the Android-only mechanisms are off.
 */
fun linuxCaps(touchscreen: Boolean, deviceMotor: Boolean, tv: Boolean = false, screenTurn: Boolean = false,
              video: com.joeysretro.joey64.video.VideoCaps = com.joeysretro.joey64.video.VideoCaps.NONE) = PlatformCaps(
    kind = PlatformKind.Linux,
    tv = tv,
    touchscreen = touchscreen,
    deviceMotor = deviceMotor,
    displayCutout = false,
    screenTurn = screenTurn,
    updateCheck = true,
    selfInstall = false,
    userDrivers = false,
    audioFocus = false,
    thermalGovernor = false,
    raOfflineProxy = false,
    notificationAsk = false,
    video = video,
)

/** The caps for this composition, provided by ScreenHost from the platform's flow. */
val LocalPlatformCaps = staticCompositionLocalOf<PlatformCaps> { error("no PlatformCaps") }

/** For code outside composition: the caps as a flow (tv can change when a display is plugged in, item 13). */
interface PlatformCapsSource {
    val caps: StateFlow<PlatformCaps>
}
