package com.joeysretro.joey64.launcher.host

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.SavedStateHandle
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.launcher.components.PressedFocus
import com.joeysretro.joey64.launcher.files.FileBrowser
import com.joeysretro.joey64.launcher.files.LocalPickerHost
import com.joeysretro.joey64.launcher.files.PickRequest
import com.joeysretro.joey64.launcher.files.PickedRef
import com.joeysretro.joey64.launcher.files.PickerHost
import com.joeysretro.joey64.launcher.files.PickerHosts
import com.joeysretro.joey64.launcher.files.StorageRoot
import com.joeysretro.joey64.launcher.keyboard.LocalTextEntry
import com.joeysretro.joey64.launcher.keyboard.OnScreenKeyboard
import com.joeysretro.joey64.launcher.keyboard.SharedTextEntry
import com.joeysretro.joey64.launcher.keyboard.TextEntry
import com.joeysretro.joey64.launcher.text.LocalWords
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent
import java.io.File

/** The platform's default text entry: Android's system IME, the shared keyboard on the JVM. */
expect fun defaultTextEntry(): TextEntry

/** Bind a text entry to composition reads (Android's IME controller/insets); a no-op on the JVM. */
@Composable
expect fun BindTextEntry(entry: TextEntry)

/** Storage roots for the browser; empty on Android (DocumentsUI picks there). */
expect fun browserRoots(platform: JoeyPlatform): List<StorageRoot>

/** Where the browser opens for [request] with no stored start; null is the roots level. */
expect fun browserStart(request: PickRequest, roots: List<StorageRoot>): String?

/**
 * Item 6 sections 2.5/3.3/6.4: the key order in one scene. The on-screen
 * keyboard first while it is up (B excepted: the field's intercept sees B
 * first), then the scene -- raw pad codes while a popup layer is up,
 * normalised otherwise (the caller supplies [normalise], item 5's
 * KeyNormaliser through UiInput) -- then an unconsumed Back key-up to the
 * top layer's dispatcher.
 *
 * On Android the activity keeps its own key path and this router is not
 * used; the shell installs [hook] into UiInput's capture hooks on Linux.
 */
class ScreenKeyRouter(
    private val keyboard: () -> SharedTextEntry?,
    private val backDispatcher: () -> BackDispatcher?,
    private val popupWindows: () -> Int = { PressedFocus.popupWindows },
) {
    /** By device, when the Back it holds was pressed with a screen up. B counts: the normaliser makes it a Back. */
    private val backPressed = HashMap<Int, Long>()

    /** By device, when the B it holds was pressed in a popup that didn't take it. */
    private val bNotTaken = HashMap<Int, Long>()

    /**
     * The UiInput capture hook: returns true when the key must not reach
     * the normaliser. [scene] sends a raw event into the Compose scene.
     */
    fun hook(event: PadKeyEvent, scene: (PadKeyEvent) -> Boolean): Boolean {
        if (event.down && event.repeatCount == 0 && event.code in BACKS) backPressed[event.device] = event.downTime
        val kb = keyboard()
        if (kb != null && kb.keyboardUp.value && event.code != PadKey.BUTTON_B) {
            if (kb.handleKey(event)) return true
            // Not the keyboard's: still not the page's while it is up,
            // except Back/Escape, which cancel through the field.
            if (event.code != PadKey.BACK && event.code != PadKey.ESCAPE) return true
        }
        if (popupWindows() > 0) {
            val consumed = scene(event)
            if (!consumed && event.code == PadKey.BUTTON_B) unconsumedB(event)
            else if (!consumed) unconsumedBack(event)
            return true
        }
        return false
    }

    /**
     * A popup takes B itself while something in it has focus. With nothing lit (its focused row went away) B is Back, as
     * Android makes a B nobody took: the popup closes instead of standing there.
     */
    private fun unconsumedB(event: PadKeyEvent) {
        if (event.down) { if (event.repeatCount == 0) bNotTaken[event.device] = event.downTime }
        else if (bNotTaken.remove(event.device) == event.downTime && !event.canceled) backDispatcher()?.dispatch()
    }

    /**
     * After the normaliser/scene: an unconsumed Back key-up goes to the dispatcher (section 3.3). Only one whose press
     * came here too, as on Android: the Back that opened the in-game menu was pressed over the game, and its release
     * closed the menu again at once (RG ARC-D 2026-12-28).
     */
    fun unconsumedBack(event: PadKeyEvent): Boolean {
        if (event.down || (event.code != PadKey.BACK && event.code != PadKey.ESCAPE)) return false
        if (backPressed.remove(event.device) != event.downTime || event.canceled) return false
        backDispatcher()?.dispatch()
        return true
    }

    /** The focus crash guard (section 2.7): the shell's root focus request, refused as FocusSafeFrame refuses it. */
    fun requestRootFocus(request: () -> Boolean): Boolean = try {
        request()
    } catch (e: IllegalStateException) {
        if (e.message?.contains("FocusRequester is not initialized") == true) {
            JLog.i("Joey64Focus", "A root focus request found its element detached: ${e.message}")
            false
        } else throw e
    }

    private companion object {
        val BACKS = setOf(PadKey.BACK, PadKey.ESCAPE, PadKey.BUTTON_B)
    }
}

/** The PickerHost ScreenHost provides: one browser at a time, over the platform's roots. */
class ScreenPickerHost(private val platform: JoeyPlatform) : PickerHost {
    var request: PickRequest? by mutableStateOf(null)
        private set

    override fun pick(request: PickRequest) {
        // One browser at a time: cancel the previous pick first, whose
        // callback may itself ask for a pick; that newer ask wins.
        val previous = this.request
        if (previous != null) {
            this.request = null
            previous.onResult(null)
            if (this.request != null) return
        }
        lateinit var wrapped: PickRequest
        wrapped = PickRequest(
            request.mode, request.needWrite, request.filter, request.suggestedName,
            request.start, request.title,
        ) { ref ->
            if (this.request === wrapped) this.request = null
            request.onResult(ref)
        }
        this.request = wrapped
    }

    override fun saveCopy(file: File, suggestedName: String, onDone: (Boolean) -> Unit) {
        pick(PickRequest(
            com.joeysretro.joey64.launcher.files.PickMode.Save,
            needWrite = true, suggestedName = suggestedName,
        ) { ref ->
            if (ref == null) { onDone(false); return@PickRequest }
            onDone(runCatching {
                file.inputStream().use { input ->
                    File(ref.value).outputStream().use { input.copyTo(it) }
                }
                true
            }.getOrDefault(false))
        })
    }

    @Composable
    fun Browser() {
        val req = request ?: return
        val roots = remember(platform) { browserRoots(platform) }
        FileBrowser(req, roots, browserStart(req, roots))
    }
}

/**
 * Item 6 section 4.3: the screen root. Provides the platform bundle, the
 * platform caps, the screen layer's back dispatcher, text entry, the picker
 * host and words; on the JVM also the shell lifecycle owner and the
 * ViewModelStore (passed in by the shell). Draws the shared keyboard in
 * its topmost layer while a session is open, and the file browser when a
 * pick is asked for. Android wraps LauncherApp in it inside the existing
 * FocusSafeFrame/ComposeView and keeps its activity's key path.
 */
@Composable
fun ScreenHost(
    platform: JoeyPlatform,
    onRootBack: () -> Unit = {},
    textEntry: TextEntry = remember { defaultTextEntry() },
    pickerHost: ScreenPickerHost = remember(platform) { ScreenPickerHost(platform) },
    lifecycleOwner: LifecycleOwner? = null,
    viewModelStoreOwner: ViewModelStoreOwner? = null,
    content: @Composable () -> Unit,
) {
    val currentRootBack = androidx.compose.runtime.rememberUpdatedState(onRootBack)
    val backDispatcher = remember { BackDispatcher { currentRootBack.value() } }
    androidx.compose.runtime.DisposableEffect(backDispatcher) {
        BackDispatchers.push(backDispatcher)
        onDispose { BackDispatchers.pop(backDispatcher) }
    }
    DisposableEffect(pickerHost) {
        PickerHosts.current = pickerHost
        onDispose { if (PickerHosts.current === pickerHost) PickerHosts.current = null }
    }
    BindTextEntry(textEntry)
    CompositionLocalProvider(
        LocalPlatform provides platform,
        com.joeysretro.joey64.platform.LocalPlatformCaps provides platform.capsFlow.collectAsState().value,
        LocalBackDispatcher provides backDispatcher,
        LocalTextEntry provides textEntry,
        LocalPickerHost provides pickerHost,
        LocalWords provides platform.words,
        // Item 13 section 8: Match system from the platform's SystemTheme
        // (null: the platform default — Android's isSystemInDarkTheme, Dark on Linux).
        com.joeysretro.joey64.launcher.theme.LocalSystemTheme provides
            platform.system?.theme?.isDark(),
    ) {
        val withLifecycle: @Composable () -> Unit = {
            if (lifecycleOwner != null) {
                CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) { content() }
            } else content()
        }
        Box(Modifier.fillMaxSize()) {
            if (viewModelStoreOwner != null) {
                CompositionLocalProvider(LocalViewModelStoreOwner provides viewModelStoreOwner) { withLifecycle() }
            } else withLifecycle()
            pickerHost.Browser()
            (textEntry as? SharedTextEntry)?.let { entry ->
                if (entry.keyboardUp.value) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                        OnScreenKeyboard(entry, Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

/** A ViewModelStoreOwner for the launcher process on Linux (section 4.4). */
class ScreenViewModelStoreOwner : ViewModelStoreOwner {
    override val viewModelStore: ViewModelStore = ViewModelStore()
    fun clear() = viewModelStore.clear()
}

/**
 * Item 6 section 4.4: one helper creates the models on both platforms.
 * Android's activity keeps by viewModels { factory } with the same
 * factory shape, so the SavedStateHandle restores across a process
 * restart exactly as now; Linux's store lives for the launcher process.
 */
@Composable
inline fun <reified M : ViewModel> joeyViewModel(
    noinline make: (JoeyPlatform, SavedStateHandle) -> M,
): M {
    val platform = LocalPlatform.current
        ?: error("joeyViewModel outside ScreenHost")
    return viewModel(factory = joeyViewModelFactory(platform, make))
}

fun <M : ViewModel> joeyViewModelFactory(
    platform: JoeyPlatform,
    make: (JoeyPlatform, SavedStateHandle) -> M,
): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: kotlin.reflect.KClass<T>, extras: CreationExtras): T {
        // Linux has no SavedStateRegistry owner in the extras (the
        // hand-off file below is its registry); Android's activity does.
        val handle = try { extras.createSavedStateHandle() }
            catch (e: IllegalArgumentException) { SavedStateHandle() }
        // Linux hand-off: seed from the restored snapshot (empty on
        // Android, where the registry already restored the handle) and
        // register for the next hand-off's snapshot.
        val key = modelClass.simpleName ?: modelClass.toString()
        SavedStatePersist.seed(key, handle)
        SavedStatePersist.register(key, handle)
        return make(platform, handle) as T
    }
}

/**
 * Saved-state persistence across the game hand-off (section 4.4): every
 * registered handle's String/Int/Long/Boolean entries under the model's
 * key, written at hand-off and read back (then deleted) at the next
 * launcher start, through item 3's launch-state file. Anything else in a
 * handle is not persisted and is logged.
 */
object SavedStatePersist {
    private val handles = LinkedHashMap<String, SavedStateHandle>()

    fun register(key: String, handle: SavedStateHandle) { handles[key] = handle }
    fun unregister(key: String) { handles.remove(key) }
    fun clear() { handles.clear(); restored = emptyMap() }

    /** The entries to write, as a plain map for the launch-state file. */
    fun snapshot(): Map<String, Map<String, Any>> = handles.mapValues { (key, handle) ->
        val out = LinkedHashMap<String, Any>()
        for (name in handle.keys()) {
            when (val value = handle.get<Any?>(name)) {
                is String, is Int, is Long, is Boolean -> out[name] = value
                null -> Unit
                else -> JLog.w("Joey64SavedState", "$key.$name (${value.javaClass.simpleName}) is not persisted")
            }
        }
        out
    }

    /** Read a snapshot back into fresh handles; the caller deletes the file after. */
    fun restore(snapshot: Map<String, Map<String, Any>>): Map<String, SavedStateHandle> =
        snapshot.mapValues { (_, entries) -> SavedStateHandle(entries) }

    private var restored: Map<String, Map<String, Any>> = emptyMap()

    /** The shell read the launch-state file at start (and deleted it). */
    fun restoredFrom(snapshot: Map<String, Map<String, Any>>) { restored = snapshot }

    /** Seed a fresh handle from the restored snapshot, once. */
    fun seed(key: String, handle: SavedStateHandle) {
        val entries = restored[key] ?: return
        for ((name, value) in entries) {
            if (handle.get<Any?>(name) == null) handle[name] = value
        }
        restored = restored - key
    }
}
