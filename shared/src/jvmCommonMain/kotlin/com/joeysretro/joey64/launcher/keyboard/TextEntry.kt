package com.joeysretro.joey64.launcher.keyboard

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.input.TextFieldValue

/**
 * Item 6 section 6.1: the text-entry seam. ControllerTextField opens a
 * session where it showed the system keyboard and closes it where it hid
 * it. Android's actual is the system IME (SystemTextEntry); the JVM's is
 * the shared on-screen keyboard, provided by ScreenHost. A KMS handheld
 * has no IME, so the keyboard is Joey64's own there.
 */
interface TextEntry {
    /** Whether a keyboard (system or shared) is up; popups rise with it. */
    val keyboardUp: State<Boolean>
    fun open(session: TextSession)
    fun close(session: TextSession)
}

class TextSession(
    val kind: Kind,
    val value: () -> TextFieldValue,
    val onValueChange: (TextFieldValue) -> Unit,
    /** ImeAction.Done: onSubmit, or stopTyping(moveOn = true). */
    val onDone: () -> Unit,
    /** B: stopTyping(moveOn = false); its key-up is eaten by the field. */
    val onCancel: () -> Unit,
    val maxLength: Int? = null,
) {
    enum class Kind { Text, Password, Code }
}

val LocalTextEntry = staticCompositionLocalOf<TextEntry?> { null }

/** No keyboard anywhere: fields type through the platform as before (the fallback outside ScreenHost). */
object NoTextEntry : TextEntry {
    override val keyboardUp: State<Boolean> = mutableStateOf(false)
    override fun open(session: TextSession) {}
    override fun close(session: TextSession) {}
}
