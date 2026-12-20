package com.joeysretro.joey64.platform

import java.io.File

/** Seam 2: the app's own directories, built once by each shell. */
class AppDirs(val files: File, val cache: File, val externalFiles: File?) {
    companion object
}
