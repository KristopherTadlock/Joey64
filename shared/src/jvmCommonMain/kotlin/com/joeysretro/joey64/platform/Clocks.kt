package com.joeysretro.joey64.platform

/**
 * Item 6 section 5: one elapsed clock for progress starts and their
 * display. Android: SystemClock.elapsedRealtime() (unchanged). JVM:
 * System.nanoTime() in milliseconds; only differences are read.
 */
expect fun elapsedRealtimeMs(): Long

/** Milliseconds since boot, not counting sleep (Android: SystemClock.uptimeMillis; play time is counted in it). */
expect fun uptimeMs(): Long
