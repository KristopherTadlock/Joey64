package com.joeysretro.joey64.linux.probe

import com.joeysretro.joey64.platform.MemInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files

/**
 * Item 14 section 6: what this device can and cannot do, said plainly.
 * Runs at every start before the first frame; the report is logged as one
 * block, printed by `joey64 --probe`, and shown in Settings > About >
 * Device info. A fatal result (no display path, unwritable config/cache)
 * exits 5 with the message; older-but-usable pieces turn features off
 * with a named reason and never stop the start.
 */
data class CapabilityReport(
    val sdlDrivers: List<String> = emptyList(),
    val sdlDriver: String? = null,
    val kmsdrmCompiled: Boolean = false,
    val displayError: String? = null,
    val glesMajor: Int = 0,
    val glesMinor: Int = 0,
    val glRenderer: String? = null,
    val desktopGl: Boolean = false,
    val vulkanLoader: Boolean = false,
    val vulkanDevice: String? = null,
    val vulkanDisplay: Boolean = false,
    val sdlVulkan: Boolean = false,
    val memTotalBytes: Long = 0,
    val memAvailableBytes: Long = 0,
    val cpuCount: Int = 0,
    val panelWidth: Int = 0,
    val panelHeight: Int = 0,
    val writable: Map<String, Boolean> = emptyMap(),
    val dataFolderFs: String? = null,
    val exfatLocking: Boolean? = null,
    val pads: Int = -1,
    val evdevReadable: Boolean = false,
    val tier: TierChoice = TierChoice(Tier.STANDARD, listOf("not probed")),
    val notes: List<String> = emptyList(),
) {
    /** Fatal: no usable display/GL path, or config/cache unwritable. Exit 5. */
    val fatal: String? get() = when {
        displayError != null -> displayError
        writable["config"] == false -> "Joey64's config folder is not writable"
        writable["cache"] == false -> "Joey64's cache folder is not writable"
        else -> null
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("sdlDrivers", JSONArray(sdlDrivers))
        sdlDriver?.let { put("sdlDriver", it) }
        put("kmsdrmCompiled", kmsdrmCompiled)
        displayError?.let { put("displayError", it) }
        put("gles", if (glesMajor > 0) "$glesMajor.$glesMinor" else JSONObject.NULL)
        glRenderer?.let { put("glRenderer", it) }
        put("desktopGl", desktopGl)
        put("vulkanLoader", vulkanLoader)
        vulkanDevice?.let { put("vulkanDevice", it) }
        put("vulkanDisplay", vulkanDisplay)
        put("sdlVulkan", sdlVulkan)
        put("memTotalBytes", memTotalBytes)
        put("memAvailableBytes", memAvailableBytes)
        put("cpuCount", cpuCount)
        put("panel", if (panelWidth > 0) "${panelWidth}x$panelHeight" else JSONObject.NULL)
        put("writable", JSONObject(writable))
        dataFolderFs?.let { put("dataFolderFs", it) }
        exfatLocking?.let { put("exfatLocking", it) }
        put("pads", if (pads >= 0) pads else JSONObject.NULL)
        put("evdevReadable", evdevReadable)
        put("tier", tier.tier.wire)
        put("tierReasons", JSONArray(tier.reasons))
        put("notes", JSONArray(notes))
        fatal?.let { put("fatal", it) }
    }

    /** The one log block at the top of every session log. */
    fun logLines(): List<String> = listOf(
        "probe: driver=${sdlDriver ?: "none"} drivers=${sdlDrivers.joinToString(",")}" +
            " kmsdrm=$kmsdrmCompiled gles=${if (glesMajor > 0) "$glesMajor.$glesMinor" else "?"} " +
            "renderer=${glRenderer ?: "?"} desktopGl=$desktopGl",
        "probe: vulkan loader=$vulkanLoader device=${vulkanDevice ?: "none"} " +
            "display=$vulkanDisplay sdlVulkan=$sdlVulkan",
        "probe: mem=${memTotalBytes / (1024 * 1024)}MiB avail=${memAvailableBytes / (1024 * 1024)}MiB " +
            "cpus=$cpuCount panel=${panelWidth}x$panelHeight tier=$tier",
        "probe: writable=${writable} dataFs=${dataFolderFs ?: "?"} exfatLocking=$exfatLocking " +
            "pads=$pads evdev=$evdevReadable",
    ) + notes.map { "probe: $it" } + listOfNotNull(fatal?.let { "probe: FATAL $it" })

    companion object {
        fun fromJson(json: JSONObject): CapabilityReport {
            val gles = json.optString("gles").split('.').mapNotNull { it.toIntOrNull() }
            val panel = json.optString("panel").split('x').mapNotNull { it.toIntOrNull() }
            val writable = mutableMapOf<String, Boolean>()
            json.optJSONObject("writable")?.let { w ->
                w.keys().forEach { k -> writable[k] = w.optBoolean(k) }
            }
            fun strings(key: String): List<String> {
                val a = json.optJSONArray(key) ?: return emptyList()
                return (0 until a.length()).map { a.optString(it) }
            }
            return CapabilityReport(
                sdlDrivers = strings("sdlDrivers"),
                sdlDriver = json.optString("sdlDriver").ifEmpty { null },
                kmsdrmCompiled = json.optBoolean("kmsdrmCompiled"),
                displayError = json.optString("displayError").ifEmpty { null },
                glesMajor = gles.getOrElse(0) { 0 }, glesMinor = gles.getOrElse(1) { 0 },
                glRenderer = json.optString("glRenderer").ifEmpty { null },
                desktopGl = json.optBoolean("desktopGl"),
                vulkanLoader = json.optBoolean("vulkanLoader"),
                vulkanDevice = json.optString("vulkanDevice").ifEmpty { null },
                vulkanDisplay = json.optBoolean("vulkanDisplay"),
                sdlVulkan = json.optBoolean("sdlVulkan"),
                memTotalBytes = json.optLong("memTotalBytes"),
                memAvailableBytes = json.optLong("memAvailableBytes"),
                cpuCount = json.optInt("cpuCount"),
                panelWidth = panel.getOrElse(0) { 0 }, panelHeight = panel.getOrElse(1) { 0 },
                writable = writable,
                dataFolderFs = json.optString("dataFolderFs").ifEmpty { null },
                exfatLocking = if (json.has("exfatLocking")) json.optBoolean("exfatLocking") else null,
                pads = json.optInt("pads", -1),
                evdevReadable = json.optBoolean("evdevReadable"),
                tier = TierChoice(
                    Tier.of(json.optString("tier")) ?: Tier.STANDARD, strings("tierReasons")),
                notes = strings("notes"),
            )
        }
    }
}

/** Native facts from libjoey64shell (Sdl.probeFacts), parsed pure for tests. */
data class NativeFacts(
    val drivers: List<String> = emptyList(),
    val vulkanLoader: Boolean = false,
    val sdlVersion: String? = null,
) {
    companion object {
        /** Format: drivers=comma,list;vulkanLoader=0|1;sdl=x.y.z */
        fun parse(text: String?): NativeFacts {
            if (text.isNullOrBlank()) return NativeFacts()
            val fields = text.split(';').mapNotNull {
                val at = it.indexOf('=')
                if (at <= 0) null else it.substring(0, at) to it.substring(at + 1)
            }.toMap()
            return NativeFacts(
                drivers = fields["drivers"]?.split(',')?.filter { it.isNotBlank() } ?: emptyList(),
                vulkanLoader = fields["vulkanLoader"] == "1",
                sdlVersion = fields["sdl"]?.ifBlank { null },
            )
        }
    }
}

object CapabilityProbe {
    /**
     * Collect the report. [native] is Sdl.probeFacts() when the shell
     * library loads, else null (the probe still answers from /proc and
     * the filesystem, and says so). Display facts come from the caller
     * once SDL is up; --probe passes what it has.
     */
    fun collect(
        configDir: File,
        dataDir: File,
        cacheDir: File,
        pickedDataDir: File? = null,
        native: NativeFacts = NativeFacts(),
        sdlDriver: String? = null,
        displayError: String? = null,
        glesMajor: Int = 0,
        glesMinor: Int = 0,
        glRenderer: String? = null,
        desktopGl: Boolean = false,
        vulkanDevice: String? = null,
        vulkanDisplay: Boolean = false,
        sdlVulkan: Boolean = false,
        panelWidth: Int = 0,
        panelHeight: Int = 0,
        pads: Int = -1,
        meminfo: File = File("/proc/meminfo"),
        inputDir: File = File("/dev/input"),
        env: Map<String, String> = System.getenv(),
    ): CapabilityReport {
        val mem = MemInfo.read(meminfo)
        val notes = mutableListOf<String>()
        if (native.drivers.isEmpty()) notes += "SDL driver list unavailable (shell library not loaded)"
        if (!native.vulkanLoader) notes += "no Vulkan loader (libvulkan.so.1): parallel-RDP off, GLideN64 on GLES"
        else if (!vulkanDisplay) notes += "Vulkan present without VK_KHR_display surface: parallel-RDP off"
        if (glesMajor > 0 && (glesMajor < 3)) notes += "GLES $glesMajor.$glesMinor below 3.0: GLideN64 needs GLES 3.0"
        if (pads == 0) notes += "no game pads seen (keyboard and touch still work)"
        val writable = linkedMapOf(
            "config" to probeWritable(configDir),
            "data" to probeWritable(dataDir),
            "cache" to probeWritable(cacheDir),
        )
        pickedDataDir?.let { writable["pickedData"] = probeWritable(it) }
        if (writable["data"] == false) notes += "data folder not writable: the folder picker will ask"
        val fsDir = pickedDataDir ?: dataDir
        val tier = ScalingTier.choose(
            memTotalBytes = mem?.totalBytes ?: 0,
            glesMajor = glesMajor, glesMinor = glesMinor,
            vulkanDisplay = vulkanDisplay && sdlVulkan,
            panelWidth = panelWidth, panelHeight = panelHeight,
            override = ScalingTier.override(env, configDir),
        )
        return CapabilityReport(
            sdlDrivers = native.drivers,
            sdlDriver = sdlDriver,
            kmsdrmCompiled = native.drivers.any { it.equals("kmsdrm", ignoreCase = true) },
            displayError = displayError,
            glesMajor = glesMajor, glesMinor = glesMinor, glRenderer = glRenderer,
            desktopGl = desktopGl,
            vulkanLoader = native.vulkanLoader,
            vulkanDevice = vulkanDevice, vulkanDisplay = vulkanDisplay, sdlVulkan = sdlVulkan,
            memTotalBytes = mem?.totalBytes ?: 0,
            memAvailableBytes = mem?.availableBytes ?: 0,
            cpuCount = Runtime.getRuntime().availableProcessors(),
            panelWidth = panelWidth, panelHeight = panelHeight,
            writable = writable,
            dataFolderFs = fsType(fsDir),
            exfatLocking = lockingWorks(fsDir),
            pads = pads,
            evdevReadable = inputDir.listFiles().orEmpty().any { it.name.startsWith("event") && it.canRead() },
            tier = tier,
            notes = notes,
        )
    }

    /** Create, write, fsync, rename and delete a probe file; false when any step fails. */
    fun probeWritable(dir: File): Boolean {
        // Unique per process: --probe runs without the instance lock and
        // must not race a running Joey64's own probe files.
        val tag = ".joey64-probe-${ProcessHandle.current().pid()}-${System.nanoTime()}"
        val part = File(dir, "$tag.part")
        val done = File(dir, tag)
        return try {
            dir.mkdirs()
            RandomAccessFile(part, "rw").use { it.write("ok".toByteArray()); it.channel.force(true) }
            part.renameTo(done)
        } catch (e: Exception) {
            false
        } finally {
            done.delete(); part.delete()
        }
    }

    /** Filesystem type name for [dir] ("exfat", "ext4", ...), or null. */
    fun fsType(dir: File): String? {
        return try {
            var f: File? = dir.absoluteFile
            while (f != null && !f.exists()) f = f.parentFile
            if (f == null) null else Files.getFileStore(f.toPath()).type()
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Whether an fcntl lock and a shared mmap work in [dir] (exFAT fails
     * both; item 4 keeps SQLite/DataStore off such a filesystem). Null
     * when it cannot be told.
     */
    fun lockingWorks(dir: File): Boolean? {
        return try {
            dir.mkdirs()
            val file = File(dir,
                ".joey64-lock-probe-${ProcessHandle.current().pid()}-${System.nanoTime()}")
            val locked = RandomAccessFile(file, "rw").use { raf ->
                raf.setLength(4096)
                val lock = raf.channel.tryLock() ?: return@use false
                try {
                    raf.channel.map(java.nio.channels.FileChannel.MapMode.READ_WRITE, 0, 4096)
                        .put(0, 1.toByte())
                } finally {
                    lock.release()
                }
                true
            }
            file.delete()
            locked
        } catch (e: Exception) {
            false
        }
    }
}
