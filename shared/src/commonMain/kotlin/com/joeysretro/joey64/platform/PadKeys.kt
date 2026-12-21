package com.joeysretro.joey64.platform

/**
 * The canonical key and axis codes: Android's KeyEvent/MotionEvent numbers, which are what the
 * controls JSON and hotkeys have always persisted (design seam 5). Shared code names them here so
 * it needs no Android type; each shell translates its own events into these codes. Values are
 * pinned against Android's constants by PadKeysTest in :app.
 */
object PadKey {
    const val HOME = 3
    const val BACK = 4
    const val DPAD_UP = 19
    const val DPAD_DOWN = 20
    const val DPAD_LEFT = 21
    const val DPAD_RIGHT = 22
    const val DPAD_CENTER = 23
    const val VOLUME_UP = 24
    const val VOLUME_DOWN = 25
    const val POWER = 26
    const val ENTER = 66
    const val MENU = 82
    const val PAGE_UP = 92
    const val PAGE_DOWN = 93
    const val BUTTON_A = 96
    const val BUTTON_B = 97
    const val BUTTON_C = 98
    const val BUTTON_X = 99
    const val BUTTON_Y = 100
    const val BUTTON_Z = 101
    const val BUTTON_L1 = 102
    const val BUTTON_R1 = 103
    const val BUTTON_L2 = 104
    const val BUTTON_R2 = 105
    const val BUTTON_THUMBL = 106
    const val BUTTON_THUMBR = 107
    const val BUTTON_START = 108
    const val BUTTON_SELECT = 109
    const val BUTTON_MODE = 110
    const val NUMPAD_ENTER = 160
    const val ESCAPE = 111
    const val F1 = 131
    const val F12 = 142
    const val BUTTON_1 = 188
    const val BUTTON_6 = 193
    const val BUTTON_7 = 194
    const val BUTTON_16 = 203

    /** Android KeyEvent.isGamepadButton: BUTTON_A..BUTTON_MODE and BUTTON_1..BUTTON_16. */
    fun isGamepadButton(code: Int): Boolean =
        code in BUTTON_A..BUTTON_MODE || code in BUTTON_1..BUTTON_16
}

object PadAxis {
    const val X = 0
    const val Y = 1
    const val Z = 11
    const val RX = 12
    const val RY = 13
    const val RZ = 14
    const val HAT_X = 15
    const val HAT_Y = 16
    const val LTRIGGER = 17
    const val RTRIGGER = 18
    const val GAS = 22
    const val BRAKE = 23
}
