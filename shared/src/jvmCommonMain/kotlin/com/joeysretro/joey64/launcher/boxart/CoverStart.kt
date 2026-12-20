package com.joeysretro.joey64.launcher.boxart

/** Automatic resumes must respect the same cooldown with or without a library scan. */
fun coverStartAllowed(automatic: Boolean, now: Long, retryAt: Long, running: Boolean): Boolean =
    !running && (!automatic || now >= retryAt)
