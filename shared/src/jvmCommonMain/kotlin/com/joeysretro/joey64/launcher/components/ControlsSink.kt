package com.joeysretro.joey64.launcher.components

import com.joeysretro.joey64.launcher.controls.Control

/**
 * The host passes the launcher's buttons into a Controls page through
 * [ControlsSink] (X, Y, L / R) and asks it about B first (item 7: moved
 * out of ControlsScreen so Game settings can host the page on Linux too).
 */
class ControlsSink {
    var onControl: (Control) -> Boolean = { false }
    /** B / Back: true when the page took it (closed a sub-page), false to close the page. */
    var onBack: () -> Boolean = { false }
}

/**
 * Where Controls was when Y opened Search settings (the tab, the touch page, the focused row's name), so B back from
 * the Settings row it picked lands there again (RP5 nit 2026-12-06: it came back on Controller). [armed] only for that
 * return; opening Controls from the rail starts as before.
 */
class ControlsBack {
    var tab = 0
    var touch = false
    var row: String? = null
    var armed = false
}
