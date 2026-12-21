package com.joeysretro.joey64.launcher.storage

/**
 * The data Joey64 keeps, one subfolder each in the data folder (plan: Storage). [hiddenFromGallery]
 * folders get a `.nomedia` file, so covers and texture PNGs stay out of the photo gallery;
 * screenshots stay visible there.
 */
enum class DataKind(val dir: String, val hiddenFromGallery: Boolean = false) {
    Saves("saves"),
    States("states"),
    Screenshots("screenshots"),
    Textures("textures", hiddenFromGallery = true),
    Cheats("cheats", hiddenFromGallery = true),
    BoxArt("boxart", hiddenFromGallery = true),
    /** Save RAM backups (Settings › Saves › Back up saves). */
    Backups("backups", hiddenFromGallery = true),
    /** BIOS files (the 64DD IPLs, BiosImport / BiosSync). */
    Bios("bios", hiddenFromGallery = true),
    ;

    companion object {
        const val NO_MEDIA = ".nomedia"
        /** The host's state ring, under states/: never moved with the player's data. */
        val RING = listOf("states", "ring")
    }
}
