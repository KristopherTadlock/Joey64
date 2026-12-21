package com.joeysretro.joey64.launcher.storage

import com.joeysretro.joey64.launcher.text.strText
import com.joeysretro.joey64.Str
import android.content.Context
import android.net.Uri
import android.os.storage.StorageManager
import android.provider.DocumentsContract

object FolderNames {
    fun of(context: Context, tree: Uri): FolderName {
        val docId = DocumentsContract.getTreeDocumentId(tree)
        val path = docId.substringAfter(':', "").split('/').filter { it.isNotEmpty() }
        val (place, kind) = placeName(context, docId.substringBefore(':'))
        return FolderName(place, path, kind)
    }

    private fun placeName(context: Context, volume: String): Pair<String, PlaceKind> {
        if (volume == RomFolderRules.PRIMARY) return context.strText(Str.storage_internal) to PlaceKind.Internal
        val sm = context.getSystemService(StorageManager::class.java)
        val named = sm?.storageVolumes?.firstOrNull { it.uuid.equals(volume, ignoreCase = true) }?.getDescription(context)
            ?: return context.strText(Str.storage_sd_card) to PlaceKind.SdCard
        // Android's own name for an unnamed card ("SD card") reads "on the SD card", as drawn.
        return named to (if (named.equals("SD card", ignoreCase = true)) PlaceKind.SdCard else PlaceKind.Named)
    }
}
