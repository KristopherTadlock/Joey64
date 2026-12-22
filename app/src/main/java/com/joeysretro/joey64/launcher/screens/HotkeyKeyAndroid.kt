package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.controls.PadDevices
import com.joeysretro.joey64.launcher.text.Words

/** The device's built-in pad is in its Xbox position (the toggle is cached 500 ms, so this is cheap to call often). */
fun builtInXbox(): Boolean = com.joeysretro.joey64.Controllers.xboxLetters(PadDevices.builtIn())

/** [hotkeyKey] with the built-in pad's position read now, for callers outside composition (MainActivity). */
fun hotkeyKey(words: Words, code: Int): String = hotkeyKey(words, code, builtInXbox())
