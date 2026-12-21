package com.joeysretro.joey64.launcher.controls

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import com.joeysretro.joey64.controls.PadCaptureLogic
import com.joeysretro.joey64.controls.PadInput
import com.joeysretro.joey64.launcher.host.LocalPlatform
import com.joeysretro.joey64.platform.LayoutToggle
import com.joeysretro.joey64.platform.PadAxis
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.uptimeMs
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope

/** Linux: a capture registers in [CaptureHooks]; the shell's UiInput consults it first. */
@Composable
actual fun StickWatch(onAxes: (FloatArray) -> Unit) {
    val current = rememberUpdatedState(onAxes)
    DisposableEffect(Unit) {
        var hatHeld = false
        val handle = CaptureHooks.hooks.register(motion = { e ->
            if (!e.fromPad) false else {
                PadCaptureLogic.note(e)
                current.value(floatArrayOf(e.axes[PadAxis.X], e.axes[PadAxis.Y], e.axes[PadAxis.Z], e.axes[PadAxis.RZ]))
                val hat = e.axes[PadAxis.HAT_X] != 0f || e.axes[PadAxis.HAT_Y] != 0f
                // A hat D-pad still moves focus: let it (and its release) through.
                if (hat || hatHeld) { hatHeld = hat; false } else true
            }
        })
        onDispose { handle.cancel() }
    }
}

@Composable
actual fun CaptureInput(active: Boolean, keysOnly: Boolean, onInput: (PadInput) -> Unit) {
    val platform = LocalPlatform.current
    val current = rememberUpdatedState(onInput)
    val scope = rememberCoroutineScope()
    DisposableEffect(active, keysOnly, platform) {
        if (!active) return@DisposableEffect onDispose { }
        val picker = PadCaptureLogic.picker(keysOnly)
        var ticking = false
        fun tick() {
            if (ticking) return
            ticking = true
            scope.launch {
                while (isActive && picker.waiting) {
                    delay(25)
                    picker.tick(uptimeMs())?.let { current.value(it) }
                }
                ticking = false
            }
        }
        val handle = CaptureHooks.hooks.register(
            key = { e ->
                when {
                    PadCaptureLogic.swallowRelease(e) -> true
                    else -> {
                        val dev = platform?.connectedPads?.byId(e.device)
                        val input = platform?.padRules?.captureKey(e, dev)
                            ?: PadCaptureLogic.keyInput(e, dev, LayoutToggle.NEVER)
                        if (input != null) current.value(input)
                        e.code != PadKey.VOLUME_UP && e.code != PadKey.VOLUME_DOWN
                    }
                }
            },
            motion = { e ->
                if (!e.fromPad) true else {
                    PadCaptureLogic.hatInput(e)?.let { current.value(it); return@register true }
                    val wasWaiting = picker.waiting
                    PadCaptureLogic.note(e)
                    PadCaptureLogic.feed(picker, e, uptimeMs())?.let { current.value(it) }
                    if (picker.waiting && !wasWaiting) tick()
                    true
                }
            },
        )
        onDispose { handle.cancel() }
    }
}
