package com.joeysretro.joey64.saves

import com.joeysretro.joey64.launcher.text.strText
import com.joeysretro.joey64.Str
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.launcher.storage.FolderNames
import com.joeysretro.joey64.launcher.storage.PlaceKind

/** Where a write goes on Android and how much room it has ([NoSpace], shared, says the rest). */
object SavePlace {
    /** Where a write went and how much room it has; [free] null when Android doesn't say. */
    class Place(val name: String, val free: Long?, val kind: PlaceKind = PlaceKind.Named)

    /** Joey64's own storage (the app's files), or the volume a picked data folder is on. */
    fun placeOf(context: Context, tree: Uri?): Place {
        if (tree == null) return Place(context.strText(Str.storage_internal), freeAt(context.filesDir.path), PlaceKind.Internal)
        val name = try { FolderNames.of(context, tree) } catch (e: Exception) { null }
        val volume = try { DocumentsContract.getTreeDocumentId(tree).substringBefore(':') } catch (e: Exception) { null }
        return Place(name?.place ?: context.strText(Str.storage_picked_folder), volume?.let { freeOnVolume(context, it) }, name?.kind ?: PlaceKind.Named)
    }

    private fun freeOnVolume(context: Context, volume: String): Long? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val sm = context.getSystemService(StorageManager::class.java) ?: return null
        val v = sm.storageVolumes.firstOrNull { if (volume == "primary") it.isPrimary else it.uuid.equals(volume, ignoreCase = true) } ?: return null
        return v.directory?.path?.let { freeAt(it) }
    }

    private fun freeAt(path: String): Long? = try { StatFs(path).availableBytes } catch (e: Exception) {
        JLog.w("Joey64NoSpace", "can't read the free space at $path: $e"); null
    }
}
