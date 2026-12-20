package com.joeysretro.joey64.controls

/** A Game Boy game or save: its document [uri] (as a string, how PlayerSetup keeps it) and file [name]. */
data class GbFound(val uri: String, val name: String)
