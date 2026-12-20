package com.joeysretro.joey64.launcher.storage

/** Save file naming shared by the sync, backup and move code. */
object SaveNames {
    /** Transfer Pak Game Boy save copies live in saves/transferpak/. */
    const val COPY_DIR = "transferpak"
    const val PORTS = "ports.txt"

    /** [name]'s path in saves/: a Transfer Pak copy is in a folder of its own ("transferpak/<game>.srm"). */
    fun savePath(name: String): List<String> = listOf(DataKind.Saves.dir) + name.split('/')

    /**
     * A game's save files in `saves/`: its save RAM, and for a 64DD disk the core's disk save
     * ("<save name>.ndd.disk_save", 2026-11-07).
     */
    fun names(saveName: String) = listOf("$saveName.srm", "$saveName.ndd.disk_save", "$saveName.d64.disk_save")
}
