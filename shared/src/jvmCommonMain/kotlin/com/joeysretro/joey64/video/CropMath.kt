package com.joeysretro.joey64.video

/** Crop amounts: a value is tenths of a percent of the picture, or a whole percent with %. */
object CropMath {
    fun tenthsOf(value: String): Int {
        val pct = value.endsWith("%")
        val n = value.removeSuffix("%").toIntOrNull() ?: return 0
        return (if (pct) n * 24 else n * 10).coerceIn(0, 640)
    }

    /** A Crop edges value as a whole percent of the picture, for Exact and labels ("8" lines is 3%). */
    fun percentOf(value: String): Int = Math.round(tenthsOf(value) / 24f)
}
