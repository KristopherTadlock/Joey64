package com.joeysretro.joey64.launcher.files

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import com.joeysretro.joey64.launcher.screens.pickerStart

/**
 * Item 6 section 7.1: today's DocumentsUI contracts behind the seam.
 * The callbacks get PickedRef(uri.toString(), "") and the call site turns
 * it back into the Uri it uses today, so every Android call site behaves
 * as now. needWrite changes nothing on Android: grants stay with each
 * call site's existing RomFolders.keep(..., write) call.
 */
@Composable
actual fun rememberFolderPicker(needWrite: Boolean, onResult: (PickedRef?) -> Unit): PickLauncher {
    val current by rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        current(uri?.let { PickedRef(it.toString(), "") })
    }
    return remember(launcher) {
        object : PickLauncher {
            override fun launch(start: String?) {
                // A stored tree ref goes through pickerStart (a document
                // URI); an already-document URI (initialPickerUri) passes.
                val uri = when {
                    start.isNullOrBlank() -> null
                    "/tree/" in start -> pickerStart(start)
                    else -> Uri.parse(start)
                }
                launcher.launch(uri)
            }
        }
    }
}

@Composable
actual fun rememberFilePicker(filter: FileFilter, onResult: (PickedRef?) -> Unit): PickLauncher {
    val current by rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        current(uri?.let { PickedRef(it.toString(), "") })
    }
    return remember(launcher, filter) {
        object : PickLauncher {
            override fun launch(start: String?) {
                launcher.launch(filter.mimes.toTypedArray())
            }
        }
    }
}

@Composable
actual fun rememberSaveFilePicker(
    mime: String,
    suggestedName: () -> String,
    onResult: (PickedRef?) -> Unit,
): PickLauncher {
    val current by rememberUpdatedState(onResult)
    val name by rememberUpdatedState(suggestedName)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) { uri ->
        current(uri?.let { PickedRef(it.toString(), "") })
    }
    return remember(launcher) {
        object : PickLauncher {
            override fun launch(start: String?) {
                launcher.launch(name())
            }
        }
    }
}
