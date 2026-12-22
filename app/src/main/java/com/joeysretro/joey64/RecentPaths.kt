package com.joeysretro.joey64

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File

/**
 * Android's half of [RecentlyPlayed] (item 14 section 8): the document-URI
 * path helpers and the external files folder. The file itself, its merge
 * and its write are shared code, byte-identical in shape on Linux.
 */
object RecentPaths {
    /**
     * A file path from an external storage document id: "primary:ROMs/n64/x.z64" is
     * /storage/emulated/0/ROMs/n64/x.z64, "<uuid>:ROMs/x.z64" is /storage/<uuid>/ROMs/x.z64. Null for anything else.
     */
    fun pathFromDocumentId(docId: String): String? {
        val colon = docId.indexOf(':')
        if (colon <= 0) return null
        val volume = docId.substring(0, colon)
        // "primary", or a removable volume's id (6439-6232); other ids (msf:, raw:) aren't paths on a volume.
        if (!volume.equals("primary", ignoreCase = true) && !Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}").matches(volume)) return null
        val rest = docId.substring(colon + 1).trimStart('/')
        val root = if (volume.equals("primary", ignoreCase = true)) "/storage/emulated/0" else "/storage/$volume"
        return if (rest.isEmpty()) root else "$root/$rest"
    }

    /** The real path behind [uri], or "" when it can't be told. */
    fun pathOf(uri: Uri): String = when {
        uri.scheme == "file" -> uri.path ?: ""
        uri.authority == "com.android.externalstorage.documents" ->
            (try { DocumentsContract.getDocumentId(uri) } catch (e: Exception) { null })?.let { pathFromDocumentId(it) } ?: ""
        else -> ""
    }

    /** Puts [entry] at the top of the external files folder's recent.json. Blocks: off the main thread. */
    fun record(context: Context, entry: RecentlyPlayed.Entry) {
        val dir: File = context.getExternalFilesDir(null)
            ?: run { JLog.e("Joey64Recent", "recently played: no external files folder"); return }
        RecentlyPlayed.record(dir, entry)
    }
}
