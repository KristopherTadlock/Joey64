package com.joeysretro.joey64.linux.shell

import kotlin.math.max

/**
 * Display policy (design section 5): panel size, panel rotation and the
 * logical UI size. The shared UI always sees landscape (or square) logical
 * geometry, as on Android; density is max(1.0, shortSidePx / 480) so a
 * 640x480 panel is 640x480 dp (4 cover columns) and 16:9 panels are about
 * 853x480 dp -- the densities Android's own handhelds run at (decided
 * 2026-12-21, open question 3). Font scale 1.0.
 */
data class ShellDisplay(
    /** Panel pixels, as SDL reports the drawable. */
    val panelWidth: Int,
    val panelHeight: Int,
    /** Degrees the panel is rotated from landscape: 0, 90, 180 or 270. */
    val rotation: Int,
    val density: Float,
) {
    /** Logical (UI) size in pixels: panel size with rotation applied. */
    val logicalWidth: Int get() = if (rotation == 90 || rotation == 270) panelHeight else panelWidth
    val logicalHeight: Int get() = if (rotation == 90 || rotation == 270) panelWidth else panelHeight
    val widthDp: Float get() = logicalWidth / density
    val heightDp: Float get() = logicalHeight / density

    companion object {
        fun of(
            panelWidth: Int,
            panelHeight: Int,
            panelRotation: Int,
            rotationOverride: Int? = null,
            densityOverride: Float? = null,
        ): ShellDisplay {
            val rotation = normalizeRotation(rotationOverride ?: panelRotation)
            val logicalW = if (rotation == 90 || rotation == 270) panelHeight else panelWidth
            val logicalH = if (rotation == 90 || rotation == 270) panelWidth else panelHeight
            val density = densityOverride ?: max(1.0f, minOf(logicalW, logicalH) / 480f)
            return ShellDisplay(panelWidth, panelHeight, rotation, density)
        }

        /** Unknown (-1) and anything not a quarter turn reads as 0. */
        fun normalizeRotation(rotation: Int): Int = when (((rotation % 360) + 360) % 360) {
            90 -> 90
            180 -> 180
            270 -> 270
            else -> 0
        }

        fun fromEnvironment(panelWidth: Int, panelHeight: Int, panelRotation: Int): ShellDisplay = of(
            panelWidth, panelHeight, panelRotation,
            rotationOverride = System.getenv("JOEY64_ROTATION")?.toIntOrNull(),
            densityOverride = System.getenv("JOEY64_DENSITY")?.toFloatOrNull(),
        )
    }
}
