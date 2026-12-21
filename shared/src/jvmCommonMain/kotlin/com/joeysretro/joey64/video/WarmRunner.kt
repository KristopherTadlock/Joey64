package com.joeysretro.joey64.video

import com.joeysretro.joey64.GpuRules
import com.joeysretro.joey64.JLog
import java.io.File

/**
 * Pipeline warm-up's shared core (item 11 section 9): the pure parts
 * (key/done line, family and rule-games files, progress parsing, the
 * checkpoint watcher, the driver pick) and the run itself over a [WarmHost].
 * Android runs it in :warm/:warm2 with its driver chain; Linux as
 * `joey64 --warm` with the system driver only (so --warm2 exits at once:
 * "no rule game needs another driver").
 */
object WarmRunner {
    const val TAG = "Joey64Warm"
    const val LIST_ASSET = "pipelines/common.bin"
    const val RETRIED = "retried"
    /** [key]'s field of the driver Auto last ran, and what a run on a tested GPU writes there. */
    const val AUTO_RAN = 4
    const val TESTED = "tested"
    /** The core's result for a warm-up stopped early: built pipelines saved, not done. */
    const val RC_STOPPED = 3
    const val PROGRESS_MS = 100L
    const val STALE_MS = 3000L
    const val WINDOW_MS = 300L
    const val FAR_MS = 1_000L
    const val CHECKPOINT_GRACE_MS = 3_000L
    const val CHECKPOINT_KILL_MS = 2_000L

    /**
     * What a run depends on: the install id, Settings' renderer/driver/
     * resolution, the driver Auto last ran, the OS build stamp (Android:
     * Build.FINGERPRINT's hash; Linux: kernel release + Mesa version from
     * the probe's driver field), the pipeline-records count and failed picks.
     */
    fun key(install: String, renderer: String, driver: String, resolution: Int,
            autoRan: String, osStamp: String, records: Int, failed: String): String =
        "$install|$renderer|$driver|$resolution|$autoRan|$osStamp|$records|$failed"

    /** [key]'s last field: this install's failed picks, sorted, or "-". */
    fun failedKey(driverFailed: String?, install: String): String =
        GpuRules.failedPicks(driverFailed, install).toSortedMap().entries.joinToString(",") { "${it.key}:${it.value}" }.ifEmpty { "-" }

    private val FAMILY = Regex("[a-z]+[0-9a-z]*")
    private val MD5 = Regex("[0-9a-f]{32}")

    fun readFamily(f: File): String? = try { f.readText().trim().takeIf { FAMILY.matches(it) } } catch (_: Exception) { null }
    fun readRuleGames(f: File): List<String> =
        try { f.readLines().map { it.trim().lowercase() }.filter { MD5.matches(it) }.distinct() } catch (_: Exception) { emptyList() }

    /** [text] into [f] whole: a temp file beside it, then a rename over it. */
    @Synchronized fun writeWhole(f: File, text: String): Boolean = try {
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ".tmp")
        tmp.writeText(text)
        java.nio.file.Files.move(tmp.toPath(), f.toPath(),
            java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        true
    } catch (_: Exception) { try { File(f.path + ".tmp").delete() } catch (_: Exception) {}; false }

    fun noteRuleGamesIn(f: File, games: List<String>) {
        if (games.isEmpty()) { if (f.exists()) f.delete(); return }
        if (readRuleGames(f) != games || !f.isFile) writeWhole(f, games.joinToString("\n", postfix = "\n"))
    }

    fun noteFamilyIn(f: File, key: String) { if (readFamily(f) != key) writeWhole(f, "$key\n") }

    /**
     * The kept line "<key> <uuid|none> <rc> <ms> <what>[ retried]": a failed
     * run counts as not done once, its second failure is [RETRIED] and then
     * counts as done. "none": nothing to warm on this setup.
     */
    fun doneLine(line: String, key: String, cacheThere: (String) -> Boolean): Boolean {
        val p = line.split(' ')
        if (p.size < 2 || !sameKey(p[0], key)) return false
        if ((p.getOrNull(2)?.toIntOrNull() ?: 0) < 0) return p.contains(RETRIED)
        return p[1] == "none" || cacheThere(p[1])
    }

    fun failedBefore(line: String?, key: String): Boolean {
        val p = line?.trim()?.split(' ') ?: return false
        return p.size >= 3 && sameKey(p[0], key) && (p[2].toIntOrNull() ?: 0) < 0
    }

    private fun sameKey(kept: String, now: String): Boolean {
        val a = kept.split('|'); val b = now.split('|')
        return a.size == b.size && a.indices.all { i -> a[i] == b[i] || (i == AUTO_RAN && a[i] == TESTED) }
    }

    fun keptKey(key: String, tested: Boolean): String =
        if (!tested) key else key.split('|').toMutableList().also { if (it.size > AUTO_RAN) it[AUTO_RAN] = TESTED }.joinToString("|")

    /**
     * The driver the warm-up builds for, as the game screen will pick it
     * (Android's chain; Linux never calls this — it has only the system driver).
     */
    fun warmDriver(pickId: String?, failed: Map<String, String>, autoRan: String?, auto: GpuRules.Driver,
                   chain: List<GpuRules.Driver>, tested: Boolean, cpuLse: Boolean, sdk: Int): GpuRules.Driver {
        val pick = pickId?.let { GpuRules.Driver.byId(it) }
        val pickFailed = pickId != null && (failed[pickId] != null || pick?.let { !GpuRules.runsOnCpu(it, cpuLse) || !GpuRules.runsOnOs(it, sdk) } == true)
        if (pick != null && !pickFailed) return pick
        if (pickFailed) return GpuRules.Driver.byId(autoRan)?.takeIf { it.id != pickId } ?: auto
        return (if (tested) null else GpuRules.Driver.byId(autoRan)?.takeIf { it in chain }) ?: chain.firstOrNull() ?: GpuRules.Driver.SYSTEM
    }

    data class Running(val pid: Int, val built: Int, val queued: Int, val driver: String, val scale: Int,
                       val startAt: Long = 0, val windowBuilt: Int = 0, val windowMs: Long = 0, val second: Boolean = false)

    /** Null = wait for it; else why it is clearly far from done and should stop now. */
    fun farFromDone(r: Running, now: Long, budgetMs: Long): String? {
        val left = (r.queued - r.built).coerceAtLeast(0)
        val ran = if (r.startAt > 0) now - r.startAt else 0L
        if (r.queued > 0 && left == 0) return null
        if (r.windowMs >= WINDOW_MS * 2 / 3) {
            val gained = r.built - r.windowBuilt
            if (gained > 0) {
                val projected = left.toLong() * r.windowMs / gained
                return if (projected > budgetMs) "about $projected ms left at ${r.built} of ${r.queued}, ${ran} ms in" else null
            }
            if (r.windowMs >= WINDOW_MS && ran >= FAR_MS) return "no build in ${r.windowMs} ms at ${r.built} of ${r.queued}, ${ran} ms in"
        }
        return null
    }

    fun parseProgress(line: String, now: Long): Running? {
        val p = line.split(' ')
        if (p.size < 6) return null
        val pid = p[0].toIntOrNull() ?: return null
        val at = p[1].toLongOrNull() ?: return null
        if (now - at > STALE_MS || at - now > STALE_MS) return null
        return Running(pid, p[2].toIntOrNull() ?: 0, p[3].toIntOrNull() ?: 0, p[4], p[5].toIntOrNull() ?: 0,
            p.getOrNull(6)?.toLongOrNull() ?: 0, p.getOrNull(7)?.toIntOrNull() ?: 0, p.getOrNull(8)?.toLongOrNull() ?: 0)
    }

    enum class CheckpointStep { WAIT, ENDED, STOP, KILL }

    fun checkpointStep(ms: Long, alive: Boolean, stoppedAt: Long): CheckpointStep = when {
        !alive -> CheckpointStep.ENDED
        stoppedAt < 0 -> if (ms >= CHECKPOINT_GRACE_MS) CheckpointStep.STOP else CheckpointStep.WAIT
        ms - stoppedAt >= CHECKPOINT_KILL_MS -> CheckpointStep.KILL
        else -> CheckpointStep.WAIT
    }

    fun ruleFamily(pref: String?, warmFamily: String?): String? = pref?.ifEmpty { null } ?: warmFamily

    fun waitFor(same: Boolean, ruleDriver: String?, second: Boolean, driver: String): Boolean =
        same && if (ruleDriver == null) !second else second && driver == ruleDriver

    /** One warm-up run's outcome, kept as the done line. */
    data class Result(val uuid: String?, val rc: Int, val ms: Long, val what: String, val tested: Boolean = false) {
        companion object {
            fun none(why: String): Result { JLog.i(TAG, "pipeline warm-up: nothing to do ($why)"); return Result(null, 2, 0, why.replace(' ', '_')) }
        }
    }

    /**
     * What one platform's warm-up supplies. [plan] decides (probe, driver,
     * settings env, lists) or returns a [Result.none]; [warm] is the host's
     * warmPipelines call. Progress/stop files are the caller's (Android's
     * service, Linux's WarmMain), as is writing the done line.
     */
    interface WarmHost {
        class Plan(val corePath: String, val cacheFolder: File, val listPath: String?,
                   val scale: Int, val helpers: Int, val driverId: String, val tested: Boolean,
                   val env: List<GpuRules.Setting>)
        fun plan(): Any // Plan or Result
        fun setEnv(key: String, value: String)
        fun warm(plan: Plan): String // NativeBridge.warmPipelines' "<rc>|<what>"
        fun nowMs(): Long = System.currentTimeMillis()
    }

    /** Run one warm-up: apply the plan's env, build, parse the core's answer. */
    fun run(host: WarmHost): Result {
        val t0 = host.nowMs()
        val plan = when (val p = host.plan()) {
            is Result -> return p
            is WarmHost.Plan -> p
            else -> return Result(null, -99, 0, "exception")
        }
        for (st in plan.env) if (!st.coreOption) host.setEnv(st.key, st.value)
        val out = host.warm(plan)
        val rc = out.substringBefore('|').toIntOrNull() ?: -99
        val what = out.substringAfter('|')
        val uuid = Regex("uuid=([0-9a-f]{32})").find(what)?.groupValues?.get(1)
        val ms = host.nowMs() - t0
        JLog.i(TAG, "pipeline warm-up: rc $rc in $ms ms: $what")
        return Result(uuid, rc, ms, "${plan.driverId},${what.replace(' ', ',')}", plan.tested)
    }

    /** The done line for [result] under [key], with the one-retry rule against the previous line. */
    fun doneLineFor(key: String, result: Result, previousLine: String?): String {
        val kept = keptKey(key, result.tested)
        val again = result.rc < 0 && failedBefore(previousLine, kept)
        return "$kept ${result.uuid ?: "none"} ${result.rc} ${result.ms} ${result.what}${if (again) " " + RETRIED else ""}\n"
    }
}
