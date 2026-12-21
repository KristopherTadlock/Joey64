package com.joeysretro.joey64.video

import android.content.Context
import java.io.File

/** The bundled core (as MainActivity finds it; older test builds carry it under upstream's file names). */
fun TexBuild.corePath(context: Context): String = corePath(
    listOf("libjoey64_libretro_android.so", "libmupen64plus_next_libretro_android.so", "mupen64plus_next_libretro_android.so")
        .map { File(context.applicationInfo.nativeLibraryDir, it) })
