package com.joeysretro.joey64.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.LogSink
import com.joeysretro.joey64.NativeBridge
import com.joeysretro.joey64.controls.InputNames
import com.joeysretro.joey64.launcher.boxart.ScreenScraper
import com.joeysretro.joey64.launcher.library.NativeSevenZReader
import com.joeysretro.joey64.launcher.storage.FileSpace
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Item 4 seams (docs/linux/design/04-platform-actuals.md). */
interface AppDirs {
    val files: File; val cache: File; val noBackup: File
    val sharedPrefs: File; val databases: File; val nativeLibs: File
}
data class SimpleAppDirs(
    override val files: File, override val cache: File, override val noBackup: File,
    override val sharedPrefs: File, override val databases: File, override val nativeLibs: File,
) : AppDirs

enum class PlatformKind { Android, Linux }
data class Place(val name: String, val freeBytes: Long?, val kind: String)

/** One file or folder in a picked tree walk: its path, its own stored ref, and its entry. */
data class TreeEntry(val path: List<String>, val ref: String, val entry: com.joeysretro.joey64.launcher.storage.SpaceEntry)
interface Storage {
    fun isOwn(ref: String): Boolean
    fun space(ref: String, readOnly: Boolean = false): FileSpace
    fun readableNow(ref: String): Boolean
    /** The keep on [ref] is still held (Android: RomFolders.stillReadable, without listing it). */
    fun stillReadable(ref: String): Boolean = readableNow(ref)
    fun displayName(ref: String): String?
    fun overlaps(a: String, b: String): Boolean
    fun childPrefix(ref: String): String
    fun fileRef(ref: String, path: List<String>): String
    fun place(ref: String?): Place
    /** Every file below [ref] to [maxDepth] with each one's own ref; null when the folder can't be read. */
    fun walkTree(ref: String, maxDepth: Int): List<TreeEntry>? = if (!readableNow(ref)) null else try {
        space(ref, readOnly = true).walkPaths(maxDepth = maxDepth)
            .map { (path, entry) -> TreeEntry(path, fileRef(ref, path), entry) }
    } catch (e: Exception) { null }
    /** The stored ref for [path] inside [ref], or null when it isn't there. */
    fun refAt(ref: String, path: List<String>): String? = fileRef(ref, path)
    /** The space rooted at [fileRef] inside [folderRef] (a picked pack folder), or null when it can't be read. */
    fun spaceAt(folderRef: String, fileRef: String): FileSpace? =
        File(fileRef).takeIf { it.isDirectory }?.let { com.joeysretro.joey64.launcher.storage.DirSpace(it) }
    /** A picked file's display name and size, or null when it can't be read. */
    fun pickedFile(ref: String): Pair<String, Long>? =
        File(ref).takeIf { it.isFile }?.let { it.name to it.length() }
    /** The picked file [ref]'s last change (ms), 0 when it can't be told. */
    fun modified(ref: String): Long = try {
        if (ref.startsWith("file:")) File(java.net.URI(ref)).takeIf { it.isFile }?.lastModified() ?: 0L
        else File(ref).takeIf { it.isFile }?.lastModified() ?: 0L
    } catch (e: Exception) { 0L }
    fun keep(ref: String, write: Boolean) {}
    fun release(ref: String) {}
    fun gameFile(arg: String): String?
    /** Open the file [ref] names for reading (a document URI on Android, a path on Linux). */
    fun openRead(ref: String): InputStream? = File(ref).takeIf { it.isFile }?.inputStream()
    /** Open the file [ref] names for writing, truncating it (a document URI on Android, a path on Linux). */
    fun openWrite(ref: String): java.io.OutputStream? = try {
        val f = if (ref.startsWith("file:")) File(java.net.URI(ref)) else File(ref)
        f.parentFile?.mkdirs(); f.outputStream()
    } catch (e: Exception) { null }
    /** The file [ref] names as a seekable channel the caller closes, or null where there is none. */
    fun openChannel(ref: String): java.nio.channels.SeekableByteChannel? =
        File(ref).takeIf { it.isFile }?.let { java.io.FileInputStream(it).channel }
    /** [openChannel] for [block] only. */
    fun <T> withChannel(ref: String, block: (java.nio.channels.SeekableByteChannel) -> T): T {
        val ch = openChannel(ref) ?: throw java.io.IOException("no file for $ref")
        return ch.use(block)
    }
    /** The picked folder [ref] as a scan tree (item 7 section 5.1); null where this platform can't list it. */
    fun scanTree(ref: String): com.joeysretro.joey64.launcher.library.ScanTree? =
        com.joeysretro.joey64.launcher.library.PathScanTree(File(ref))
    /** Releases [ref]'s keep when no folder list uses it any more (Android: RomFolders.releaseIfUnused). */
    suspend fun releaseIfUnused(ref: String) {}
    /** How the picked folder [ref] is named to the player ("SD card", "ROMs", "n64"). */
    fun folderName(ref: String): com.joeysretro.joey64.launcher.storage.FolderName =
        com.joeysretro.joey64.launcher.storage.FolderName(place(ref).name, ref.trim('/').split('/').filter { it.isNotEmpty() }.takeLast(2))
    /** The folders a file [ref] sits in, for the won't-start Details; null where it can't be told. */
    fun documentFolders(ref: String): List<String>? =
        com.joeysretro.joey64.launcher.library.StartProblems.foldersOf(ref)
    /** The native 7z reader over [ref] (item 7 section 5.2): Unavailable where there is none, and the caller reads it in Java. */
    fun <T : Any> sevenZ(ref: String, take: (String, InputStream) -> T?):
        com.joeysretro.joey64.launcher.library.NativeSevenZ.Outcome<T> =
        com.joeysretro.joey64.launcher.library.NativeSevenZ.decode(
            { com.joeysretro.joey64.launcher.library.NativeSevenZ.Opened(
                com.joeysretro.joey64.launcher.library.NativeSevenZ.openPath(ref)) }, take)
}
interface CredentialStore { fun seal(plain: ByteArray): String; fun open(sealed: String): ByteArray? }

/** Shared sealed format: version | 12-byte IV | ciphertext+tag, base64 no-wrap. */
class GcmBox(private val version: Byte, private val key: () -> SecretKey) : CredentialStore {
    override fun seal(plain: ByteArray): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key())
        val iv = c.iv; require(iv.size == 12)
        val body = c.doFinal(plain)
        return Base64.getEncoder().encodeToString(byteArrayOf(version) + iv + body)
    }
    override fun open(sealed: String): ByteArray? = try {
        val raw = Base64.getDecoder().decode(sealed)
        require(raw.size > 13 && raw[0] == version)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 1, 12))
        c.doFinal(raw, 13, raw.size - 13)
    } catch (e: Exception) { JLog.w("CredentialStore", "stored sign-in can't be read: $e"); null }
}

data class BuildInfo(
    val play: Boolean, val debug: Boolean, val versionName: String, val versionCode: Int,
    val gitCommit: String, val gitDirty: Boolean, val buildTime: Long,
    val translations: List<String>, val ssDevId: String, val ssDevPassword: String, val platform: String,
    /** Android API level (driver minApi checks); 0 where there is none. */
    val sdkInt: Int = 0,
    /** Item 12 section 8: the update check's release feed. Android's repo; Linux tarball
     *  builds point it at the fork's releases, which carry the Linux tarballs. */
    val updateFeed: String = "https://api.github.com/repos/JoeysRetroHandhelds/joey64",
)
interface DeviceInfo {
    fun model(): String
    /** Item 12 section 1: the full device block (reports, netplay, RA User-Agent). */
    fun details(): DeviceDetails = DeviceDetails(model = model())
}

data class ImageSize(val width: Int, val height: Int)
class Rgba(val width: Int, val height: Int, val pixels: ByteArray)
sealed interface ImageSource {
    class OfFile(val file: File) : ImageSource
    class OfBytes(val bytes: ByteArray) : ImageSource
    class OfStream(val open: () -> InputStream?) : ImageSource
}
interface ImageCodec {
    enum class Format { Jpeg90, Png }
    fun bounds(src: ImageSource): ImageSize?
    fun decode(src: ImageSource, sample: Int = 1): ImageBitmap?
    fun decodeRgba(src: ImageSource, sample: Int = 1): Rgba?
    fun fromRgba(w: Int, h: Int, rgba: ByteArray, offset: Int = 0): ImageBitmap
    fun scale(img: ImageBitmap, w: Int, h: Int): ImageBitmap
    fun encode(img: ImageBitmap, format: Format): ByteArray
}

/** Per-platform values (design §7): Linux flat key = Android key + _linux; JSON under "linux". */
object PlatformValues {
    fun flatKey(androidKey: String, kind: PlatformKind) =
        if (kind == PlatformKind.Linux) androidKey + "_linux" else androidKey
    /** Split [o] into (own view without other platform's part, other platform's part or null). */
    fun split(o: JSONObject, kind: PlatformKind): Pair<JSONObject, JSONObject?> {
        val copy = JSONObject(o.toString())
        return if (kind == PlatformKind.Android) {
            val other = copy.optJSONObject("linux"); copy.remove("linux"); copy to other
        } else {
            // Linux own values live under "linux"; Android's are the rest.
            val own = copy.optJSONObject("linux") ?: JSONObject()
            copy.remove("linux"); own to copy
        }
    }
    /** Merge own values with the other platform's preserved part. */
    fun merge(own: JSONObject, other: JSONObject?, kind: PlatformKind): JSONObject {
        val out = JSONObject(own.toString())
        if (kind == PlatformKind.Android) {
            if (other != null && other.length() > 0) out.put("linux", JSONObject(other.toString()))
        } else {
            val android = other?.let { JSONObject(it.toString()) } ?: JSONObject()
            if (out.length() > 0) android.put("linux", out)
            return android
        }
        return out
    }
    /** Preserve other platform's part from [existing] while writing [own]. */
    fun preserving(own: JSONObject, existing: JSONObject?, kind: PlatformKind): JSONObject =
        merge(own, existing?.let { split(it, kind).second }, kind)
    fun validLinuxFolders(list: List<String>): Boolean =
        list.size <= 512 && list.all { it.startsWith("/") && it.split('/').none { s -> s == ".." } }
    fun validAndroidFolders(list: List<String>): Boolean =
        list.size <= 512 && list.all { it.startsWith("content://") }
}

fun damagedPreferencesHandler(what: String): ReplaceFileCorruptionHandler<Preferences> =
    ReplaceFileCorruptionHandler {
        JLog.e("Joey64Settings", "$what were damaged: starting from empty ($it)"); emptyPreferences()
    }

/** One DataStore per file per process, at files/datastore/<name>.preferences_pb on both platforms. */
object PlatformStores {
    private val stores = mutableMapOf<String, DataStore<Preferences>>()
    @Synchronized fun get(dirs: AppDirs, name: String, what: String = name): DataStore<Preferences> {
        val file = File(dirs.files, "datastore/$name.preferences_pb")
        return stores.getOrPut(file.absolutePath) {
            file.parentFile?.mkdirs()
            PreferenceDataStoreFactory.create(corruptionHandler = damagedPreferencesHandler(what)) { file }
        }
    }
    fun file(dirs: AppDirs, name: String) = File(dirs.files, "datastore/$name.preferences_pb")
}

class NativeLogSink(private val fallback: LogSink, private val hostReady: () -> Boolean) : LogSink {
    override fun line(prio: Int, tag: String, msg: String) {
        if (!hostReady()) { fallback.line(prio, tag, msg); return }
        try { NativeBridge.log(prio, tag, msg) } catch (e: LinkageError) { fallback.line(prio, tag, msg) }
    }
}

object LogSessions {
    const val KEEP = 20
    fun sessionName(now: Date, pid: Long): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now) + "-" + pid
    fun prune(dir: File, keep: Int = KEEP) {
        val sessions = dir.listFiles().orEmpty().filter { it.isFile }
            .groupBy { it.name.split('-').take(3).joinToString("-") }.toSortedMap()
        val drop = sessions.size - (keep - 1)
        if (drop > 0) sessions.values.take(drop).flatten().forEach { it.delete() }
    }
    fun open(dir: File, session: String) {
        dir.mkdirs(); prune(dir)
        try { NativeBridge.openLog(File(dir, "$session-app.log").absolutePath) } catch (e: LinkageError) {}
    }
}

/** About › Share logs: the session logs zipped for sharing (Android's LogFiles.zipTo, shared). */
object LogZip {
    private const val ZIP_KEEP_MS = 24 * 60 * 60 * 1000L
    private const val PART_STALE_MS = 10 * 60 * 1000L
    fun sessionCount(filesDir: File): Int =
        File(filesDir, "logs").listFiles().orEmpty().count { it.name.endsWith("-app.log") }
    fun zip(filesDir: File, cacheDir: File, now: Long = System.currentTimeMillis()): File =
        zipTo(File(cacheDir, "share"), File(filesDir, "logs").apply { mkdirs() }, now)
    fun zipTo(share: File, logs: File, now: Long): File {
        share.mkdirs()
        share.listFiles().orEmpty()
            .filter { it.name.startsWith("joey64-logs") && now - it.lastModified() > (if (it.name.endsWith(".part")) PART_STALE_MS else ZIP_KEEP_MS) }
            .forEach { it.delete() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))
        var out = File(share, "joey64-logs-$stamp.zip")
        var n = 2
        while (out.exists() || !File(share, out.name + ".part").createNewFile()) out = File(share, "joey64-logs-$stamp-${n++}.zip")
        val part = File(share, out.name + ".part")
        java.util.zip.ZipOutputStream(part.outputStream()).use { z ->
            logs.listFiles().orEmpty().filter { it.isFile }.sortedBy { it.name }.forEach { f ->
                val input = try { f.inputStream() } catch (e: java.io.FileNotFoundException) { return@forEach }
                z.putNextEntry(java.util.zip.ZipEntry("logs/${f.name}"))
                input.use { it.copyTo(z) }
                z.closeEntry()
            }
        }
        if (!part.renameTo(out)) { part.delete(); throw java.io.IOException("can't name the log zip ${out.name}") }
        return out
    }
}

class PlatformParts(
    val kind: PlatformKind,
    val dirs: AppDirs,
    val storage: Storage,
    val credentials: CredentialStore,
    val buildInfo: BuildInfo,
    val deviceInfo: DeviceInfo,
    val imageCodec: ImageCodec,
    val assets: BundledAssets,
    val clipboard: Clipboard,
    val share: ShareService,
    val urlOpener: UrlOpener,
    val logSink: LogSink,
    val platformName: (Int) -> String,
    val installResources: () -> Unit = {},
    val sevenZReader: ((File, (String, InputStream) -> String?) -> NativeSevenZReader.Outcome<String?>)? = null,
    /** Decoded-cover cache budget in bytes: Android heap/8, Linux the tier's size (item 7 section 6). */
    val imageBudget: Long = 32L * 1024 * 1024,
    /** Named key-value stores (item 12: the shared online code's prefs). */
    val kvFactory: (String) -> KeyValueStore = { error("no key-value store installed") },
)

object Platform {
    @Volatile var parts: PlatformParts? = null; private set
    val kind: PlatformKind get() = parts?.kind ?: PlatformKind.Android
    val buildInfo: BuildInfo? get() = parts?.buildInfo
    @Synchronized fun install(p: PlatformParts) {
        parts = p
        JLog.sink = p.logSink
        p.installResources()
        InputNames.platformName = p.platformName
        ScreenScraper.scrambledDevId = p.buildInfo.ssDevId
        ScreenScraper.scrambledDevPassword = p.buildInfo.ssDevPassword
        ScreenScraper.versionName = p.buildInfo.versionName
        if (p.sevenZReader != null) NativeSevenZReader.reader = p.sevenZReader
    }
}
