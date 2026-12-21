package com.joeysretro.joey64.saves

import androidx.compose.ui.graphics.ImageBitmap
import com.joeysretro.joey64.launcher.host.JoeyPlatform
import com.joeysretro.joey64.platform.ImageSource
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.launcher.storage.DataFolders
import com.joeysretro.joey64.launcher.storage.DataKind
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * One game's screenshots in the data folder's screenshots/ (GameStates.screenshot names them "<save name>-yyMMdd-HHmmss.png",
 * "-N" added when two land in one second), for its Screenshots page (approved mockup 2026-11-08). Blocking: call off the main thread.
 */
class GameScreenshots(private val platform: JoeyPlatform, val saveName: String) {
    private val folder = DataFolders.current(platform)
    private val space = folder.space

    data class Shot(val name: String, val size: Long, val takenAt: Long)

    /** Newest first. */
    fun list(): List<Shot> = space.list(listOf(DataKind.Screenshots.dir)).filter { !it.isDir && isShotOf(saveName, it.name) }
        .map { Shot(it.name, it.size, stampOf(saveName, it.name) ?: it.modified) }
        .sortedWith(compareByDescending<Shot> { it.takenAt }.thenByDescending { it.name })

    private fun bytes(name: String): ByteArray? =
        runCatching { space.openRead(listOf(DataKind.Screenshots.dir, name))?.use { it.readBytes() } }.getOrNull()

    /** The picture, shrunk by halves until it's no wider than [maxWidth] (the grid's tiles); its full size as well. */
    fun picture(name: String, maxWidth: Int): Pair<ImageBitmap, Pair<Int, Int>>? {
        val b = bytes(name) ?: return null
        val bounds = platform.codec.bounds(ImageSource.OfBytes(b)) ?: return null
        if (bounds.width <= 0) return null
        var sample = 1
        while (bounds.width / (sample * 2) >= maxWidth) sample *= 2
        val bmp = platform.codec.decode(ImageSource.OfBytes(b), sample) ?: return null
        return bmp to (bounds.width to bounds.height)
    }

    fun delete(name: String): Boolean = space.delete(listOf(DataKind.Screenshots.dir, name)).also { JLog.i(TAG, "deleted screenshot $name: $it") }

    /** The screenshot's stored reference for ShareService.shareDocument: a path in own storage, else the picked folder's document. */
    fun shareRef(name: String): String? = try {
        if (folder.isInternal) File(File(platform.dirs.files, DataKind.Screenshots.dir), name).path
        else folder.treeUri?.let { platform.storage.fileRef(it, listOf(DataKind.Screenshots.dir, name)) }
    } catch (e: IllegalArgumentException) {
        JLog.e(TAG, "can't share $name: $e"); null
    }

    companion object {
        private const val TAG = "Joey64Screenshots"

        /** [fileName] is one of [saveName]'s screenshots (not another game's whose name starts the same). */
        fun isShotOf(saveName: String, fileName: String): Boolean =
            Regex("^" + Regex.escape(saveName) + "-\\d{6}-\\d{6}(-\\d+)?\\.png$").matches(fileName)

        /** When it was taken, from its name (local time); null when the name doesn't say. */
        fun stampOf(saveName: String, fileName: String): Long? {
            if (!isShotOf(saveName, fileName)) return null
            val stamp = fileName.removePrefix("$saveName-").take(13)
            return runCatching { SimpleDateFormat("yyMMdd-HHmmss", Locale.US).apply { isLenient = false }.parse(stamp)?.time }.getOrNull()
        }
    }
}
