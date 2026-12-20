package com.joeysretro.joey64.launcher.library

import java.io.File
import java.io.InputStream

/**
 * The platform's native 7z reader, when it has one (Android: 7-Zip's C decoder
 * through JNI). Shared code offers each entry of a 7z file to `take` through
 * [read]; [Outcome.Unavailable] means the caller reads it with the Java
 * reader instead, exactly as a build without the native library does. The
 * shell installs its reader at startup (AndroidShell.install); with none
 * installed every read is Unavailable.
 */
object NativeSevenZReader {
    sealed class Outcome<out T> {
        data class Read<T>(val value: T?) : Outcome<T>()
        data class Unavailable(val why: String) : Outcome<Nothing>()
    }

    /** Installed by the platform shell; null where there is no native reader. */
    @Volatile var reader: ((File, (String, InputStream) -> String?) -> Outcome<String?>)? = null

    fun read(file: File, take: (String, InputStream) -> String?): Outcome<String?> =
        reader?.invoke(file, take) ?: Outcome.Unavailable("no native reader")
}
