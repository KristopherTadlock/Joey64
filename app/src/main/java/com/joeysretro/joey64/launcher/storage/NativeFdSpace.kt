package com.joeysretro.joey64.launcher.storage

import android.os.ParcelFileDescriptor
import java.io.File

/**
 * A [FileSpace] that can also hand native code a file descriptor, as PPSSPP does on Play:
 * Kotlin opens the file through the folder the user picked, and the core reads and writes
 * the descriptor directly. [mode] is "r", "w" (truncate), or "rw". Missing parent folders
 * are created for writes. The caller either closes it, or calls detachFd() and hands the
 * raw fd (and its ownership) to native code.
 *
 * Separate from [FileSpace] because ParcelFileDescriptor is Android's: the shared storage
 * code (docs/linux-port-design.md section 4.4, seam 1) names paths and streams only, and
 * each platform's descriptor hand-off stays in its own shell. [DirSpace] is plain files, so
 * its descriptor is opened here rather than in FileSpace.kt.
 */
interface NativeFdSpace {
    fun openFd(path: List<String>, mode: String): ParcelFileDescriptor?
}

/** A descriptor for [path] in this space, or null where the space cannot give one. */
fun FileSpace.openFd(path: List<String>, mode: String): ParcelFileDescriptor? = when (this) {
    is ReadOnlySpace ->
        if (mode == "r") inner.openFd(path, mode)
        else throw UnsupportedOperationException("read-only: ${path.joinToString("/")}")
    is NativeFdSpace -> openFd(path, mode)
    is DirSpace -> {
        val f = path.fold(root) { file, seg -> File(file, seg) }
        if (mode != "r") f.parentFile?.mkdirs()
        if (mode == "r" && !f.isFile) null
        else ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(mode))
    }
    else -> null
}
