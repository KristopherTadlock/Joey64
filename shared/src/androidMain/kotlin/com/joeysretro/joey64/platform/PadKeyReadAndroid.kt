package com.joeysretro.joey64.platform

import android.os.SystemClock
import androidx.compose.ui.input.key.KeyEvent
import com.joeysretro.joey64.controls.padEvent as androidPadEvent

/**
 * Android: the native event exactly as the popup code always read it.
 * Compose's KeyEvent is a value class over android.view.KeyEvent; its
 * nativeKeyEvent member is not in the multiplatform expect, so the
 * unwrap is the cast the value class compiles to.
 */
actual fun KeyEvent.padEvent(): PadKeyEvent =
    (this as Any as android.view.KeyEvent).androidPadEvent()

actual fun elapsedRealtimeMs(): Long = SystemClock.elapsedRealtime()

actual fun uptimeMs(): Long = SystemClock.uptimeMillis()
