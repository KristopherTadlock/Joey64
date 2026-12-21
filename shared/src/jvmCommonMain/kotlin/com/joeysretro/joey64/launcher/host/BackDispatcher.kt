package com.joeysretro.joey64.launcher.host

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Item 6 section 3.1: Android's OnBackPressedDispatcher rule in shared
 * code. Handlers are kept in registration order; a Back goes to the newest
 * enabled handler; with none enabled it goes to [fallback]. One dispatcher
 * belongs to the screen layer (fallback: ScreenHost's onRootBack) and one
 * to each popup layer (fallback: the layer's onDismissRequest).
 */
class BackDispatcher(private val fallback: () -> Unit) {
    class Handler internal constructor(
        var enabled: Boolean,
        var onBack: () -> Unit,
    )

    private val handlers = ArrayList<Handler>()

    fun register(enabled: Boolean, onBack: () -> Unit): Handler =
        Handler(enabled, onBack).also { handlers += it }

    fun unregister(handler: Handler) { handlers -= handler }

    /** True when a handler took it; false when the fallback ran. */
    fun dispatch(): Boolean {
        val handler = handlers.asReversed().firstOrNull { it.enabled }
        if (handler != null) { handler.onBack(); return true }
        fallback()
        return false
    }

    val handlerCount: Int get() = handlers.size
}

/** The current layer's dispatcher (screen layer, or the popup layer on top). */
val LocalBackDispatcher = staticCompositionLocalOf<BackDispatcher?> { null }

/**
 * The layer stack of dispatchers, for the shell's key router, which runs
 * outside composition: ScreenHost pushes the screen layer's, each popup
 * layer pushes its own, so an unconsumed Back reaches the top layer
 * first (item 6 section 3.1).
 */
object BackDispatchers {
    private val stack = ArrayList<BackDispatcher>()
    val top: BackDispatcher? get() = stack.lastOrNull()
    fun push(dispatcher: BackDispatcher) { stack += dispatcher }
    fun pop(dispatcher: BackDispatcher) { stack -= dispatcher }
    fun clear() = stack.clear()
}
