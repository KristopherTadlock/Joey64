@file:OptIn(InternalComposeUiApi::class)

package com.joeysretro.joey64.linux.menus

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.asComposeCanvas
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.StrId
import com.joeysretro.joey64.launcher.FzImportModel
import com.joeysretro.joey64.launcher.ImportModel
import com.joeysretro.joey64.launcher.LauncherApp
import com.joeysretro.joey64.launcher.LibraryModel
import com.joeysretro.joey64.launcher.host.JoeyPlatform
import com.joeysretro.joey64.launcher.host.ScreenHost
import com.joeysretro.joey64.launcher.host.ScreenViewModelStoreOwner
import com.joeysretro.joey64.launcher.host.ShellLifecycleOwner
import com.joeysretro.joey64.launcher.host.joeyViewModel
import com.joeysretro.joey64.launcher.ingame.InGameUiModel
import com.joeysretro.joey64.launcher.ingame.MenuRow
import com.joeysretro.joey64.launcher.ingame.PauseActions
import com.joeysretro.joey64.launcher.ingame.PauseScreen
import com.joeysretro.joey64.launcher.ports.Achievements
import com.joeysretro.joey64.launcher.ports.LibraryPorts
import com.joeysretro.joey64.launcher.ports.NetworkState
import com.joeysretro.joey64.launcher.settings.SettingsStore
import com.joeysretro.joey64.launcher.text.JvmWords
import com.joeysretro.joey64.launcher.update.UpdateModel
import com.joeysretro.joey64.linux.LinuxJoeyPlatform
import com.joeysretro.joey64.linux.LinuxShell
import com.joeysretro.joey64.linux.game.FakeActions
import com.joeysretro.joey64.linux.game.FakeBridge
import com.joeysretro.joey64.linux.game.InGameScene
import com.joeysretro.joey64.linux.game.UiLayerProducer
import com.joeysretro.joey64.linux.shell.SceneHost
import com.joeysretro.joey64.linux.shell.ShellDisplay
import com.joeysretro.joey64.linux.shell.ShellMainDispatcherFactory
import com.joeysretro.joey64.platform.BundledAssets
import com.joeysretro.joey64.platform.JvmBundledAssets
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent
import com.joeysretro.joey64.platform.PlatformCaps
import com.joeysretro.joey64.platform.Pointer
import com.joeysretro.joey64.platform.PointerAction
import com.joeysretro.joey64.platform.PointerEvent
import com.joeysretro.joey64.platform.UrlOpener
import com.joeysretro.joey64.platform.linuxCaps
import com.joeysretro.joey64.video.VideoCaps
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import java.io.File
import java.nio.file.Files

internal fun word(id: StrId) = JvmWords.get(id)

/** Joey64 as installed and set up on a handheld: its folders, one ROM folder with one game, and Linux's own parts. */
internal object Installed {
    const val GAME = "Walk (USA)"
    private val home: File = Files.createTempDirectory("joey64-menus").toFile().also { h ->
        Runtime.getRuntime().addShutdownHook(Thread { h.deleteRecursively() })
    }

    /** Nothing leaves the machine: no network, no browser, no downloads. */
    private object Offline : NetworkState {
        override fun hasInternet() = false
        override fun onAvailable(listener: () -> Unit) {}
    }

    val platform: JoeyPlatform by lazy {
        LinuxShell.install(arrayOf("--home=${home.absolutePath}"))
        val real = LinuxJoeyPlatform()
        val roms = File(home, "ROMs/n64").apply { mkdirs() }
        File(roms, "$GAME.z64").writeBytes(ByteArray(1 shl 20).also { rom ->
            byteArrayOf(0x80.toByte(), 0x37, 0x12, 0x40).copyInto(rom)
            "WALK".padEnd(20).toByteArray().copyInto(rom, 0x20)
            "NWKE".toByteArray().copyInto(rom, 0x3B)
        })
        runBlocking {
            val s = SettingsStore(real.dirs)
            s.setDownloadBoxArt(false); s.setDownloadCheats(false)
            s.addRomFolder(roms.parentFile.absolutePath)
            s.setDataAsked(); s.setImportAsked(); s.setSetupDone()
        }
        object : JoeyPlatform by real {
            // Every row a Linux device can have; asking this machine's own GPU needs the shell's native library.
            private val all = linuxCaps(touchscreen = true, deviceMotor = true, screenTurn = true,
                video = VideoCaps(driverRows = false, vulkanRenderer = true, glPasses = true, slangPresets = true, texturePacks = true))
            override val capsFlow: StateFlow<PlatformCaps> = MutableStateFlow(all)
            override val caps: PlatformCaps get() = all
            // The tarball has all of :app's assets (linuxTarball).
            override val assets: BundledAssets = JvmBundledAssets(File("../app/src/main/assets"))
            override val urls: UrlOpener = object : UrlOpener { override fun open(url: String) {} }
            // Which game runs is asked of the core, which isn't loaded here.
            private val achievements = object : Achievements by real.ports.achievements { override fun gameInfo() = "null" }
            override val ports: LibraryPorts = LibraryPorts(network = Offline, device = real.ports.device, pickerStarts = real.ports.pickerStarts,
                achievements = achievements, voice = real.ports.voice, saveManager = real.ports.saveManager, paksLabel = real.ports.paksLabel)
        }
    }
}

/** The library as Main puts it together, drawn where nobody sees it. */
internal class LibraryMenus(width: Int, height: Int) : MenuWalker(), AutoCloseable {
    private val platform = Installed.platform
    private val display = ShellDisplay.of(width, height, panelRotation = 0)
    init { ShellMainDispatcherFactory.install {} }
    private val dispatcher = ShellMainDispatcherFactory.dispatcher
    private val surface = Surface.makeRaster(ImageInfo(display.logicalWidth, display.logicalHeight, ColorType.RGBA_8888, ColorAlphaType.PREMUL))
    override var broken: Throwable? = null
        private set
    private val host = SceneHost(display, dispatcher, onFailure = { broken = broken ?: it }) {}
    private val lifecycle = ShellLifecycleOwner().also { it.create() }
    private val models = ScreenViewModelStoreOwner()
    override val reader = SceneReader(host.scene)

    init {
        host.setContent {
            ScreenHost(platform = platform, textEntry = textEntry, lifecycleOwner = lifecycle, viewModelStoreOwner = models) {
                val model = joeyViewModel { p, saved -> LibraryModel(p, saved) }
                val importModel = joeyViewModel { p, _ -> ImportModel(p) }
                val fzModel = joeyViewModel { p, _ -> FzImportModel(p) }
                val updates = joeyViewModel { p, _ -> UpdateModel(p) }
                LauncherApp(model, importModel, fzModel, updates)
            }
        }
        lifecycle.presented()
    }

    override fun turn(): Boolean {
        dispatcher.drain()
        if (!host.frameWanted()) return false
        host.render(surface.canvas.asComposeCanvas(), System.nanoTime())
        return true
    }

    override fun toPage(e: PadKeyEvent) = host.sendPadKey(e.code, e.down)
    override fun toPopup(e: PadKeyEvent) = host.sendPadEvent(e)

    /** The picture now, as a number: it changes when what's on the screen does. */
    fun picture(): Int = surface.makeImageSnapshot().use { image ->
        org.jetbrains.skia.Bitmap.makeFromImage(image).use { it.readPixels().contentHashCode() }
    }

    fun tap(x: Float, y: Float) {
        fun touch(action: PointerAction) = host.sendPointer(PointerEvent(action, 0, listOf(Pointer(1, x, y)), System.nanoTime() / 1_000_000, 1))
        touch(PointerAction.DOWN); settle(least = 2)
        touch(PointerAction.UP); settle()
    }

    /** Once the library shows its game: L1 to the last place on the top bar, Settings. */
    fun openSettings() {
        at = "the library"
        until("the game") { reader.texts.any { "Walk" in it } }
        press(PadKey.BUTTON_L1)
        at = "Settings"
        until("the first page") { reader.openTab == word(Str.settings_tab_appearance) && reader.focused != null }
    }

    /** R2 until [name]'s page is up. */
    fun toTab(name: String) {
        at = "Settings › $name"
        repeat(reader.tabNames.size) { if (reader.openTab != name) press(PadKey.BUTTON_R2) }
        until("the page") { reader.openTab == name }
        settle()
    }

    override fun close() {
        lifecycle.finish()
        models.clear()
        runCatching { host.close() }
        dispatcher.drain()
        surface.close()
    }
}

/** The menu over a paused game, as InGameHost has it. */
internal class GameMenus(width: Int, height: Int) : MenuWalker(), AutoCloseable {
    private val display = ShellDisplay.of(width, height, panelRotation = 0)
    init { ShellMainDispatcherFactory.install {} }
    private val dispatcher = ShellMainDispatcherFactory.dispatcher
    private val ticker = object : com.joeysretro.joey64.game.Ticker {
        override fun after(delayMs: Long, run: () -> Unit) = object : com.joeysretro.joey64.game.Ticker.Handle { override fun cancel() {} }
    }
    val model = InGameUiModel(clock = { System.nanoTime() / 1_000_000 }, ticker = ticker, allowGpuTrial = false)
    override var broken: Throwable? = null
        private set
    private val actions = object : PauseActions by FakeActions() {
        override fun resume() { model.screen = null }
        override fun openGameSettings() { model.screen = PauseScreen.GameSettings(Installed.GAME) }
        override fun closeGameSettings() { model.screen = PauseScreen.Menu(MenuRow.GameSettings) }
    }
    private val scene = InGameScene(display, dispatcher, Installed.platform, model, actions, hasTouchscreen = { true }, textEntry = textEntry,
        producerFactory = { render ->
            UiLayerProducer(display.logicalWidth, display.logicalHeight, render, FakeBridge(display.logicalWidth, display.logicalHeight))
                .takeIf { it.open() }
        })

    private fun <T> own(name: String): T? {
        @Suppress("UNCHECKED_CAST")
        return InGameScene::class.java.getDeclaredField(name).also { it.isAccessible = true }.get(scene) as T?
    }
    override val reader: SceneReader? get() = own<SceneHost>("sceneHost")?.let { SceneReader(it.scene) }

    override fun turn(): Boolean {
        dispatcher.drain()
        val drew = scene.tick()
        // The scene goes a step back towards the game by itself after this; here it's a fault.
        if (own<Boolean>("failed") == true) broken = broken ?: IllegalStateException("the in-game screen failed; its stack is in the output")
        return drew || (scene.wakeInMs() ?: Long.MAX_VALUE) < 50
    }
    override fun toPage(e: PadKeyEvent) = scene.padKey(e)
    override fun toPopup(e: PadKeyEvent) = scene.padEvent(e)

    /** Back over the game, Down to Game settings, A. */
    fun openGameSettings() {
        at = "the pause menu"
        model.title = Installed.GAME
        model.screen = PauseScreen.Menu()
        until("the menu") { reader?.focused != null }
        val name = word(Str.pause_game_settings)
        go(PadKey.DPAD_DOWN, name)
        press(PadKey.BUTTON_A)
        at = name
        until("the page") { reader?.focused?.name() == word(Str.settings_tab_video) }
    }

    override fun close() { scene.close(); dispatcher.drain() }
}
