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
    val traits: UiTraits
    /** The one library database (item 7): Android's SQLiteOpenHelper one, Linux's JDBC one over the same file. */
    val libraryDb: com.joeysretro.joey64.launcher.data.LibraryDb
    /** When this build was installed/updated (Android lastUpdateTime; box art's retry rule reads it), 0 unknown. */
    val installedAt: Long get() = 0L
}

/** A [JoeyPlatform] over item 4's installed [PlatformParts]; the parts both shells already build. */
open class PartsJoeyPlatform(
    protected val parts: PlatformParts,
    override val words: Words,
    private val kvFactory: (String) -> KeyValueStore,
    override val games: GameStarter = NoGameStarter,
    open override val ports: LibraryPorts = LibraryPorts(device = FixedDeviceInfo("Linux handheld")),
    open override val traits: UiTraits = UiTraits(),
) : JoeyPlatform {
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
