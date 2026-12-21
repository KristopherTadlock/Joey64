package com.joeysretro.joey64.linux.host

import com.joeysretro.joey64.launcher.library.NativeSevenZ
import com.joeysretro.joey64.launcher.library.NativeSevenZReader
import java.io.File
import java.io.InputStream

/**
 * Linux's 7z opener (design 02 section 8): plain paths through the shared [NativeSevenZ] decode
 * loop. [install] is called by the shell at startup; with no libjoey64sevenz.so on
 * java.library.path every read is Unavailable and the Java reader takes over, as on Android.
 */
object LinuxSevenZ {
    fun <T : Any> read(file: File, take: (String, InputStream) -> T?): NativeSevenZ.Outcome<T> =
        NativeSevenZ.decode({ NativeSevenZ.Opened(NativeSevenZ.openPath(file.path)) }, take)

    fun reader(): (File, (String, InputStream) -> String?) -> NativeSevenZReader.Outcome<String?> =
        { file, take ->
            when (val o = read(file, take)) {
                is NativeSevenZ.Outcome.Read -> NativeSevenZReader.Outcome.Read(o.value)
                is NativeSevenZ.Outcome.Unavailable -> NativeSevenZReader.Outcome.Unavailable(o.why)
            }
        }

    fun install() {
        NativeSevenZReader.reader = { file, take ->
            when (val o = read(file, take)) {
                is NativeSevenZ.Outcome.Read -> NativeSevenZReader.Outcome.Read(o.value)
                is NativeSevenZ.Outcome.Unavailable -> NativeSevenZReader.Outcome.Unavailable(o.why)
            }
        }
    }
}
