package com.joeysretro.joey64.platform

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.LogSink
import com.joeysretro.joey64.launcher.storage.DirSpace
import com.joeysretro.joey64.launcher.storage.FileSpace
import com.joeysretro.joey64.launcher.storage.SpaceEntry
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.spec.SecretKeySpec

// ---- App dirs (design §2) ----
object JvmAppDirs {
    fun resolve(args: Array<String> = emptyArray(), env: Map<String, String> = System.getenv(),
                installLibs: File = File("lib")): SimpleAppDirs {
        val homeArg = args.toList().zipWithNext().firstOrNull { it.first == "--home" }?.second
            ?: args.firstOrNull { it.startsWith("--home=") }?.substringAfter('=')
        val explicit = homeArg ?: env["JOEY64_HOME"]?.takeIf { it.isNotBlank() }
        val root = when {
            explicit != null -> File(explicit)
            !env["XDG_DATA_HOME"].isNullOrBlank() -> File(env["XDG_DATA_HOME"], "joey64")
            else -> File(env["HOME"] ?: System.getProperty("user.home"), ".local/share/joey64")
        }
        val cache = when {
            explicit != null -> File(root, "cache")
            !env["XDG_CACHE_HOME"].isNullOrBlank() -> File(env["XDG_CACHE_HOME"], "joey64")
            else -> File(env["HOME"] ?: System.getProperty("user.home"), ".cache/joey64")
        }
        return SimpleAppDirs(File(root, "files"), cache, File(root, "no_backup"),
            File(root, "shared_prefs"), File(root, "databases"), installLibs)
    }
    /** Create layout 0700 where POSIX allows; probe writability. Throws naming the path. */
    fun prepare(dirs: AppDirs) {
        val root = dirs.files.parentFile
        for (d in listOf(root, dirs.files, dirs.cache, dirs.noBackup, dirs.sharedPrefs, dirs.databases))
            if (d != null && !d.exists() && !d.mkdirs() && !d.exists())
                throw IllegalStateException("Joey64 cannot create its data folder: ${d.absolutePath}")
        runCatching { Files.setPosixFilePermissions(root.toPath(), PosixFilePermissions.fromString("rwx------")) }
        val probe = File(dirs.files, ".write-probe")
        try { probe.writeText("ok"); probe.delete() }
        catch (e: Exception) { throw IllegalStateException("Joey64 data folder is not writable: ${dirs.files.absolutePath} ($e)") }
    }
}

// ---- SharedPreferences XML (design §3) ----
object SharedPrefsXml {
    const val MAX_BYTES = 4 * 1024 * 1024
    fun write(map: Map<String, Any?>): String {
        val sb = StringBuilder("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n")
        for ((k, v) in map) {
            val name = esc(k)
            when (v) {
                null -> sb.append("    <null name=\"$name\" />\n")
                is String -> sb.append("    <string name=\"$name\">${esc(v)}</string>\n")
                is Boolean -> sb.append("    <boolean name=\"$name\" value=\"$v\" />\n")
                is Int -> sb.append("    <int name=\"$name\" value=\"$v\" />\n")
                is Long -> sb.append("    <long name=\"$name\" value=\"$v\" />\n")
                is Float -> sb.append("    <float name=\"$name\" value=\"${v}\" />\n")
                is Set<*> -> { sb.append("    <set name=\"$name\">")
                    for (e in v) sb.append("<string>${esc(e.toString())}</string>")
                    sb.append("</set>\n") }
                else -> throw IllegalArgumentException("unsupported prefs type ${v.javaClass}")
            }
        }
        return sb.append("</map>\n").toString()
    }
    private fun esc(s: String): String = buildString {
        for (c in s) when (c) {
            '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;")
            '"' -> append("&quot;"); '\'' -> append("&apos;")
            else -> if (c.code < 0x20 && c != '\n' && c != '\t' && c != '\r') append("&#${c.code};") else append(c)
        }
    }
    private fun unesc(s: String): String {
        val out = StringBuilder(); var i = 0
        while (i < s.length) {
            if (s[i] == '&') {
                val end = s.indexOf(';', i); require(end > i) { "bad entity" }
                when (val e = s.substring(i + 1, end)) {
                    "amp" -> out.append('&'); "lt" -> out.append('<'); "gt" -> out.append('>')
                    "quot" -> out.append('"'); "apos" -> out.append('\'')
                    else -> {
                        require(e.startsWith("#")) { "unknown entity $e" }
                        val code = if (e.startsWith("#x") || e.startsWith("#X")) e.drop(2).toInt(16) else e.drop(1).toInt()
                        out.appendCodePoint(code)
                    }
                }; i = end + 1
            } else { out.append(s[i]); i++ }
        }
        return out.toString()
    }
    /** Strict purpose-built parser for Android's format; throws on anything else. */
    fun parse(text: String): Map<String, Any?> {
        require(text.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "prefs too large" }
        val out = LinkedHashMap<String, Any?>()
        var i = 0
        fun skipWs() { while (i < text.length && text[i].isWhitespace()) i++ }
        fun expect(s: String) { skipWs(); require(text.startsWith(s, i)) { "expected $s at $i" }; i += s.length }
        fun attr(tag: String, name: String): String? =
            Regex("""\b$name\s*=\s*(?:"([^"]*)"|'([^']*)')""").find(tag)?.let { unesc(it.groupValues[1].ifEmpty { it.groupValues[2] }) }
        skipWs()
        if (text.startsWith("<?xml", i)) { val e = text.indexOf("?>", i); require(e >= 0); i = e + 2 }
        expect("<map"); run { val e = text.indexOf('>', i); require(e >= 0); i = e + 1 }
        while (true) {
            skipWs()
            if (text.startsWith("</map>", i)) { i += 6; break }
            require(i < text.length && text[i] == '<') { "expected element at $i" }
            val tagEnd = text.indexOf('>', i); require(tagEnd >= 0)
            val tag = text.substring(i + 1, tagEnd); val selfClose = tag.endsWith("/")
            val name = attr(tag, "name") ?: throw IllegalArgumentException("no name in <$tag>")
            val kind = tag.trim().split(Regex("\\s+"))[0].removeSuffix("/")
            i = tagEnd + 1
            when (kind) {
                "null" -> { /* absent */ }
                "string" -> { val e = text.indexOf("</string>", i); require(e >= 0)
                    out[name] = unesc(text.substring(i, e)); i = e + 9 }
                "boolean" -> out[name] = attr(tag, "value")?.toBooleanStrictOrNull() ?: throw IllegalArgumentException("boolean")
                "int" -> out[name] = attr(tag, "value")?.toIntOrNull() ?: throw IllegalArgumentException("int")
                "long" -> out[name] = attr(tag, "value")?.toLongOrNull() ?: throw IllegalArgumentException("long")
                "float" -> out[name] = attr(tag, "value")?.toFloatOrNull() ?: throw IllegalArgumentException("float")
                "set" -> {
                    val set = LinkedHashSet<String>()
                    if (!selfClose) while (true) {
                        skipWs()
                        if (text.startsWith("</set>", i)) { i += 6; break }
                        expect("<string"); val e = text.indexOf('>', i); require(e >= 0); i = e + 1
                        val c = text.indexOf("</string>", i); require(c >= 0)
                        set += unesc(text.substring(i, c)); i = c + 9
                    }
                    out[name] = set
                }
                else -> throw IllegalArgumentException("unknown element $kind")
            }
        }
        skipWs(); require(i >= text.length) { "trailing content" }
        return out
    }
}

class JvmKeyValueStore(private val dir: File, private val name: String) : KeyValueStore {
    private val file = File(dir, "$name.xml")
    private val lock = Any()
    @Volatile private var map: MutableMap<String, Any?>? = null
    private fun load(): MutableMap<String, Any?> {
        map?.let { return it }
        synchronized(lock) {
            map?.let { return it }
            val bak = File(dir, "$name.xml.bak")
            if (bak.exists()) { file.delete(); bak.renameTo(file) } // cut write: .bak is good copy
            val loaded = try {
                if (file.isFile) {
                    require(file.length() <= SharedPrefsXml.MAX_BYTES)
                    SharedPrefsXml.parse(file.readText(Charsets.UTF_8)).toMutableMap()
                } else mutableMapOf()
            } catch (e: Exception) {
                JLog.w("JvmKeyValueStore", "$name.xml damaged, starting empty: $e")
                runCatching { file.renameTo(File(dir, "$name.xml.damaged")) }
                mutableMapOf()
            }
            map = loaded; return loaded
        }
    }
    @Suppress("UNCHECKED_CAST")
    private fun <T> get(key: String, default: T, cls: Class<*>): T {
        val v = load()[key] ?: return default
        if (!cls.isInstance(v)) throw ClassCastException("$key is ${v.javaClass.simpleName}, not ${cls.simpleName}")
        return v as T
    }
    override fun getString(key: String, default: String?) = get(key, default, String::class.java)
    override fun getBoolean(key: String, default: Boolean) = get(key, default, Boolean::class.javaObjectType)
    override fun getInt(key: String, default: Int) = get(key, default, Int::class.javaObjectType)
    override fun getLong(key: String, default: Long) = get(key, default, Long::class.javaObjectType)
    override fun getFloat(key: String, default: Float) = get(key, default, Float::class.javaObjectType)
    override fun getStringSet(key: String, default: Set<String>?): Set<String>? {
        val v = load()[key] ?: return default
        if (v !is Set<*>) throw ClassCastException("$key is not a set")
        @Suppress("UNCHECKED_CAST") return LinkedHashSet(v as Set<String>)
    }
    override fun contains(key: String) = load().containsKey(key)
    override fun all(): Map<String, Any?> = synchronized(lock) { LinkedHashMap(load()) }

    private fun writeToDisk(snapshot: Map<String, Any?>): Boolean = synchronized(writeLock) { try {
        dir.mkdirs()
        val bak = File(dir, "$name.xml.bak")
        if (file.exists()) { bak.delete(); if (!file.renameTo(bak)) throw java.io.IOException("rename to .bak") }
        FileOutputStream(file).use { it.write(SharedPrefsXml.write(snapshot).toByteArray(Charsets.UTF_8)); it.fd.sync() }
        syncDir(dir); bak.delete(); syncDir(dir); true
    } catch (e: Exception) { JLog.w("JvmKeyValueStore", "write $name failed: $e"); false } }

    override fun edit(): KeyValueStore.Editor = object : KeyValueStore.Editor {
        private val puts = LinkedHashMap<String, Any?>(); private val removes = mutableSetOf<String>()
        private var clear = false
        private fun put(k: String, v: Any?): KeyValueStore.Editor { puts[k] = v; removes -= k; return this }
        override fun putString(key: String, value: String?) = if (value == null) remove(key) else put(key, value)
        override fun putBoolean(key: String, value: Boolean) = put(key, value)
        override fun putInt(key: String, value: Int) = put(key, value)
        override fun putLong(key: String, value: Long) = put(key, value)
        override fun putFloat(key: String, value: Float) = put(key, value)
        override fun putStringSet(key: String, value: Set<String>?) =
            if (value == null) remove(key) else put(key, LinkedHashSet(value))
        override fun remove(key: String): KeyValueStore.Editor { puts.remove(key); removes += key; return this }
        override fun clear(): KeyValueStore.Editor { clear = true; return this }
        private fun applyToMemory(): Map<String, Any?> = synchronized(lock) {
            val m = load(); if (clear) m.clear(); removes.forEach { m.remove(it) }; m.putAll(puts)
            LinkedHashMap(m)
        }
        override fun apply() { val s = applyToMemory(); KeyValueStores.queue { writeToDisk(s) } }
        override fun commit(): Boolean { val s = applyToMemory(); return writeToDisk(s) }
    }
    companion object { private val writeLock = Any()
        fun syncDir(d: File) { runCatching {
        java.nio.channels.FileChannel.open(d.toPath(), java.nio.file.StandardOpenOption.READ).use { it.force(true) } } } }
}
object KeyValueStores {
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "joey64-prefs").apply { isDaemon = true } }
    fun queue(task: () -> Unit) { writer.execute { runCatching(task) } }
    fun flush() { writer.submit {}.get(10, TimeUnit.SECONDS) }
}

// ---- Path storage (design §6) ----
class PathSpace(val root: File, private val devOf: (File) -> Long? = ::unixDev,
                private val readOnly: Boolean = false) : FileSpace {
    private val delegate = DirSpace(root)
    private val rootDev: Long? = if (root.exists()) devOf(root) else null
    private fun guard() {
        check(root.isDirectory) { "folder unavailable: ${root.absolutePath}" }
        val now = devOf(root)
        check(rootDev == null || now == null || now == rootDev) { "folder unmounted: ${root.absolutePath}" }
    }
    private fun writable() { guard(); check(!readOnly) { "read-only folder: ${root.absolutePath}" } }
    override val mayUnmount: Boolean get() = true
    override fun readable(): Boolean = try { guard(); root.canRead() } catch (e: IllegalStateException) { false }
    override fun list(dir: List<String>): List<SpaceEntry> { guard(); return delegate.list(dir) }
    override fun exists(path: List<String>) = root.isDirectory && delegate.exists(path)
    override fun entry(path: List<String>) = if (root.isDirectory) delegate.entry(path) else null
    override fun openRead(path: List<String>): InputStream? { guard(); return delegate.openRead(path) }
    override fun openWrite(path: List<String>): OutputStream {
        writable()
        val raw = delegate.openWrite(path)
        return object : java.io.FilterOutputStream(raw) {
            override fun close() {
                try { flush(); (raw as? FileOutputStream)?.fd?.sync() } finally { super.close() }
                JvmKeyValueStore.syncDir(path.fold(root) { f, s -> File(f, s) }.parentFile ?: root)
            }
        }
    }
    override fun rename(path: List<String>, newName: String): Boolean {
        writable(); val ok = delegate.rename(path, newName)
        if (ok) JvmKeyValueStore.syncDir(path.dropLast(1).fold(root) { f, s -> File(f, s) }); return ok
    }
    override fun delete(path: List<String>): Boolean { writable(); return delegate.delete(path) }
    override fun setModified(path: List<String>, time: Long): Boolean { writable(); return delegate.setModified(path, time) }
    companion object {
        fun unixDev(f: File): Long? = runCatching {
            (Files.getAttribute(f.toPath(), "unix:dev") as? Number)?.toLong() }.getOrNull()
    }
}
class PathPathReadOnlySpace(private val inner: FileSpace) : FileSpace by inner {
    override fun openWrite(path: List<String>): OutputStream = throw java.io.IOException("read-only")
    override fun rename(path: List<String>, newName: String) = false
    override fun delete(path: List<String>) = false
    override fun setModified(path: List<String>, time: Long) = false
}
class PathStorage : Storage {
    override fun isOwn(ref: String) = ref.startsWith("/")
    override fun space(ref: String, readOnly: Boolean): FileSpace =
        PathSpace(File(ref), readOnly = readOnly).let { if (readOnly) PathPathReadOnlySpace(it) else it }
    override fun readableNow(ref: String): Boolean {
        val f = File(ref); return f.isDirectory && f.canRead()
    }
    override fun displayName(ref: String): String? = File(ref).name.takeIf { it.isNotEmpty() } ?: ref
    override fun overlaps(a: String, b: String): Boolean {
        val x = File(a).canonicalPath; val y = File(b).canonicalPath
        return x == y || x.startsWith("$y/") || y.startsWith("$x/")
    }
    override fun childPrefix(ref: String) = ref.trimEnd('/') + "/"
    override fun fileRef(ref: String, path: List<String>): String =
        path.fold(File(ref)) { f, s -> File(f, s) }.absolutePath
    override fun place(ref: String?): Place {
        val f = ref?.let(::File) ?: File("/")
        val free = runCatching { Files.getFileStore(f.toPath()).usableSpace }.getOrDefault(0L)
        val label = runCatching {
            File("/dev/disk/by-label").listFiles()?.firstOrNull {
                runCatching { Files.readSymbolicLink(it.toPath()) }.getOrNull() != null &&
                Files.getFileStore(f.toPath()).name().contains(it.name)
            }?.name }.getOrNull()
        return Place(label ?: displayName(ref ?: "/") ?: "/", free, "path")
    }
    override fun gameFile(arg: String): String? = when {
        arg.startsWith("content://") -> null
        arg.startsWith("file://") -> runCatching { File(URI(arg)).absolutePath }.getOrNull()
        arg.startsWith("/") -> arg
        else -> File(arg).absolutePath
    }
}

// ---- Credentials (design §8) ----
class FileCredentialStore(private val noBackup: File) : CredentialStore {
    private val box = GcmBox(2, ::fileKey)
    override fun seal(plain: ByteArray) = box.seal(plain)
    override fun open(sealed: String) = box.open(sealed)
    @Synchronized private fun fileKey(): javax.crypto.SecretKey {
        noBackup.mkdirs()
        runCatching { Files.setPosixFilePermissions(noBackup.toPath(), PosixFilePermissions.fromString("rwx------")) }
        val f = File(noBackup, "signin.key")
        val existing = if (f.isFile) f.readBytes() else ByteArray(0)
        if (existing.size == 32) return SecretKeySpec(existing, "AES")
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        FileOutputStream(f).use { it.write(key); it.fd.sync() }
        runCatching { Files.setPosixFilePermissions(f.toPath(), PosixFilePermissions.fromString("rw-------")) }
        return SecretKeySpec(key, "AES")
    }
}

// ---- Assets / clipboard / share / URL / log / device / build info ----
class JvmBundledAssets(private val root: File) : BundledAssets {
    override fun open(name: String): InputStream {
        val f = File(root, name)
        require(f.canonicalPath.startsWith(root.canonicalPath)) { "asset escapes root: $name" }
        return FileInputStream(f)
    }
    companion object {
        fun fromEnvironment(installShare: File, env: Map<String, String> = System.getenv()) =
            JvmBundledAssets(env["JOEY64_ASSETS"]?.let(::File) ?: File(installShare, "assets"))
    }
}
class InAppClipboard : Clipboard {
    @Volatile var text: String? = null; private set
    @Volatile var label: String? = null; private set
    override fun setText(text: String, label: String?) { this.text = text; this.label = label }
}
class JvmShareService(private val dataFolder: () -> File?, private val show: (String) -> Unit = {}) : ShareService {
    val available: Boolean get() = dataFolder() != null
    override fun shareFile(file: File, mime: String, subject: String?) {
        val dest = dataFolder() ?: run { show(file.name); return }
        dest.mkdirs(); val out = File(dest, file.name); file.copyTo(out, overwrite = true)
        show(out.absolutePath)
    }
}
class JvmUrlOpener(private val showAddress: (String) -> Unit = {},
                   private val env: Map<String, String> = System.getenv()) : UrlOpener {
    override fun open(url: String) {
        if (!env["WAYLAND_DISPLAY"].isNullOrBlank() || !env["DISPLAY"].isNullOrBlank()) {
            runCatching { ProcessBuilder("xdg-open", url).start() }.onFailure { showAddress(url) }
        } else showAddress(url)
    }
}
class JvmLogSink(private val out: java.io.PrintStream = System.err) : LogSink {
    override fun line(prio: Int, tag: String, msg: String) {
        val letter = when (prio) { JLog.WARN -> "W"; JLog.ERROR -> "E"; else -> "I" }
        val now = Date()
        val stamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(now)
        synchronized(out) { out.println("$stamp ${ProcessHandle.current().pid()} ${Thread.currentThread().id} $letter $tag: $msg") }
    }
}
class LinuxDeviceInfo(
    private val read: (String) -> String? = { p -> runCatching { File(p).readText() }.getOrNull() },
    /** Panel (w, h, dpi) once the shell knows it; null before SDL is up. */
    private val screen: () -> Triple<Int, Int, Int>? = { null },
) : DeviceInfo {
    override fun details(): DeviceDetails {
        val d = LinuxDeviceDetails.read()
        val s = screen() ?: return d
        return d.copy(screenW = maxOf(s.first, s.second), screenH = minOf(s.first, s.second), dpi = s.third)
    }
    override fun model(): String {
        read("/proc/device-tree/model")?.trim('\u0000', '\n', ' ')?.takeIf { it.isNotEmpty() }?.let { return it }
        val vendor = read("/sys/class/dmi/id/sys_vendor")?.trim().orEmpty()
        val product = read("/sys/class/dmi/id/product_name")?.trim().orEmpty()
        if (vendor.isNotEmpty() || product.isNotEmpty()) return "$vendor $product".trim()
        return "Linux ${System.getProperty("os.arch")}"
    }
}
object JvmBuildInfo {
    fun load(resource: String = "/joey64-build.properties"): BuildInfo {
        val p = Properties()
        JvmBuildInfo::class.java.getResourceAsStream(resource)?.use { p.load(it) }
        return BuildInfo(
            play = false, debug = p.getProperty("debug", "false").toBoolean(),
            versionName = p.getProperty("versionName", "0"), versionCode = p.getProperty("versionCode", "0").toIntOrNull() ?: 0,
            gitCommit = p.getProperty("gitCommit", ""), gitDirty = p.getProperty("gitDirty", "false").toBoolean(),
            buildTime = p.getProperty("buildTime", "0").toLongOrNull() ?: 0,
            translations = p.getProperty("translations", "").split(',').filter { it.isNotBlank() },
            ssDevId = p.getProperty("ssDevId", ""), ssDevPassword = p.getProperty("ssDevPassword", ""),
            platform = "linux",
            // Item 12 section 8: Linux tarballs live on the fork's releases.
            updateFeed = p.getProperty("updateFeed", "https://api.github.com/repos/KristopherTadlock/joey64"))
    }
}
