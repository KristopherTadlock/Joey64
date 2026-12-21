package com.joeysretro.joey64.launcher.host

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Item 6 section 2.8: the TV and touch facts popup and page code reads.
 * Android fills it from Tv.isTv / Tv.hasTouch (unchanged); Linux fills
 * hasTouch from item 5's device list and isTv from item 13's docked
 * display signal (false until item 13 lands), so everything TV-only stays
 * off on a Linux handheld. Item 8 folds this into its PlatformCaps.
 */
data class UiTraits(val isTv: Boolean = false, val hasTouch: Boolean = true)

val LocalUiTraits = staticCompositionLocalOf { UiTraits() }
