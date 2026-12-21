package com.joeysretro.joey64.video

import android.content.pm.ActivityInfo

/** Android's mapping of the shared [ScreenTurn.Turn] (item 11 section 12). */
fun ScreenTurn.Turn.toActivityInfo(): Int = when (this) {
    ScreenTurn.Turn.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    ScreenTurn.Turn.FREE -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
    ScreenTurn.Turn.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    ScreenTurn.Turn.UNSPECIFIED -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
}
