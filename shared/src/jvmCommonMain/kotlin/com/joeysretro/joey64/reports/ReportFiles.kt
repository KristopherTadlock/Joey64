package com.joeysretro.joey64.reports

import com.joeysretro.joey64.platform.AppDirs
import java.io.File

/** Where report records wait (item 7: shared; Android's Context entry points are extensions in :app). */
object ReportFiles {
    fun dir(dirs: AppDirs) = File(dirs.files, "reports")
    fun pending(dirs: AppDirs) = File(dir(dirs), "pending").apply { mkdirs() }
    fun open(dirs: AppDirs) = File(dir(dirs), "open").apply { mkdirs() }
    fun coversSent(dirs: AppDirs) = File(dir(dirs), "covers-sent.txt")

    /** Everything not sent yet goes (Send reports turned off). */
    fun clear(dirs: AppDirs) {
        dir(dirs).listFiles().orEmpty().forEach { it.deleteRecursively() }
    }

    /** Writes [text] to [f] whole or not at all. */
    fun write(f: File, text: String) {
        f.parentFile?.mkdirs()
        val part = File(f.parentFile, f.name + ".part")
        part.writeText(text)
        if (!part.renameTo(f)) { part.delete(); throw java.io.IOException("Report commit failed") }
    }
}
