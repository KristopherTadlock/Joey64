package com.joeysretro.joey64.reports

import com.joeysretro.joey64.platform.kv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/*
 * Reports (2026-11-08: approved reports mockup, version A, asked once over the library): when the
 * user turns Send reports on, Joey64 sends at most once a day how games ran on this device, games with
 * no cover or a cover the user replaced, and crashes, to the report server (server/reports, a Cloudflare
 * Worker). Off sends nothing and keeps nothing: sessions aren't even recorded. Testing builds start On
 * (ReportPrefs.onByDefault).
 *
 * Files, all under files/reports/:
 *  - pending/<time>-<pid>.json: a finished play session waiting to be sent (an event, plus the gpu and
 *    driver it ran on, which go in the report's device part).
 *  - open/<pid>-<eventId>.json: the session being played, rewritten every few seconds. One left behind by a process
 *    that is gone is a session that didn't end with a quit (ReportSender turns it into an event).
 *  - covers-sent.txt: the cover events already sent ("md5 kind cover"), so each is sent once.
 */

/** Send reports and what goes with it, in its own prefs file. */
object ReportPrefs {
    private fun p(ctx: Context) = ctx.kv("reports")

    /**
     * Testing builds (a fourth version number, Releases.isTesting) start with Send reports on and don't ask
     * (2026-11-11); Settings › About still turns it off.
     * Public builds start Off. Only a choice the user made is stored, so a public build installed over a testing
     * one is Off and asks again, unless they set it themselves.
     */
    internal fun onByDefault(version: String) = com.joeysretro.joey64.launcher.update.Releases.isTesting(version)
    private val testing: Boolean get() = onByDefault(com.joeysretro.joey64.BuildConfig.VERSION_NAME)

    fun on(ctx: Context) = p(ctx).getBoolean("on", testing)

    /**
     * The RetroAchievements names this device has signed in with (user and display name), masked in every log a report
     * sends (release audit 0.2.8: whole logs carried rcheevos' and older builds' "signing in as" lines). Kept after a
     * sign-out, so logs written before it are still cleaned; local only, like the sign-in itself.
     */
    fun maskNames(ctx: Context): List<String> = p(ctx).getStringSet("mask_names", null)?.toList().orEmpty()
    fun addMaskNames(ctx: Context, names: List<String>) {
        val add = names.map { it.trim() }.filter { it.length >= 2 }
        val old = p(ctx).getStringSet("mask_names", null).orEmpty()
        if (old.containsAll(add)) return
        p(ctx).edit().putStringSet("mask_names", (old + add).toSet()).apply()
    }

    /**
     * One report with Send reports off (the driver trial's end card, "Send what happened, then start"; approved gputry
     * mockup 2026-11-15, screen 3c): the game screen records that play and the library sends it once, sessions only.
     */
    private val processToken = UUID.randomUUID().toString()
    fun once(ctx: Context) = p(ctx).getBoolean("once", false)
    fun setOnce(ctx: Context, once: Boolean) {
        p(ctx).edit().putBoolean("once", once).remove("once_pid").putString("once_token", if (once) processToken else null).apply()
        if (once) install(ctx)
    }

    /**
     * The game screen records its session: Send reports on, or a one-off asked for in this process (this play only:
     * review 2026-11-15, the one-off stayed on until a send went and every play meanwhile was recorded).
     */
    fun recording(ctx: Context) = on(ctx) || (once(ctx) && p(ctx).getString("once_token", null) == processToken)

    /** The library's question was answered (or Send reports set in Settings): it is never asked again. */
    fun asked(ctx: Context) = p(ctx).getBoolean("asked", testing)
    fun setAsked(ctx: Context) = p(ctx).edit().putBoolean("asked", true).apply()

    /**
     * On: a report ID is made if there's none, and crashes from before are left out (only what happens
     * from now on is sent). Off: everything not sent yet is deleted.
     */
    fun setOn(ctx: Context, on: Boolean) {
        val e = p(ctx).edit().putBoolean("on", on).putBoolean("asked", true)
        if (on && !ReportPrefs.on(ctx)) e.remove("once_token").remove("once").putLong("exits_after", System.currentTimeMillis())
        e.apply()
        if (on) install(ctx) else { setOnce(ctx, false); ReportFiles.clear(ctx) }
    }

    /** The random report ID (a UUID v4), made the first time it's needed. */
    fun install(ctx: Context): String = p(ctx).getString("install", null) ?: newId(ctx)

    /**
     * The Report ID as Settings shows it (approved reportid mockup 2026-12-07): the UUID's first 8 hex characters, enough
     * to find a player's reports when they ask for them to be deleted (the privacy policy; server README).
     */
    fun shownId(ctx: Context): String = install(ctx).take(8)

    /** Make a new ID: a new random ID; reports from before can no longer be linked to the next ones. */
    fun newId(ctx: Context): String = UUID.randomUUID().toString().also { p(ctx).edit().putString("install", it).apply() }

    /** The UTC day (yyyy-mm-dd) of the last report the server took. */
    fun lastSentDay(ctx: Context): String? = p(ctx).getString("sent_day", null)
    fun setLastSentDay(ctx: Context, day: String) = p(ctx).edit().putString("sent_day", day).putLong("sent_at", System.currentTimeMillis()).apply()
    /** When the last report the server took went (ms), for Send now's line; 0 before the first. */
    fun lastSentAt(ctx: Context): Long = p(ctx).getLong("sent_at", 0L)

    /**
     * Send now's line when only the day of the last report is known (a report sent by a build before sent_at was
     * kept; 2026-11-12, F4): "today", "yesterday", "Nov 11", "Nov 11, 2025", by UTC day as the day is kept.
     * Null for no day or one that doesn't read.
     */
    fun sentDayLabel(day: String?, today: java.time.LocalDate = java.time.LocalDate.now(java.time.ZoneOffset.UTC)): String? {
        val d = try { java.time.LocalDate.parse(day ?: return null) } catch (e: java.time.format.DateTimeParseException) { return null }
        return when {
            d == today -> "today"
            d == today.minusDays(1) -> "yesterday"
            d.year == today.year -> java.time.format.DateTimeFormatter.ofPattern("MMM d", java.util.Locale.US).format(d)
            else -> java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy", java.util.Locale.US).format(d)
        }
    }

    /** Process exits recorded before this time (ms) are not reported. On by default (a testing build): since it was installed. */
    fun exitsAfter(ctx: Context): Long = p(ctx).getLong("exits_after", if (testing) installedAt(ctx) else Long.MAX_VALUE)
    private fun installedAt(ctx: Context): Long =
        try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).firstInstallTime } catch (e: Exception) { System.currentTimeMillis() }
    fun setExitsAfter(ctx: Context, t: Long) = p(ctx).edit().putLong("exits_after", t).commit()
}

/**
 * One play session, kept by the game screen while Send reports is on: the time played at normal
 * speed and the frames run and drawn in it (paused, the pause menu and fast-forward don't count), and
 * the host's numbers for the whole run ([native], NativeBridge.sessionStats). [base] has the session's
 * fixed fields (md5, renderer, scale, settings, refreshHz, fromState, cheats) and gpu / driver.
 */
class SessionTracker(private val openFile: File, private val pendingDir: File, private val base: JSONObject,
                     private val allowed: () -> Boolean = { true }) {
    private val evidence = JSONObject()
    private val history = ArrayDeque<JSONObject>()
    private var trim = -1
    init {
        if (!base.has("eventId")) base.put("eventId", UUID.randomUUID().toString().replace("-", ""))
        if (!base.has("startedAt")) base.put("startedAt", System.currentTimeMillis())
    }

    @Synchronized fun merge(fields: JSONObject) {
        for (key in fields.keys()) base.put(key, fields.get(key))
    }

    @Synchronized fun note(key: String, value: Any?) { evidence.put(key, value) }
    @Synchronized fun pressure(level: Int) { trim = level }
    @Synchronized fun action(name: String) {
        if (done || evidence.optString("action") == name) return
        note("action", name)
        writeOpen()
    }

    @Synchronized fun planned(kind: String, reason: String) {
        note("restart", kind)
        note("reason", reason)
        note("action", "restart")
    }

    /** One sample per existing five-second tick. No frame callback or additional file write. */
    @Synchronized fun sample(frameMs: Double, rssMb: Long) {
        if (allDrawn > 0 && bgSince == 0L && evidence.optString("lifecycle") == "foreground" &&
            evidence.optString("action") in listOf("startup", "resume", "core")) note("action", "render")
        val row = JSONObject()
        fun add(key: String, n: Double?) {
            if (n != null && n in 0.0..1e9) row.put(key, Math.round(n * 100) / 100.0)
        }
        add("seconds", seconds.toDouble())
        add("frameMs", frameMs)
        add("frames", allDrawn.toDouble())
        add("rssMb", rssMb.toDouble())
        add("gpuMs", stats?.getOrNull(13))
        add("underruns", stats?.getOrNull(0))
        add("p95Ms", stats?.getOrNull(10))
        add("trim", trim.toDouble())
        if (history.size == 6) history.removeFirst()
        history.addLast(row)
    }

    private var ms = 0L
    private var run = 0L
    private var drawn = 0L
    private var lastAt = -1L
    private var lastRun = 0
    private var lastDrawn = 0
    private var allDrawn = 0L
    private var stats: DoubleArray? = null
    private val play = SteadyPlay()
    @Synchronized fun interruptPlay() = play.interrupt()
    @Synchronized fun samplePlay(now: Long, frames: Int, underruns: Double, target: Double,
                                 hitchMs: Double = 0.0, compiling: Long = -1L) =
        play.sample(now, frames, underruns, target, hitchMs, compiling)

    /**
     * Every few seconds, and when play stops or starts: the time since the last call counts when
     * [counting] (playing at normal speed through all of it, as far as the caller knows).
     */
    @Synchronized fun tick(counting: Boolean, framesRun: Int, framesDrawn: Int, now: Long) {
        if (lastAt >= 0 && counting && now > lastAt) {
            ms += now - lastAt
            run += (framesRun - lastRun).coerceAtLeast(0)
            drawn += (framesDrawn - lastDrawn).coerceAtLeast(0)
        }
        if (lastAt >= 0) allDrawn += (framesDrawn - lastDrawn).coerceAtLeast(0) else allDrawn = framesDrawn.toLong().coerceAtLeast(0)
        lastAt = now; lastRun = framesRun; lastDrawn = framesDrawn
    }

    val seconds get() = ms / 1000

    /** The host's numbers so far (NativeBridge.sessionStats), taken with each tick. */
    @Synchronized fun native(v: DoubleArray, n: Int) { stats = v.copyOf(n) }

    /** A fixed field that can change while playing (cheats turned on in the pause menu). */
    @Synchronized fun put(key: String, value: Any) { base.put(key, value) }

    /**
     * When the game screen went to the background (wall clock ms), 0 while in front: a process Android ends there
     * ([ReportSender] sweepOpen) is sent with how long it had been in the background (bgSeconds), not as a problem in
     * play (reports 909 and 1102, 2026-12-05: a Thor in the background two hours before the kill).
     */
    private var bgSince = 0L
    @Synchronized fun background(now: Long) { bgSince = now; note("lifecycle", "background") }
    @Synchronized fun foreground() { bgSince = 0L; note("lifecycle", "foreground") }

    /** The session as sent, ended by "quit" or "crash"; the gpu and driver stay in it for the sender. */
    @Synchronized fun event(ended: String): JSONObject = JSONObject(base.toString()).apply {
        put("type", "session")
        put("seconds", seconds)
        if (play.sustained) put("steadyPlayIssue", true)
        if (play.startupIssue) put("startupPlayIssue", true)
        if (play.startupIssue || play.sustained) put("playPhases", play.summary())
        if (ms >= 1000) {
            put("emuFps", round1(run * 1000.0 / ms))
            put("drawnFps", round1(drawn * 1000.0 / ms))
            put("dupes", round1((run - drawn).coerceAtLeast(0) * 1000.0 / ms))
        }
        put("frames", allDrawn)
        stats?.let { putNative(this, it) }
        put("ended", ended)
        put("diagnostics", JSONObject(evidence.toString()).apply {
            put("background", bgSince > 0)
            if (history.isNotEmpty()) put("history", org.json.JSONArray(history.toList()))
            if (ended != "crash") put("exit", if (ended == "next" && has("restart")) "planned" else ended)
        })
        if (bgSince > 0) put("bgSince", bgSince)
    }

    private var done = false

    /** The session so far, for when the process ends without [finish]. Any thread; nothing once finished. */
    @Synchronized fun writeOpen() { if (!done && allowed()) try {
        ReportFiles.write(openFile, event("crash").put("observedAt", System.currentTimeMillis()).toString())
    } catch (_: java.io.IOException) { /* Retry at the next mark, leaving the previous snapshot intact. */ } }

    /**
     * The game screen closed: the session waits in pending/ for the next send, if [keep] says it's worth sending. [ended]:
     * "quit", "next" (Joey64 restarts the process for another game or for settings) or "stuck" (the core hung in a frame).
     */
    @Synchronized fun finish(ended: String = "quit") {
        if (done) return
        done = true
        if (allowed() && (keep(seconds, allDrawn) || evidence.has("restart") || evidence.has("reason") || ended == "stuck")) {
            val snapshot = event(ended)
            try {
                ReportFiles.write(File(pendingDir, "${System.currentTimeMillis()}-${openFile.nameWithoutExtension}.json"), snapshot.toString())
            } catch (_: java.io.IOException) {
                try { ReportFiles.write(openFile, snapshot.put("finished", true).toString()) } catch (_: java.io.IOException) {}
                return
            }
        }
        openFile.delete()
    }

    companion object {
        /** Less than this is a game started to check something: not worth a session. */
        const val MIN_SECONDS = 20L
        /** A game that ran this long and drew fewer than [BOOT_FRAMES] frames didn't boot: kept, it's what we most need to see. */
        const val BOOT_SECONDS = 5L
        const val BOOT_FRAMES = 60L

        fun keep(seconds: Long, frames: Long) = seconds >= MIN_SECONDS || (seconds >= BOOT_SECONDS && frames < BOOT_FRAMES)

        /** NativeBridge.sessionStats' order; -1 (or a missing value) means not known, left out. */
        fun putNative(o: JSONObject, v: DoubleArray) {
            fun at(i: Int) = v.getOrNull(i)?.takeIf { it >= 0 && !it.isNaN() }
            at(0)?.let { o.put("underruns", it.toLong()) }
            at(1)?.let { o.put("lagMs", round1(it)) }
            at(2)?.let { o.put("lagMaxMs", round1(it)) }
            at(3)?.let { o.put("thermalMax", it.toInt()) }
            at(4)?.let { o.put("headroomMax", Math.round(it * 100) / 100.0) }
            at(5)?.let { o.put("thermalDrops", it.toInt()) }
            at(6)?.let { o.put("rdpSync", it >= 1) }
            at(7)?.let { o.put("cpuCore", if (it >= 1) "interpreter" else "dynarec") }
            at(8)?.let { o.put("firstFrameMs", it.toLong()) }
            val timed = at(9) ?: 0.0
            if (timed > 0) {
                at(10)?.let { o.put("p95Ms", it.toInt()) }
                at(11)?.let { o.put("p99Ms", it.toInt()) }
                at(12)?.let { o.put("slowFrames", it.toLong()) }
                o.put("framesTimed", timed.toLong())
            }
        }
        private fun round1(v: Double) = Math.round(v * 10) / 10.0
    }
}

