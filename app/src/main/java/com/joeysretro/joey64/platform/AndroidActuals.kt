package com.joeysretro.joey64.platform

import com.joeysretro.joey64.launcher.library.read
import com.joeysretro.joey64.launcher.storage.openChannel
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.net.toUri
import com.joeysretro.joey64.launcher.storage.FileSpace
import com.joeysretro.joey64.launcher.storage.ReadOnlySpace
import com.joeysretro.joey64.launcher.storage.RomFolders
import com.joeysretro.joey64.launcher.storage.TreeRules
import com.joeysretro.joey64.launcher.storage.TreeSpace
import java.io.ByteArrayOutputStream
import java.io.File

/** Android actuals for item 4 seams, wrapping today's code. */
class AndroidAppDirs(context: Context) : AppDirs {
    private val app = context.applicationContext
    override val files: File = app.filesDir
    override val cache: File = app.cacheDir
    override val noBackup: File = app.noBackupFilesDir
    override val sharedPrefs: File = File(app.filesDir.parentFile, "shared_prefs")
    override val databases: File = app.getDatabasePath("library.db").parentFile!!
    override val nativeLibs: File = File(app.applicationInfo.nativeLibraryDir)
}
class AndroidStorage(context: Context) : Storage {
    private val app = context.applicationContext
    override fun isOwn(ref: String) = ref.startsWith("content://")
    override fun space(ref: String, readOnly: Boolean): FileSpace {
        val tree = TreeSpace(app.contentResolver, ref.toUri())
        return if (readOnly) ReadOnlySpace(tree) else tree
    }
    override fun readableNow(ref: String) = RomFolders.readableNow(app, ref.toUri())
    override fun stillReadable(ref: String) = RomFolders.stillReadable(app, ref.toUri())
    override fun displayName(ref: String): String? = runCatching {
        DocumentsContract.getTreeDocumentId(ref.toUri()).substringAfterLast(':').substringAfterLast('/')
            .takeIf { it.isNotEmpty() } }.getOrNull()
    override fun overlaps(a: String, b: String): Boolean {
        val ua = a.toUri(); val ub = b.toUri()
        return TreeRules.overlaps(ua.authority, DocumentsContract.getTreeDocumentId(ua),
            ub.authority, DocumentsContract.getTreeDocumentId(ub))
    }
    override fun childPrefix(ref: String) = "$ref%2F"
    override fun fileRef(ref: String, path: List<String>): String {
        val tree = TreeSpace(app.contentResolver, ref.toUri())
        val docId = DocumentsContract.getTreeDocumentId(ref.toUri()).trimEnd('/') +
            if (path.isEmpty()) "" else "/" + path.joinToString("/")
        return tree.documentUri(docId).toString()
    }
    override fun place(ref: String?): Place {
        val p = com.joeysretro.joey64.saves.SavePlace.placeOf(app, ref?.toUri())
        return Place(p.name, p.free, p.kind.name)
    }
    override fun walkTree(ref: String, maxDepth: Int): List<TreeEntry>? = try {
        val tree = TreeSpace(app.contentResolver, ref.toUri())
        tree.walkOrNull(maxDepth = maxDepth)?.map { (path, e) ->
            TreeEntry(path, tree.documentUri(e.first).toString(), e.second) }
    } catch (e: Exception) { null }
    override fun refAt(ref: String, path: List<String>): String? =
        TreeSpace(app.contentResolver, ref.toUri()).uriOf(path)?.toString()
    override fun spaceAt(folderRef: String, fileRef: String): FileSpace? = try {
        TreeSpace(app.contentResolver, folderRef.toUri(),
            DocumentsContract.getDocumentId(fileRef.toUri()))
    } catch (e: Exception) { null }
    override fun pickedFile(ref: String): Pair<String, Long>? = try {
        app.contentResolver.query(ref.toUri(),
            arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE),
            null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.let { it to if (c.isNull(1)) 0L else c.getLong(1) } else null
        }
    } catch (e: Exception) { null }
    override fun modified(ref: String): Long = try {
        if (ref.startsWith("file:")) super.modified(ref) else
        app.contentResolver.query(ref.toUri(), arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L } ?: 0L
    } catch (e: Exception) { 0L }
    override fun keep(ref: String, write: Boolean) = RomFolders.keep(app, ref.toUri(), write)
    override fun release(ref: String) = RomFolders.release(app, ref.toUri())
    override fun gameFile(arg: String): String? =
        if (arg.startsWith("content://")) arg else null
    override fun openRead(ref: String) = app.contentResolver.openInputStream(ref.toUri())
    override fun openWrite(ref: String) = app.contentResolver.openOutputStream(ref.toUri(), "wt")
    override fun openChannel(ref: String) = app.contentResolver.openChannel(ref.toUri())
    override fun scanTree(ref: String) = AndroidScanTree(app, ref.toUri())
    override suspend fun releaseIfUnused(ref: String) = RomFolders.releaseIfUnused(app, ref)
    override fun folderName(ref: String) =
        com.joeysretro.joey64.launcher.storage.FolderNames.of(app, ref.toUri())
    override fun documentFolders(ref: String): List<String>? = try {
        com.joeysretro.joey64.launcher.library.StartProblems.foldersOf(
            android.provider.DocumentsContract.getDocumentId(ref.toUri()))
    } catch (e: Exception) { null }
    override fun <T : Any> sevenZ(ref: String, take: (String, java.io.InputStream) -> T?) =
        com.joeysretro.joey64.launcher.library.NativeSevenZ.read(app.contentResolver, ref.toUri(), take)
}
class AndroidDeviceInfo(context: Context? = null) : DeviceInfo {
    private val app = context?.applicationContext
    override fun model(): String = Build.MODEL ?: "Android"
    override fun details(): DeviceDetails =
        app?.let { androidDeviceDetails(it) } ?: super.details()
}
class AndroidImageCodec : ImageCodec {
    private fun bytes(src: ImageSource): ByteArray? = runCatching {
        when (src) {
            is ImageSource.OfFile -> src.file.readBytes()
            is ImageSource.OfBytes -> src.bytes
            is ImageSource.OfStream -> src.open()?.use { it.readBytes() }
        } }.getOrNull()
    override fun bounds(src: ImageSource): ImageSize? {
        val b = bytes(src) ?: return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        return if (o.outWidth > 0) ImageSize(o.outWidth, o.outHeight) else null
    }
    private fun bitmap(src: ImageSource, sample: Int): Bitmap? {
        val b = bytes(src) ?: return null
        val o = BitmapFactory.Options().apply { inSampleSize = sample.coerceAtLeast(1) }
        return BitmapFactory.decodeByteArray(b, 0, b.size, o)
    }
    override fun decode(src: ImageSource, sample: Int): ImageBitmap? = bitmap(src, sample)?.asImageBitmap()
    override fun decodeRgba(src: ImageSource, sample: Int): Rgba? {
        val bmp = bitmap(src, sample) ?: return null
        val px = IntArray(bmp.width * bmp.height); bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val out = ByteArray(px.size * 4)
        px.forEachIndexed { i, c ->
            out[i * 4] = (c shr 16).toByte(); out[i * 4 + 1] = (c shr 8).toByte()
            out[i * 4 + 2] = c.toByte(); out[i * 4 + 3] = (c shr 24).toByte()
        }
        return Rgba(bmp.width, bmp.height, out)
    }
    override fun fromRgba(w: Int, h: Int, rgba: ByteArray, offset: Int): ImageBitmap {
        val px = IntArray(w * h)
        for (i in px.indices) {
            val o = offset + i * 4
            px[i] = ((rgba[o + 3].toInt() and 0xff) shl 24) or ((rgba[o].toInt() and 0xff) shl 16) or
                ((rgba[o + 1].toInt() and 0xff) shl 8) or (rgba[o + 2].toInt() and 0xff)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    override fun scale(img: ImageBitmap, w: Int, h: Int): ImageBitmap =
        Bitmap.createScaledBitmap(img.asAndroidBitmap(), w, h, true).asImageBitmap()
    override fun encode(img: ImageBitmap, format: ImageCodec.Format): ByteArray {
        val out = ByteArrayOutputStream()
        when (format) {
            ImageCodec.Format.Jpeg90 -> img.asAndroidBitmap().compress(Bitmap.CompressFormat.JPEG, 90, out)
            ImageCodec.Format.Png -> img.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        return out.toByteArray()
    }
}
