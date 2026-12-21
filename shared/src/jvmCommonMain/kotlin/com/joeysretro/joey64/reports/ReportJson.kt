package com.joeysretro.joey64.reports

import org.json.JSONArray
import org.json.JSONObject

/** The report the server takes (server/reports/src/validate.js, format 1). Pure: unit tested. */
object ReportJson {
    /** [screenW] x [screenH]: the main screen in pixels, long side first; [dpi] its density (dp = px * 160 / dpi).
     *  [board], [hardware]: Build.BOARD and Build.HARDWARE; [gl], [glVersion]: GL_RENDERER and GL_VERSION, only when
     *  there's no Vulkan GPU (the chip on Android 10-11, which has no SoC name). */
    data class Device(val maker: String?, val model: String?, val soc: String?, val gpu: String?, val driver: String?, val android: Int,
                      val screenW: Int? = null, val screenH: Int? = null, val dpi: Int? = null,
                      val board: String? = null, val hardware: String? = null, val gl: String? = null, val glVersion: String? = null)

    const val MAX_EVENTS = 200
    private val MD5 = Regex("^[0-9a-f]{32}$")
    private val HEADER = Regex("^[A-Za-z0-9 ]{4}$")
    private val CONTROL = Regex("[\\u0000-\\u001f\\u007f]")

    /** A string the server will take: no control characters, at most [max] long. */
    fun clean(s: String?, max: Int): String? = s?.replace(CONTROL, " ")?.trim()?.take(max)?.takeIf { it.isNotEmpty() }

    fun header(s: String?): String? = s?.takeIf { HEADER.matches(it) }

    fun md5(s: String?): String? = s?.lowercase()?.takeIf { MD5.matches(it) }

    fun report(install: String, app: String, core: String?, d: Device, events: List<JSONObject>): JSONObject = JSONObject().apply {
        put("format", 1)
        put("install", install)
        put("app", clean(app, 32) ?: "?")
        clean(core, 64)?.let { put("core", it) }
        put("device", JSONObject().apply {
            clean(d.maker, 64)?.let { put("maker", it) }
            clean(d.model, 64)?.let { put("model", it) }
            clean(d.soc, 64)?.let { put("soc", it) }
            clean(d.gpu, 64)?.let { put("gpu", it) }
            clean(d.driver, 96)?.let { put("driver", it) }
            if (d.android in 21..99) put("android", d.android)
            // Added 2026-11-08 (server migrations/0003-screen.sql); the server takes each on its own.
            d.screenW?.takeIf { it in 100..10000 }?.let { put("screenW", it) }
            d.screenH?.takeIf { it in 100..10000 }?.let { put("screenH", it) }
            d.dpi?.takeIf { it in 60..1000 }?.let { put("dpi", it) }
            // Added 2026-12-09 (server migrations/0016-device-chip.sql).
            clean(d.board, 64)?.takeIf { it != "unknown" }?.let { put("board", it) }
            clean(d.hardware, 64)?.takeIf { it != "unknown" }?.let { put("hardware", it) }
            clean(d.gl, 96)?.let { put("gl", it) }
            clean(d.glVersion, 96)?.let { put("glVersion", it) }
        })
        put("events", JSONArray(events))
    }

    /** A session event as the server takes it: the sender's own fields (gpu, driver) taken out. */
    fun session(stored: JSONObject, header: String?): JSONObject? {
        val md5 = md5(stored.optString("md5")) ?: return null
        return JSONObject().apply {
            put("type", "session")
            md5(stored.optString("eventId"))?.let { put("eventId", it) }
            stored.optJSONObject("diagnostics")?.let { put("diagnostics", it) }
            put("md5", md5)
            header(header)?.let { put("header", it) }
            clean(stored.optString("renderer"), 16)?.let { put("renderer", it) }
            stored.optInt("scale", 0).takeIf { it in 1..16 }?.let { put("scale", it) }
            stored.optJSONObject("settings")?.let { put("settings", settings(it)) }
            put("seconds", stored.optLong("seconds").coerceIn(0, 7 * 24 * 3600))
            for (k in listOf("emuFps", "drawnFps", "dupes")) if (stored.has(k)) put(k, stored.getDouble(k).coerceIn(0.0, 1000.0))
            // Numbers: name to the largest value the server takes (server/reports/src/validate.js).
            for ((k, max) in NUMBERS) if (stored.has(k)) {
                val v = stored.optDouble(k)
                if (!v.isNaN() && v >= 0) put(k, if (k in WHOLE) v.coerceAtMost(max).toLong() else v.coerceAtMost(max))
            }
            for (k in listOf("rdpSync", "fromState")) if (stored.has(k)) put(k, stored.optBoolean(k))
            stored.optString("cpuCore").takeIf { it == "interpreter" || it == "dynarec" }?.let { put("cpuCore", it) }
            // Added 2026-11-09 (server migrations/0004-gpu-rules.sql): why this driver and renderer ran.
            for (k in listOf("driverRule", "rendererRule")) clean(stored.optString(k), 120)?.let { put(k, it) }
            if (stored.has("trialLevel")) stored.optInt("trialLevel", -1).takeIf { it in 0..2 }?.let { put("trialLevel", it) }
            stored.optString("pickedBy").takeIf { it == "auto" || it == "user" }?.let { put("pickedBy", it) }
            // Added 2026-11-15 (server migrations/0007-driver-speed.sql): the driver that ran, for the drivers' ranking.
            stored.optString("driverId").takeIf { Regex("[a-z0-9]{1,16}").matches(it) }?.let { put("driverId", it) }
            put("ended", stored.optString("ended").takeIf { it in ENDED } ?: "quit")
            // Added 2026-11-14 (server migrations/0006-netplay-log.sql): the room's figures and the log excerpt.
            stored.optJSONObject("netplay")?.let { n -> netplay(n)?.let { put("netplay", it) } }
            stored.optString("log").takeIf { it.isNotEmpty() }?.let { log ->
                // Only annotate existing excerpts. Keep the final process line intact and the local flags off the wire.
                val note = if (stored.has("exitMatched") && stored.optString("ended") == "gone") {
                    val exit = if (stored.optBoolean("exitMatched")) "unclassified exit" else "no matching exit"
                    val background = if (stored.optBoolean("lastBackground")) "yes" else "no"
                    "[Android exit history: $exit, last recorded in background: $background]\n"
                } else ""
                val phases = if (eligiblePlay(stored)) SteadyPlay.describe(stored.optJSONObject("playPhases")) else ""
                put("log", packLog(note + logText(log).takeLast(MAX_RAW_LOG - note.length - phases.length) + phases))
            }
            // Added 2026-11-24 (server migrations/0008-session-logs.sql): the id its whole log is posted under (SessionLogs).
            stored.optString("logId").takeIf { Regex("[0-9a-f]{32}").matches(it) }?.let { put("logId", it) }
            // Added 2026-12-05 (server migrations/0013-session-app.sql): the version the play ran on, not the sender's.
            stored.optString("appVersion").takeIf { Regex("[0-9A-Za-z.+-]{1,32}").matches(it) }?.let { put("appVersion", it) }
            if (stored.has("bgSeconds")) stored.optLong("bgSeconds", -1).takeIf { it >= 0 }?.let { put("bgSeconds", it.coerceAtMost(30L * 24 * 3600)) }
        }
    }

    /**
     * How a session ended (2026-11-14): quit; next (Joey64 restarted the process for another game or settings);
     * stuck (the core hung in a frame); and from Android's record of a process that ended without the game screen
     * closing: crash, anr (not responding), killed (Android ended it for memory or resources), closed (swiped away or
     * force stopped), signal (killed by a signal), gone (no record of why).
     */
    val ENDED = listOf("quit", "next", "stuck", "crash", "anr", "killed", "closed", "signal", "gone")

    /** Endings that send the log excerpt with the session. */
    val PROBLEM_ENDED = setOf("stuck", "crash", "anr", "killed", "signal", "gone")

    /** Endings Android gives a process it ends; one a minute or more into the background isn't a problem in play. */
    val BACKGROUND_ENDED = setOf("killed", "signal", "gone")
    const val BACKGROUND_S = 60L

    /** Android ended it in the background, [BACKGROUND_S] or more after the game screen left the front. */
    fun endedInBackground(o: JSONObject): Boolean = o.optString("ended") in BACKGROUND_ENDED && o.optLong("bgSeconds", -1) >= BACKGROUND_S

    /** Slow frames (over 33 ms, libretro_host noteFrameTime) that make a session one with dips: it sends the log excerpt. */
    const val DIP_FRAMES = 10L

    /**
     * A session that sends its log excerpt: a problem ending, a netplay room, dips, a game that didn't boot (kept by
     * [SessionTracker.keep] for its few frames: player report 185, 2026-11-30, Paper Mario drew 12 frames in 10 s and
     * came with nothing to read), or any session in a testing build.
     */
    fun wantsLog(o: JSONObject, testing: Boolean): Boolean =
        wantsFullLog(o, testing) || eligiblePlay(o)

    private fun eligiblePlay(o: JSONObject): Boolean {
        val diag = o.optJSONObject("diagnostics")
        if (o.optString("ended") != "quit" || diag?.optString("exit") == "planned" ||
            diag?.optBoolean("background") == true || diag?.has("restart") == true) return false
        return (o.optBoolean("steadyPlayIssue") && o.optLong("seconds") >= 60) ||
            (o.optBoolean("startupPlayIssue") && o.optLong("seconds") >= 20L)
    }

    /** Additional steady-play cases get at most one existing masked excerpt per pending batch. */
    fun excerptTargets(sessions: List<JSONObject>, testing: Boolean): List<JSONObject> {
        var extra = sessions.any { it.has("log") && !wantsFullLog(it, testing) }
        return sessions.filter {
            when {
                it.has("log") -> false
                wantsFullLog(it, testing) -> true
                extra || !wantsLog(it, testing) -> false
                else -> { extra = true; true }
            }
        }
    }

    fun wantsFullLog(o: JSONObject, testing: Boolean): Boolean {
        if (testing || o.has("netplay")) return true
        if (o.optJSONObject("diagnostics")?.optString("exit") == "planned") return false
        return (o.optString("ended") in PROBLEM_ENDED && !endedInBackground(o)) ||
            o.optLong("slowFrames", 0) >= DIP_FRAMES || (o.has("frames") && o.optLong("frames") < 60L)
    }

    /** The log field's most characters as the server takes it (validate.js: 16,000). */
    const val MAX_LOG = 16_000

    /** The excerpt's most characters before [packLog] (2026-11-18): packed, about a quarter of [MAX_LOG]. */
    const val MAX_RAW_LOG = 32_000

    /** Line breaks and tabs stay; other control characters go; at most [MAX_RAW_LOG], the end kept. */
    fun logText(s: String): String = s.replace("\r", "").replace(Regex("[\\u0000-\\u0008\\u000b-\\u001f\\u007f]"), " ").takeLast(MAX_RAW_LOG)

    /** The marker a packed log starts with: gzip, then base64 (devtools/report-log.py unpacks it). */
    const val PACKED = "gz1:"

    /**
     * [text] gzipped and in base64 behind [PACKED], so a session's log takes about a quarter of what it did and a report
     * holds several (the server takes it as it is: printable, at most [MAX_LOG]). Lines come off the front until it fits.
     */
    fun packLog(text: String): String {
        var t = text
        while (true) {
            val bytes = java.io.ByteArrayOutputStream()
            java.util.zip.GZIPOutputStream(bytes).use { it.write(t.toByteArray(Charsets.UTF_8)) }
            val packed = PACKED + java.util.Base64.getEncoder().encodeToString(bytes.toByteArray())
            if (packed.length <= MAX_LOG || t.isEmpty()) return packed
            val cut = t.length / 4
            t = t.indexOf('\n', cut).let { if (it < 0) "" else t.substring(it + 1) }
        }
    }

    /** [packLog] undone (tests; a log without [PACKED] is plain text from an older app). */
    fun unpackLog(s: String): String {
        if (!s.startsWith(PACKED)) return s
        val bytes = java.util.Base64.getDecoder().decode(s.substring(PACKED.length))
        return java.util.zip.GZIPInputStream(bytes.inputStream()).use { it.readBytes().toString(Charsets.UTF_8) }
    }

    /** The netplay part as the server takes it: known keys only, numbers in range (validate.js). */
    fun netplay(n: JSONObject): JSONObject? {
        val role = n.optString("role").takeIf { it == "host" || it == "join" } ?: return null
        return JSONObject().apply {
            put("role", role)
            for ((k, max) in NET_NUMBERS) if (n.has(k)) {
                val v = n.optDouble(k)
                if (!v.isNaN() && v >= 0) put(k, if (k in NET_DECIMAL) Math.min(v, max) else Math.min(v, max).toLong())
            }
            n.optString("end").takeIf { it in NetStats.ENDS }?.let { put("end", it) }
        }
    }

    private val NET_NUMBERS = listOf("me" to 4.0, "players" to 4.0, "delay" to 60.0, "delayMax" to 60.0, "pingAvg" to 10_000.0,
        "pingMax" to 10_000.0, "seconds" to 7 * 24 * 3600.0, "waits" to 1e6, "waitSeconds" to 7 * 24 * 3600.0,
        "pausedSeconds" to 7 * 24 * 3600.0, "outOfStep" to 1e6, "left" to 4.0)
    private val NET_DECIMAL = setOf("waitSeconds", "pausedSeconds")

    private val NUMBERS = listOf("frames" to 1e9, "framesTimed" to 1e9, "firstFrameMs" to 600_000.0, "p95Ms" to 100.0, "p99Ms" to 100.0,
        "slowFrames" to 1e9, "underruns" to 100_000.0, "lagMs" to 1000.0, "lagMaxMs" to 1000.0, "thermalMax" to 6.0, "headroomMax" to 10.0,
        "thermalDrops" to 1e6, "refreshHz" to 500.0, "cheats" to 1000.0, "workMs" to 200.0)
    private val WHOLE = setOf("frames", "framesTimed", "firstFrameMs", "p95Ms", "p99Ms", "slowFrames", "underruns", "thermalMax", "thermalDrops", "refreshHz", "cheats")

    /** At most 60 settings, names up to 48 characters, string values up to 64. */
    fun settings(o: JSONObject): JSONObject = JSONObject().apply {
        for (k in o.keys().asSequence().sorted().take(60)) {
            val name = clean(k, 48) ?: continue
            when (val v = o.get(k)) {
                is Boolean, is Int, is Long, is Double -> put(name, v)
                else -> clean(v.toString(), 64)?.let { put(name, it) }
            }
        }
    }

    /** A game with no cover ("none") or one whose downloaded cover the user replaced ("replaced", with that [cover]). */
    fun cover(md5: String, kind: String, header: String?, title: String?, cover: String?): JSONObject? {
        val m = md5(md5) ?: return null
        return JSONObject().apply {
            put("type", if (kind == "none") "nocover" else "replaced")
            put("md5", m)
            header(header)?.let { put("header", it) }
            clean(title, 200)?.let { put("title", it) }
            if (kind != "none") put("cover", clean(cover, 64) ?: return null)
        }
    }

    /** An import's counts (ImportRecords), by name, as the server takes them (validate.js IMPORT_COUNTS). */
    val IMPORT_COUNTS = listOf("games", "inLibrary", "savesFound", "statesFound", "savesCopied", "statesCopied", "already", "replaced",
        "kept", "failed", "unmatched")
    /** FZ's layouts and RetroArch's (validate.js LAYOUTS). */
    val LAYOUTS = listOf("pergame", "flat", "mixed", "folders")

    /** A kept import record ([ImportRecords.record]) as the server takes it: known fields only, counts 0 to a million. */
    fun importEvent(stored: JSONObject): JSONObject? {
        val source = stored.optString("source").takeIf { it == "fz" || it == "retroarch" } ?: return null
        return JSONObject().apply {
            put("type", "import")
            put("source", source)
            stored.optString("layout").takeIf { it in LAYOUTS }?.let { put("layout", it) }
            for (k in IMPORT_COUNTS) if (stored.has(k)) stored.optLong(k, -1).takeIf { it >= 0 }?.let { put(k, it.coerceAtMost(1_000_000)) }
            // Why files failed (ImportRecords.reasons): up to 8 short lines, no names.
            stored.optJSONArray("failedWhy")?.let { a ->
                val l = (0 until minOf(a.length(), 8)).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() }?.take(60) }
                if (l.isNotEmpty()) put("failedWhy", org.json.JSONArray(l))
            }
        }
    }

    /**
     * The library scan's counts ([LibraryRecords]), as the server takes them (validate.js LIBRARY_COUNTS). "bios" (64DD IPL
     * dumps in the ROM folders, 2026-12-09) is sent ahead of the server: a Worker without its column leaves it out.
     */
    val LIBRARY_COUNTS = listOf("folders", "foldersSkipped", "files", "games", "notRoms", "bios", "failed", "otherFiles")

    /** A kept library record as the server takes it: known fields only, counts 0 to a million, the names as one JSON text. */
    fun libraryEvent(stored: JSONObject): JSONObject? {
        if (stored.optString("type") != "library") return null
        return JSONObject().apply {
            put("type", "library")
            for (k in LIBRARY_COUNTS) stored.optLong(k, -1).takeIf { it >= 0 }?.let { put(k, it.coerceAtMost(1_000_000)) }
            // Never names (2026-12-01): a record kept before then is made nameless here.
            stored.optJSONObject("names")?.let { LibraryRecords.nameless(it, stored).toString() }?.takeIf { it.length <= 8000 }?.let { put("names", it) }
            // How the scan went (2026-12-07, migrations/0015); older Workers ignore these
            stored.optString("outcome").takeIf { it in LIBRARY_OUTCOMES }?.let { put("outcome", it) }
            for ((k, max) in LIBRARY_SCAN) stored.optLong(k, -1).takeIf { it >= 0 }?.let { put(k, it.coerceAtMost(max)) }
            if (!stored.isNull("error")) put("error", LibraryRecords.safeScanError(stored.optString("error")))
        }
    }

    val LIBRARY_OUTCOMES = setOf("done", "failed", "running")
    /** How the scan went: the app's name and the most the server takes (validate.js LIBRARY_SCAN). */
    val LIBRARY_SCAN = listOf("read" to 1_000_000L, "done" to 1_000_000L, "total" to 1_000_000L, "readMs" to 1_000_000_000L,
        "sevenZ" to 1_000_000L, "heapMb" to 1_000_000L)

    /** A kept failed start ([StartFailRecords]) as the server takes it, with its header and its try's packed log excerpt. */
    fun startFailEvent(stored: JSONObject, header: String?, log: String?): JSONObject? {
        if (stored.optString("type") != "startfail") return null
        val m = md5(stored.optString("md5")) ?: return null
        val why = stored.optString("why").takeIf { it in listOf("unreadable", "refused", "stopped") } ?: return null
        return JSONObject().apply {
            put("type", "startfail"); put("md5", m); put("why", why)
            header(header)?.let { put("header", it) }
            stored.optString("format").takeIf { it in listOf("z64", "v64", "n64", "zip", "7z", "ndd", "d64") }?.let { put("format", it) }
            log?.let { put("log", it) }
        }
    }

    fun crash(md5: String?, where: String, summary: String): JSONObject = JSONObject().apply {
        put("type", "crash")
        md5(md5)?.let { put("md5", it) }
        put("where", where)
        // Line breaks and tabs are fine in a summary; other control characters aren't.
        put("summary", summary.replace(Regex("[\\u0000-\\u0008\\u000b-\\u001f\\u007f]"), " ").take(2000).ifEmpty { "?" })
    }
}
