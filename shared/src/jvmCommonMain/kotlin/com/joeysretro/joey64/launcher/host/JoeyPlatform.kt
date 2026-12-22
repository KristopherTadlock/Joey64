package com.joeysretro.joey64.launcher.host

import androidx.compose.runtime.staticCompositionLocalOf
import com.joeysretro.joey64.launcher.text.Words
import com.joeysretro.joey64.platform.AppDirs
import com.joeysretro.joey64.platform.BuildInfo
import com.joeysretro.joey64.platform.BundledAssets
import com.joeysretro.joey64.platform.Clipboard
import com.joeysretro.joey64.platform.ImageCodec
import com.joeysretro.joey64.platform.KeyValueStore
import com.joeysretro.joey64.platform.Platform
import com.joeysretro.joey64.platform.PlatformParts
import com.joeysretro.joey64.platform.ShareService
import com.joeysretro.joey64.platform.Storage
import com.joeysretro.joey64.platform.UrlOpener

import com.joeysretro.joey64.launcher.library.GameStart
import com.joeysretro.joey64.launcher.library.GameStarter
import com.joeysretro.joey64.launcher.ports.FixedDeviceInfo
import com.joeysretro.joey64.launcher.ports.LibraryPorts
import com.joeysretro.joey64.controls.ConnectedPads
import com.joeysretro.joey64.controls.PadInfo
import com.joeysretro.joey64.controls.PadRules
import com.joeysretro.joey64.launcher.ports.AppLanguageService
import com.joeysretro.joey64.launcher.ports.OssEntry
import com.joeysretro.joey64.launcher.ports.StoredLanguage
import com.joeysretro.joey64.platform.PlatformCaps
import com.joeysretro.joey64.platform.PlatformKind
import com.joeysretro.joey64.platform.androidCaps
import com.joeysretro.joey64.platform.linuxCaps
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** No game starter yet (Linux until items 3 and 9): the library shows, a start does nothing. */
object NoGameStarter : GameStarter {
    override fun start(s: GameStart) {}
}

/**
 * Item 6 section 4.5: what screens and models take from Context today, each
 * member an item 4 seam (or a later item's), so moved code stops seeing
 * Context. AndroidJoeyPlatform in :app builds it from the existing classes;
 * Linux's is built by :linuxApp from item 4's actuals. Moved files read
 * LocalPlatform.current where they read LocalContext.current.
 */
interface JoeyPlatform {
    val dirs: AppDirs
    fun kv(name: String): KeyValueStore
    val assets: BundledAssets
    val storage: Storage
    val words: Words
    val share: ShareService
    val urls: UrlOpener
    val clipboard: Clipboard
    val games: GameStarter
    /** Item 7's feature ports (achievements, netplay, voice, reports, updater, video hooks, network, device, picker starts). */
    val ports: LibraryPorts
    /** The cover cache's byte budget: Android heap/8, Linux the scaling tier's size (item 1). */
    val imageBudget: Long
    val build: BuildInfo
    val codec: ImageCodec
    /** Item 8: what this build on this device can do; rows hide by this, search reads the same record. */
    val capsFlow: StateFlow<PlatformCaps>
    val caps: PlatformCaps get() = capsFlow.value
    /** Appearance › Language (item 8 section 5; item 13 applies it on Linux). */
    val language: AppLanguageService
    /** About › Open-source licences' entries for this build (item 14 supplies Linux's). */
    val licences: List<OssEntry>
    /** Item 5's connected-device list, feeding Controls and the new-controller popup. */
    val connectedPads: ConnectedPads
    /** Item 5's pad rules over [connectedPads]. */
    val padRules: PadRules
    /** Rumble strength can be set on [pad] (Android: hasAmplitudeControl; SDL rumble takes a magnitude). */
    fun rumbleStrength(pad: PadInfo?): Boolean = true
    /** The one library database (item 7): Android's SQLiteOpenHelper one, Linux's JDBC one over the same file. */
    val libraryDb: com.joeysretro.joey64.launcher.data.LibraryDb
    /** When this build was installed/updated (Android lastUpdateTime; box art's retry rule reads it), 0 unknown. */
    val installedAt: Long get() = 0L
    /** A short system toast (Android Toast; Linux: the shell's toast, item 13 — silent until then). */
    fun toast(text: String) {}
    /** Item 13: battery/thermal/stats/network/keep-awake/events/displays/theme/mic; null keeps platform defaults. */
    val system: com.joeysretro.joey64.platform.SystemServices? get() = null
}

/** A [JoeyPlatform] over item 4's installed [PlatformParts]; the parts both shells already build. */
open class PartsJoeyPlatform(
    protected val parts: PlatformParts,
    override val words: Words,
    private val kvFactory: (String) -> KeyValueStore,
    override val games: GameStarter = NoGameStarter,
    open override val ports: LibraryPorts = LibraryPorts(device = FixedDeviceInfo("Linux handheld"),
        voice = com.joeysretro.joey64.voice.SharedVoice(parts.dirs.files, parts.buildInfo.debug)),
    capsFlow: StateFlow<PlatformCaps>? = null,
    override val connectedPads: ConnectedPads = ConnectedPads(),
) : JoeyPlatform {
    // The caps the parts alone can tell; each shell overrides with its device's own.
    private val ownCaps: StateFlow<PlatformCaps> by lazy {
        MutableStateFlow(
            if (parts.kind == PlatformKind.Linux) linuxCaps(touchscreen = false, deviceMotor = false)
            else androidCaps(tv = false, touch = true, motor = true, play = parts.buildInfo.play))
    }
    override val capsFlow: StateFlow<PlatformCaps> get() = capsOverride ?: ownCaps
    private val capsOverride: StateFlow<PlatformCaps>? = capsFlow
    open override val language: AppLanguageService by lazy { StoredLanguage(kvFactory, parts.buildInfo.translations) }
    override val licences: List<OssEntry> = emptyList()
    override val padRules: PadRules by lazy { PadRules({ connectedPads.devices.value }) }
    override val dirs: AppDirs get() = parts.dirs
    override fun kv(name: String): KeyValueStore = kvFactory(name)
    override val assets: BundledAssets get() = parts.assets
    override val storage: Storage get() = parts.storage
    open override val share: ShareService get() = parts.share
    override val urls: UrlOpener get() = parts.urlOpener
    override val clipboard: Clipboard get() = parts.clipboard
    override val build: BuildInfo get() = parts.buildInfo
    override val codec: ImageCodec get() = parts.imageCodec
    open override val imageBudget: Long get() = parts.imageBudget
    open override val libraryDb: com.joeysretro.joey64.launcher.data.LibraryDb
        get() = error("this platform has no library database")
}

/** The platform bundle for this composition; null outside a ScreenHost (item 10 wraps the game overlay). */
val LocalPlatform = staticCompositionLocalOf<JoeyPlatform?> { null }

/** The installed parts, for code that runs before a ScreenHost exists. */
val installedParts: PlatformParts? get() = Platform.parts
