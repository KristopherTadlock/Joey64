package com.joeysretro.joey64.launcher.library

/** What a library scan did (LibraryScanner's result, shared for the reports record). */
data class ScanResult(
    val folders: Int,
    val foldersSkipped: Int,
    val files: Int,
    val read: Int,
    val notRoms: Int,
    val unchanged: Int,
    val gone: Int,
    /** Files read at once. */
    val threads: Int,
    val failed: Int,
    val headers: Int = 0,
    val games: Int,
    val listMillis: Long,
    val readMillis: Long,
)
