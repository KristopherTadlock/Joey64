package com.joeysretro.joey64.platform

import androidx.compose.ui.input.key.KeyEvent

/**
 * Item 6 section 2.4: the pad read of a Compose key event, as item 5's
 * [PadKeyEvent] (Android codes on both platforms). Android reads
 * nativeKeyEvent exactly as the popup code always did; the JVM reads the
 * event the shell attached (see PadKeyAttachment), falling back to the
 * Compose key's own code mapping for hardware keyboards.
 */
expect fun KeyEvent.padEvent(): PadKeyEvent

/** Android's KeyEvent.isGamepadButton ranges, in shared code (PadKey.isGamepadButton). */
fun PadKeyEvent.isGamepadButton(): Boolean = PadKey.isGamepadButton(code)

/**
 * The popup key trace hook (item 6 section 2.4): the shell installs its
 * trace here (Android: InputTrace.key; Linux: item 5's trace). Null: no
 * tracing, the release default on both platforms today.
 */
object PopupKeyTrace {
    @Volatile var hook: ((PadKeyEvent, String) -> Unit)? = null
    fun key(event: PadKeyEvent, where: String) { hook?.invoke(event, where) }
}

/**
 * How the JVM shell attaches a [PadKeyEvent] to the Compose key event it
 * sends into the scene: Compose's KeyEvent carries an opaque native event,
 * which on the JVM target is whatever the scene host passed. The shell
 * (item 1/5) builds its Compose events with the PadKeyEvent as that native
 * event; [padEvent]'s JVM actual reads it back. Kept as a named seam so
 * the shell and the popup code agree on the one channel.
 */
object PadKeyAttachment {
    fun attach(event: PadKeyEvent): Any = event
    fun read(native: Any?): PadKeyEvent? = native as? PadKeyEvent

    // The JVM Compose KeyEvent exposes no native event to read back, so
    // the shell queues the event it is about to send and padEvent()
    // claims the matching one (same code and direction, oldest first).
    private val pending = ArrayDeque<PadKeyEvent>()
    fun queue(event: PadKeyEvent) { synchronized(pending) { pending.addLast(event) } }
    fun claim(code: Int, down: Boolean): PadKeyEvent? = synchronized(pending) {
        val i = pending.indexOfFirst { it.code == code && it.down == down }
        if (i < 0) null else pending.removeAt(i)
    }
}
