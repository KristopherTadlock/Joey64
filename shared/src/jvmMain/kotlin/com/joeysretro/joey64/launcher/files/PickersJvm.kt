package com.joeysretro.joey64.launcher.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue

/**
 * Item 6 section 7.3: each launch asks the PickerHost to open the shared
 * browser; the result arrives through the same callback, null on B at
 * the top.
 */
@Composable
actual fun rememberFolderPicker(needWrite: Boolean, onResult: (PickedRef?) -> Unit): PickLauncher {
    val host = LocalPickerHost.current
    val current by rememberUpdatedState(onResult)
    return remember(host, needWrite) {
        object : PickLauncher {
            override fun launch(start: String?) {
                if (host == null) current(null)
                else host.pick(PickRequest(PickMode.Folder, needWrite = needWrite, start = start) { current(it) })
            }
        }
    }
}

@Composable
actual fun rememberFilePicker(filter: FileFilter, onResult: (PickedRef?) -> Unit): PickLauncher {
    val host = LocalPickerHost.current
    val current by rememberUpdatedState(onResult)
    return remember(host, filter) {
        object : PickLauncher {
            override fun launch(start: String?) {
                if (host == null) current(null)
                else host.pick(PickRequest(PickMode.File, filter = filter, start = start) { current(it) })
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
    val host = LocalPickerHost.current
    val current by rememberUpdatedState(onResult)
    val name by rememberUpdatedState(suggestedName)
    return remember(host) {
        object : PickLauncher {
            override fun launch(start: String?) {
                if (host == null) current(null)
                else host.pick(
                    PickRequest(PickMode.Save, needWrite = true, suggestedName = name(), start = start) { current(it) },
                )
            }
        }
    }
}
