package com.joeysretro.joey64.video

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.launcher.host.JoeyPlatform
import com.joeysretro.joey64.launcher.storage.DataFolder
import com.joeysretro.joey64.launcher.storage.DataFolderRules
import com.joeysretro.joey64.launcher.storage.DataKind
import com.joeysretro.joey64.launcher.storage.DirSpace
import com.joeysretro.joey64.launcher.storage.FileCopy
import com.joeysretro.joey64.launcher.storage.TextureDestination
import java.io.Closeable
import java.io.File

/**
 * What a platform's texture-pack helper process supplies (item 11 section 8):
 * Android's foreground service (notifications, wake lock, waits beside a
 * game) and Linux's `--texconv` helper (stop file, results file, exits
 * before a game). Everything else — the loop and its steps — is
 * [TexConvertRunner], written once.
 */
interface TexConvHost {
    val platform: JoeyPlatform
    fun corePath(): String
    /** The packs waiting to convert ([TexPending.pending] on both platforms). */
    fun pending(store: TexPackStore): List<TexJob>
    fun jobFor(id: String): TexJob?
    /** Progress for the user: Android's ongoing notification; Linux reads status.json, so a no-op. */
    fun running(status: TexConvStatus)
    /** Finished packs: Android's result notifications; Linux's results.json. */
    fun results(ready: List<TexJob>, room: Map<String, Pair<Long, Long>>)
    /** Android: partial wake lock. Linux: item 13's seam (no-op until then). */
    fun keepAwake(on: Boolean)
    /** The game being played (its title), or null. Android waits; Linux's [stopAsked] ends the run instead. */
    fun gameRunning(store: TexPackStore): String?
    /** Linux: the stop file (or a game running). Android: false (it waits). */
    fun stopAsked(): Boolean
    /** Android's foreground-service time limit ran out. */
    fun timedOut(): Boolean = false
    /** A core build is in flight (Android ends its process on timeout/removal then). */
    fun onBuilding(on: Boolean) {}
    /** The pack was removed while the core builds it: an exception can't stop native code,
     *  so Android ends its helper process; Linux's watcher does the same. */
    fun removedWhileBuilding() {}
    /** A pack's earlier result note no longer holds (Android cancels it). */
    fun cancelResult(packId: String) {}
    /** Where TextureDestination publishes the picked data folder (Android: noBackupFilesDir). */
    fun destinationRoot(): File
    /** The .htc to convert: a path the core can open, and how to close it. [extracted] when it came out of an archive. */
    fun openHtc(pack: TexPack, extracted: File?): HtcSource?
    class HtcSource(val path: String, private val onClose: () -> Unit = {}) : Closeable {
        override fun close() = onClose()
    }
    // The core calls, fakeable in tests; the real ones are TexBuild's.
    fun build(dir: String, rom: String, l: TexBuild.Listener): Int = TexBuild.build(corePath(), dir, rom, l)
    fun htc(htc: String, out: String, l: TexBuild.Listener): Int = TexBuild.htc(corePath(), htc, out, l)
    fun repack(hts: String, out: String, l: TexBuild.Listener): Int = TexBuild.repack(corePath(), hts, out, l)
    fun coreSupported(): Boolean = TexBuild.supported(corePath())
}

/** Which packs wait to convert, shared: named after the library game's header name when there is one. */
object TexPending {
    fun pending(platform: JoeyPlatform, store: TexPackStore = TexPackStore(platform)): List<TexJob> {
        val index = store.index() ?: return emptyList()
        index.forEach { store.endCrashedRepack(it) }
        // Made ones still in conv/ move to the picked data folder's textures/ (2026-12-07).
        val todo = index.filter { it.converts && ((!store.isConverted(it) && !store.isCopied(it)) || store.needsRepack(it) || store.needsKeep(it)) }
        if (todo.isEmpty()) return emptyList()
        val db = platform.libraryDb
        val games = try { db.libraryGames().filter { !it.packName.isNullOrEmpty() && it.hiddenAt == null }.groupBy { it.packName!!.uppercase() } }
            catch (e: Exception) { emptyMap() }
        val launcher by lazy { com.joeysretro.joey64.launcher.library.GameLauncher(platform, db) }
        return todo.map { p ->
            val g = games[p.packName.uppercase()]?.firstOrNull() ?: return@map TexJob(p, p.packName, null, p.shown)
            TexJob(p, g.packName!!, try { launcher.saveNameFor(g) } catch (e: Exception) { null }, g.title)
        }
    }

    fun jobFor(platform: JoeyPlatform, id: String): TexJob? = pending(platform).firstOrNull { it.pack.id == id }
        ?: TexPackStore(platform).index()?.firstOrNull { it.id == id }?.let { p -> TexJob(p, p.packName, null, p.shown) }
}

/**
 * Converts PNG packs in the background: copies a pack's PNGs into Joey64's
 * storage (picking up where it left off), then has the core make the .hts
 * from them ([TexBuild]), one pack at a time, outside play. A pack with no
 * room waits for room (tried again when Joey64 next opens) instead of
 * failing. `status.json` keeps its format on both platforms.
 */
class TexConvertRunner(private val host: TexConvHost) {
    private val store = TexPackStore(host.platform) { TextureDestination.current(host.destinationRoot()) }
    @Volatile private var status = TexConvStatus(null, 0, emptyMap(), emptyMap(), 0)
    private var lastWrite = 0L
    private var lastPlayCheck = 0L
    private var playingTitle: String? = null
    @Volatile var curJob: TexJob? = null
        private set
    @Volatile private var building = false

    /** The run was asked to stop (Linux stop file / Android time limit): the pack is not marked converted. */
    class Stopped : RuntimeException()
    /** The pack being converted was removed: it stops at its next step; TexPackStore.tidy deletes what it wrote. */
    class Removed : RuntimeException()

    private fun stopped() = host.stopAsked() || host.timedOut()

    /** One pass over the waiting packs. Returns when none are left or a stop was asked. */
    fun runAll() {
        val done = HashSet<String>()
        val room = HashMap<String, Pair<Long, Long>>()
        val failed = HashMap<String, TexFail>()
        val ready = ArrayList<TexJob>()
        try {
            while (!stopped()) {
                val jobs = host.pending(store).filter { it.pack.id !in done }
                val job = jobs.firstOrNull() ?: break
                done.add(job.pack.id)
                store.lastingFailure(job.pack)?.let { why ->
                    failed[job.pack.id] = why
                    JLog.i(TAG, "texture packs: ${job.pack.shown} not tried again: $why (Remove and Add it to try again)")
                    continue
                }
                val (need, free) = store.room(job.pack)
                // A pack that plays already doesn't wait for room for its LZ4 pass: it's skipped until there is room.
                if (free < need && store.needsRepack(job.pack)) {
                    JLog.i(TAG, "texture packs: ${job.pack.shown} LZ4 pass skipped: needs ${TexPacks.sizeLabel(need)}, ${TexPacks.sizeLabel(free)} free")
                    continue
                }
                if (free < need) {
                    JLog.w(TAG, "texture packs: ${job.pack.shown} waits for room: needs ${TexPacks.sizeLabel(need)}, ${TexPacks.sizeLabel(free)} free")
                    room[job.pack.id] = need to free
                    publish(status.copy(cur = null, room = room.toMap()), force = true)
                    continue
                }
                failed.remove(job.pack.id)
                // One pack's crash ends only that pack (audit 0.2.9).
                // A pack made before the LZ4 pass gets only that pass, and no "is ready" note after it.
                val onlyLz4 = store.isConverted(job.pack)
                curJob = job
                val why = try { convert(job, jobs.size - 1, room, failed) } catch (e: Stopped) { throw e } catch (e: Removed) {
                    JLog.i(TAG, "texture packs: ${job.pack.shown} was removed, stopped"); store.tidy(); continue
                } catch (e: Throwable) {
                    JLog.e(TAG, "texture packs: ${job.pack.shown} stopped: $e"); TexFail.crashed(e)
                } finally { curJob = null }
                if (!stillListed(job)) { JLog.i(TAG, "texture packs: ${job.pack.shown} was removed, stopped"); store.tidy(); continue }
                if (why == null) { if (!onlyLz4) ready.add(job); store.noteFailure(job.pack, null) }
                else {
                    failed[job.pack.id] = why
                    if (!why.reason.retried) store.noteFailure(job.pack, why)
                    JLog.w(TAG, "texture packs: ${job.pack.shown} not converted: $why")
                }
            }
        } catch (e: Stopped) {
            JLog.i(TAG, "texture packs: stopped (asked to stop); goes on next run")
        } catch (e: Throwable) {
            JLog.e(TAG, "texture packs: conversion stopped: $e")
        } finally {
            publish(TexConvStatus(null, 0, room.toMap(), failed.toMap(), System.currentTimeMillis()), force = true)
            host.keepAwake(false)
            host.results(ready, room)
        }
    }

    private fun stillListed(job: TexJob) = store.index()?.any { it.id == job.pack.id } != false

    /** One pack: made ([make]), then moved to the picked data folder's textures/ ([keep]). Null when ready. */
    private fun convert(job: TexJob, after: Int, room: Map<String, Pair<Long, Long>>, failed: Map<String, TexFail>): TexFail? {
        if (!store.isConverted(job.pack) || store.needsRepack(job.pack))
            make(job, after, room, failed)?.let { return it }
        if (!store.needsKeep(job.pack)) return null
        val lease = TextureDestination.acquire(host.destinationRoot()) ?: return TexFail(TexFail.Reason.NotCopied)
        return lease.use { keep(job, after, room, failed) }
    }

    /** [job]'s made .hts copied from conv/ to the data folder's textures/, waiting while a game is played. Step 5. */
    private fun keep(job: TexJob, after: Int, room: Map<String, Pair<Long, Long>>, failed: Map<String, TexFail>): TexFail? {
        val p = job.pack
        val hts = store.converted(p) ?: return null
        val tree = TextureDestination.current(host.destinationRoot()) ?: return null
        val folder = DataFolder.of(host.platform, tree)
        if (folder.isInternal) return null
        val total = hts.length()
        fun cur(done: Long) = TexConvStatus.Cur(p.id, p.shown, 5, done, total, playingTitle)
        publish(TexConvStatus(cur(0), after, room, failed, 0), force = true)
        host.keepAwake(true)
        hold(job, after)
        if (stopped()) throw Stopped()
        val space = folder.space
        DataFolderRules.hideFromGallery(space, listOf(DataKind.Textures))
        val dir = DataKind.Textures.dir
        val local = DirSpace(hts.parentFile!!)
        val name = try {
            store.keptName(space, p, total) { n -> FileCopy.sameContent(local, listOf(hts.name), space, listOf(dir, n)) }
        } catch (e: Exception) { JLog.w(TAG, "texture packs: can't read the data folder's textures/: $e"); return TexFail(TexFail.Reason.NotCopied) }
        val t0 = System.currentTimeMillis()
        if (!space.exists(listOf(dir, name))) {
            var done = 0L
            val ok = try {
                java.io.FileInputStream(hts).use { raw ->
                    val counted = object : java.io.FilterInputStream(raw) {
                        override fun read(b: ByteArray, off: Int, len: Int): Int {
                            val n = super.read(b, off, len)
                            if (n > 0) {
                                val before = done shr 24
                                done += n
                                if (done shr 24 != before) { publish(status.copy(cur = cur(done))); hold(job, after); if (stopped()) throw Stopped() }
                            }
                            return n
                        }
                    }
                    FileCopy.createChecked(counted, space, listOf(dir, name))
                }
            } catch (e: Stopped) { throw e } catch (e: Removed) { throw e } catch (e: Exception) {
                JLog.w(TAG, "texture packs: moving ${p.shown} to the data folder: $e"); false }
            if (!ok) { JLog.w(TAG, "texture packs: ${p.shown} couldn't be copied to the data folder, it plays from Joey64's storage meanwhile"); return TexFail(TexFail.Reason.NotCopied) }
        }
        hold(job, after)
        if (!keptPackMatches(hts, total, space, name)) return TexFail(TexFail.Reason.NotCopied)
        hold(job, after)
        if (stopped()) throw Stopped()
        if (!store.markKept(p, name, total, space)) return TexFail(TexFail.Reason.NotCopied)
        JLog.i(TAG, "texture packs: ${p.shown} in the data folder (${TexPacks.sizeLabel(total)}) in ${(System.currentTimeMillis() - t0) / 1000} s")
        return null
    }

    /** One pack: copy, then build. Null when it's made, else why not. */
    private fun make(job: TexJob, after: Int, room: Map<String, Pair<Long, Long>>, failed: Map<String, TexFail>): TexFail? {
        val p = job.pack
        fun cur(step: Int, done: Long, total: Long) = TexConvStatus.Cur(p.id, p.shown, step, done, total, playingTitle)
        if (store.needsRepack(p)) return repackOnly(job, after, room, failed)
        host.cancelResult(p.id)
        if (p.copies) return copyIn(job, after, room, failed)
        if (p.takenOut) return takeOut(job, after, room, failed)
        if (p.htc) return convertHtc(job, after, room, failed)
        publish(TexConvStatus(cur(1, 0, p.size), after, room, failed, 0), force = true)
        host.keepAwake(true)
        val copied = if (p.archiveUri != null) pngsFromArchive(job, after) { d, t -> publish(status.copy(cur = cur(1, d, t))) }
            else store.copyPngs(p, job.romName, { d, t -> publish(status.copy(cur = cur(1, d, t))) }, { hold(job, after); if (stopped()) throw Stopped() })
        if (stopped()) throw Stopped()
        if (copied.why != null) return copied.why
        // Step 2: the core makes the .hts, outside play.
        if (!host.coreSupported()) {
            JLog.w(TAG, "texture packs: this core can't make packs outside play; ${p.shown} is made at the game's next start")
            store.markCopied(p)
            return null
        }
        hold(job, after)
        if (stopped()) throw Stopped()
        publish(status.copy(cur = cur(2, 0, copied.pngs.toLong())), force = true)
        val t0 = System.currentTimeMillis()
        building = true; host.onBuilding(true)
        val n = try {
            host.build(store.convDir(p).path, job.romName) { k ->
                publish(status.copy(cur = cur(2, k.toLong(), copied.pngs.toLong())))
                hold(job, after)
                if (stopped()) throw Stopped()
            }
        } finally { building = false; host.onBuilding(false) }
        if (stopped()) throw Stopped()
        val hts = store.converted(p)
        if (n <= 0 || hts == null || !TexPacks.htsLoads(hts)) return TexFail(TexFail.Reason.NotMade)
        store.dropPngs(p)
        JLog.i(TAG, "texture packs: ${p.shown} made into ${hts.name} (${TexPacks.sizeLabel(hts.length())}, $n textures) in ${(System.currentTimeMillis() - t0) / 1000} s")
        repack(job, after, hts)
        return null
    }

    private fun repackOnly(job: TexJob, after: Int, room: Map<String, Pair<Long, Long>>, failed: Map<String, TexFail>): TexFail? {
        val p = job.pack
        val hts = store.converted(p) ?: return null
        publish(TexConvStatus(TexConvStatus.Cur(p.id, p.shown, 3, 0, hts.length(), playingTitle), after, room, failed, 0), force = true)
        host.keepAwake(true)
        repack(job, after, hts)
        return null
    }

    /** The LZ4 pass over a made .hts, into `<name>.lz4tmp`, checked, renamed over it. Any failure keeps [hts]. */
    private fun repack(job: TexJob, after: Int, hts: File) {
        val p = job.pack
        val total = hts.length()
        fun cur(done: Long) = TexConvStatus.Cur(p.id, p.shown, 3, done, total, playingTitle)
        val tmp = File(hts.parentFile, hts.name.removeSuffix(TexPacks.SUFFIX) + ".lz4tmp")
        publish(status.copy(cur = cur(0)), force = true)
        hold(job, after)
        if (stopped()) throw Stopped()
        val t0 = System.currentTimeMillis()
        store.markRepacked(p, "trying")
        building = true; host.onBuilding(true)
        val n = try {
            host.repack(hts.path, tmp.path) { kb ->
                publish(status.copy(cur = cur(kb.toLong() shl 10)))
                hold(job, after)
                if (stopped()) throw Stopped()
            }
        } finally { building = false; host.onBuilding(false) }
        if (stopped()) { tmp.delete(); File(store.convDir(p), "lz4").delete(); throw Stopped() }
        val s = (System.currentTimeMillis() - t0) / 1000
        val how = when {
            n == -1 -> "no call in this core"
            n == -2 -> "core not opened"
            n <= 0 -> "not made"
            !TexPacks.htsLoads(tmp) -> "doesn't load"
            !tmp.renameTo(hts) -> "not renamed"
            else -> null
        }
        if (how != null) {
            tmp.delete()
            JLog.w(TAG, "texture packs: ${p.shown} kept as it was, LZ4 pass: $how ($s s)")
            store.markRepacked(p, "kept: $how")
            return
        }
        JLog.i(TAG, "texture packs: ${p.shown} LZ4 pass: ${TexPacks.sizeLabel(total)} -> ${TexPacks.sizeLabel(hts.length())}, $n textures, $s s")
        store.markRepacked(p, "lz4 $n")
    }

    /** A .htc converted entry by entry; one in an archive is taken out first and that copy deleted after. */
    private fun convertHtc(job: TexJob, after: Int, room: Map<String, Pair<Long, Long>>, failed: Map<String, TexFail>): TexFail? {
        val p = job.pack
        fun cur(done: Long) = TexConvStatus.Cur(p.id, p.shown, 3, done, p.size, playingTitle)
        val dir = store.convDir(p)
        val source = File(dir, "source.htc")
        if (p.archiveUri != null) {
            takeOutEntry(job, after, room, failed, source)?.let { return it }
        } else dir.deleteRecursively()
        publish(TexConvStatus(cur(0), after, room, failed, 0), force = true)
        host.keepAwake(true)
        hold(job, after)
        if (stopped()) throw Stopped()
        dir.mkdirs()
        dir.listFiles()?.forEach { if (it != source) it.deleteRecursively() }
        val out = File(dir, job.romName + TexPacks.SUFFIX)
        val src = host.openHtc(p, if (p.archiveUri != null) source else null) ?: return TexFail(TexFail.Reason.Unreadable)
        val t0 = System.currentTimeMillis()
        building = true; host.onBuilding(true)
        val n = try {
            src.use { s ->
                host.htc(s.path, out.path) { kb ->
                    publish(status.copy(cur = cur(kb.toLong() shl 10)))
                    hold(job, after)
                    if (stopped()) throw Stopped()
                }
            }
        } finally { building = false; host.onBuilding(false) }
        source.delete()
        if (stopped()) throw Stopped()
        if (n == -1) return TexFail(TexFail.Reason.NoHtc)
        if (n <= 0 || !out.isFile || !TexPacks.htsLoads(out)) { dir.deleteRecursively(); return TexFail(TexFail.Reason.NotMade) }
        JLog.i(TAG, "texture packs: ${p.shown} (${p.file}) made into ${out.name} (${TexPacks.sizeLabel(out.length())}, $n textures) in ${(System.currentTimeMillis() - t0) / 1000} s")
        repack(job, after, out)
        return null
    }

    /** A .hts in a .zip or .7z: taken out once as `conv/<key>/<romName>_HIRESTEXTURES.hts`; one step. */
    private fun takeOut(job: TexJob, after: Int, room: Map<String, Pair<Long, Long>>, failed: Map<String, TexFail>): TexFail? {
        val p = job.pack
        val out = File(store.convDir(p), job.romName + TexPacks.SUFFIX)
        val t0 = System.currentTimeMillis()
        takeOutEntry(job, after, room, failed, out)?.let { return it }
        if (!TexPacks.htsLoads(out)) { store.convDir(p).deleteRecursively(); return TexFail(TexFail.Reason.NotWhole) }
        JLog.i(TAG, "texture packs: ${p.shown} taken out of ${p.archive} (${TexPacks.sizeLabel(out.length())}) in ${(System.currentTimeMillis() - t0) / 1000} s")
        repack(job, after, out)
        return null
    }

    /** A plain .hts copied into conv/ through `.part`, picking up where it left off; step 5. */
    private fun copyIn(job: TexJob, after: Int, room: Map<String, Pair<Long, Long>>, failed: Map<String, TexFail>): TexFail? {
        val p = job.pack
        fun cur(done: Long) = TexConvStatus.Cur(p.id, p.shown, 5, done, p.size, playingTitle)
        publish(TexConvStatus(cur(0), after, room, failed, 0), force = true)
        host.keepAwake(true)
        hold(job, after)
        if (stopped()) throw Stopped()
        val dir = store.convDir(p)
        dir.mkdirs()
        val out = File(dir, job.romName + TexPacks.SUFFIX)
        val part = dir.listFiles { f -> f.name.endsWith(".part") }?.firstOrNull() ?: File(out.path + ".part")
        dir.listFiles()?.forEach { if (it != part) it.deleteRecursively() }
        val t0 = System.currentTimeMillis()
        val input = host.platform.storage.openRead(p.id) ?: return TexFail(TexFail.Reason.Unreadable)
        try {
            input.use { src ->
                var pos = if (part.isFile) part.length() else 0L
                if (pos > p.size) { part.delete(); pos = 0 }
                if (pos > 0) { JLog.i(TAG, "texture packs: going on with ${p.shown} at ${TexPacks.sizeLabel(pos)}"); skipFully(src, pos) }
                java.io.FileOutputStream(part, true).use { dst ->
                    val buf = ByteArray(1 shl 20)
                    while (pos < p.size) {
                        val n = src.read(buf, 0, minOf(buf.size.toLong(), p.size - pos).toInt())
                        if (n <= 0) break
                        dst.write(buf, 0, n); pos += n
                        publish(status.copy(cur = cur(pos)))
                        hold(job, after)
                        if (stopped()) throw Stopped()
                    }
                }
                if (pos < p.size) return TexFail(TexFail.Reason.Unreadable)
            }
        } catch (e: Stopped) { throw e } catch (e: Removed) { throw e } catch (e: Exception) {
            JLog.w(TAG, "texture packs: copying ${p.shown}: $e"); return TexFail(TexFail.Reason.Unreadable)
        }
        if (!part.renameTo(out)) { dir.deleteRecursively(); return TexFail(TexFail.Reason.NotCopied) }
        if (!TexPacks.htsLoads(out)) { dir.deleteRecursively(); return TexFail(TexFail.Reason.NotWhole) }
        JLog.i(TAG, "texture packs: ${p.shown} copied in (${TexPacks.sizeLabel(out.length())}) in ${(System.currentTimeMillis() - t0) / 1000} s")
        repack(job, after, out)
        return null
    }

    private fun skipFully(src: java.io.InputStream, bytes: Long) {
        var left = bytes
        val buf = ByteArray(64 * 1024)
        while (left > 0) {
            val skipped = src.skip(left)
            if (skipped > 0) { left -= skipped; continue }
            val n = src.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n <= 0) break
            left -= n
        }
    }

    /** Takes [job]'s entry out of its archive to [to] (step 4), through `.part`. Null when it's out. */
    private fun takeOutEntry(job: TexJob, after: Int, room: Map<String, Pair<Long, Long>>, failed: Map<String, TexFail>, to: File): TexFail? {
        val p = job.pack
        fun cur(done: Long) = TexConvStatus.Cur(p.id, p.shown, 4, done, p.size, playingTitle)
        publish(TexConvStatus(cur(0), after, room, failed, 0), force = true)
        host.keepAwake(true)
        hold(job, after)
        if (stopped()) throw Stopped()
        val dir = store.convDir(p)
        dir.deleteRecursively(); dir.mkdirs()
        val why = TexArchives.extract(host.platform, p.archiveUri ?: "", p.archive ?: "", p.size,
            want = { name -> if (name.replace('\\', '/') == p.entry) to else null },
            progress = { d, _ -> publish(status.copy(cur = cur(d))) },
            hold = { hold(job, after); if (stopped()) throw Stopped() })
        if (stopped()) throw Stopped()
        if (why != null) { dir.deleteRecursively(); return why }
        if (!to.isFile) { dir.deleteRecursively(); return TexArchives.NO_PACK }
        return null
    }

    /** Step 1 for a PNG pack in a .zip or .7z: its PNGs taken out into the conversion folder. */
    private fun pngsFromArchive(job: TexJob, after: Int, progress: (Long, Long) -> Unit): TexPackStore.Copied {
        val p = job.pack
        val out = File(store.convDir(p), job.romName)
        var n = 0
        val why = TexArchives.extract(host.platform, p.archiveUri ?: "", p.archive ?: "", p.size.coerceAtLeast(1),
            want = { name -> if (TexPacks.pngsOf(p, name)) { n++; File(out, name.replace('\\', '/').removePrefix(p.entry ?: "")) } else null },
            progress = progress,
            hold = { hold(job, after); if (stopped()) throw Stopped() })
        if (stopped()) throw Stopped()
        if (why != null) return TexPackStore.Copied(n, why)
        if (n == 0) return TexPackStore.Copied(0, TexFail(TexFail.Reason.NoPngs))
        JLog.i(TAG, "texture packs: $n PNGs of ${p.shown} taken out of ${p.archive} for converting")
        return TexPackStore.Copied(n, null)
    }

    /**
     * Between steps (at most once a second): a removed pack stops at once; a
     * stop ask throws [Stopped]; while a game is played Android waits here
     * (Linux's stopAsked is already true then, so it never waits beside a game).
     */
    private fun hold(job: TexJob, after: Int) {
        val now = System.currentTimeMillis()
        if (now - lastPlayCheck < 1000) return
        lastPlayCheck = now
        if (!stillListed(job)) {
            if (building) { JLog.i(TAG, "texture packs: ${job.pack.shown} was removed while being made"); host.removedWhileBuilding() }
            throw Removed()
        }
        if (stopped()) throw Stopped()
        var waited = false
        while (!stopped()) {
            val game = host.gameRunning(store) ?: break
            if (!waited) { waited = true; host.keepAwake(false); JLog.i(TAG, "texture packs: waiting while $game is played") }
            playingTitle = game
            status.cur?.let { publish(status.copy(cur = it.copy(playing = game), after = after), force = true) }
            Thread.sleep(2000)
        }
        if (stopped()) throw Stopped()
        if (waited) {
            playingTitle = null
            status.cur?.let { publish(status.copy(cur = it.copy(playing = null)), force = true) }
            host.keepAwake(true)
            JLog.i(TAG, "texture packs: going on with ${job.pack.shown}")
        }
    }

    /** Writes status.json (at most twice a second unless [force]) and tells the host. */
    private fun publish(s: TexConvStatus, force: Boolean = false) {
        val now = System.currentTimeMillis()
        status = s.copy(at = now)
        if (force || now - lastWrite >= 500) { lastWrite = now; StoreFiles.writeJson(store.statusFile, status.toJson(), TAG) }
        host.running(status)
    }

    private companion object { const val TAG = "Joey64TexPacks" }
}
