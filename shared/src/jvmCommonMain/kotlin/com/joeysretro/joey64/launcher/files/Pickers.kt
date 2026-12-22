package com.joeysretro.joey64.launcher.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import java.io.File

/**
 * Item 6 section 7.1: the picker seam. Activity-result launchers must be
 * registered during composition, so the seam is three expect composables.
 * Android's actuals are today's DocumentsUI contracts; the JVM's ask the
 * PickerHost (provided by ScreenHost) to open the shared browser.
 */
data class PickedRef(val value: String, val name: String)

/** What a file pick accepts: Android mime types, and extensions for the browser. */
data class FileFilter(val mimes: List<String>, val extensions: Set<String>)

interface PickLauncher {
    /** [start]: a stored ref (a tree URI on Android, a path on Linux), as pickerStart takes today. */
    fun launch(start: String? = null)
}

@Composable
expect fun rememberFolderPicker(needWrite: Boolean, onResult: (PickedRef?) -> Unit): PickLauncher

@Composable
expect fun rememberFilePicker(filter: FileFilter, onResult: (PickedRef?) -> Unit): PickLauncher

@Composable
expect fun rememberSaveFilePicker(mime: String, suggestedName: () -> String, onResult: (PickedRef?) -> Unit): PickLauncher

/** What the browser is picking. */
enum class PickMode { Folder, File, Save }

class PickRequest(
    val mode: PickMode,
    val needWrite: Boolean = false,
    val filter: FileFilter? = null,
    val suggestedName: String? = null,
    val start: String? = null,
    val title: String? = null,
    val onResult: (PickedRef?) -> Unit,
)

/**
 * The host that opens the browser (item 6 section 7.3/7.6): ScreenHost
 * provides it on the JVM; Android never asks it (DocumentsUI instead).
 * [saveCopy] is share-as-save: the browser in save mode, then copy.
 */
interface PickerHost {
    fun pick(request: PickRequest)
    fun saveCopy(file: File, suggestedName: String, onDone: (Boolean) -> Unit)
}

val LocalPickerHost = staticCompositionLocalOf<PickerHost?> { null }

/**
 * The live screen's picker host, for callers outside composition: item
 * 4's Linux share service saves through the browser (item 6 section 7.5).
 */
object PickerHosts {
    @Volatile var current: PickerHost? = null
}
