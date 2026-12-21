package com.joeysretro.joey64.launcher.components

import androidx.compose.runtime.Composable

/**
 * Item 6 section 2.1: the one place a popup opens its window or layer.
 * Android: a Dialog window with today's PopupWindowSetup (flags, blur,
 * system bars, exit hold). JVM: a Compose Multiplatform Dialog layer of
 * the one scene, no dim of its own, no blur, no exit hold.
 */
@Composable
expect fun PopupWindow(
    /** Back with nothing else taking it: the top entry's requestClose(). */
    onDismissRequest: () -> Unit,
    /** False for side panels and bare popups, as PopupWindowSetup(blur = ...) was called. */
    blur: Boolean,
    content: @Composable () -> Unit,
)

/**
 * Item 6 section 2.6: whether this popup's window/layer has focus, which
 * first focus and typing wait for. Android: LocalWindowInfo.isWindowFocused
 * (unchanged). JVM: this layer is the scene's top layer and the scene has
 * focus.
 */
@Composable
expect fun rememberPopupFocused(): Boolean

/**
 * Item 6 section 2.9: run [onDrawn] once this popup has drawn (the held
 * page picture lets go then). Android: ViewTreeObserver.OnDrawListener.
 * JVM: after the first frame that drew the layer.
 */
@Composable
expect fun PopupDrawnEffect(onDrawn: () -> Unit)
