package com.joeysretro.joey64.video

import android.net.Uri
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.launcher.storage.DataFolders
import com.joeysretro.joey64.launcher.storage.DataKind
import com.joeysretro.joey64.launcher.storage.current
import com.joeysretro.joey64.launcher.storage.openFd
import java.io.File

private const val TAG = "TexPacks"

/** The open .hts the core reads through /proc/self/fd (one game at a time). */
@Volatile private var heldFd: android.os.ParcelFileDescriptor? = null

private fun releaseHeld() {
    heldFd?.let { try { it.close() } catch (e: Exception) {} }
    heldFd = null
}

/**
 * Gets [p] ready for the core, named after [romName] (the game's header name exactly: the core looks for
 * `<romName>_HIRESTEXTURES.hts` or `<romName>/` where case counts, while packs are matched without it). A .hts is
 * opened through its folder's grant and linked as `run/<romName>_HIRESTEXTURES.hts` (the descriptor stays open for
 * the process; the core reads the descriptor it points to), checked through the descriptor to load whole (else GLideN64
 * would write an empty cache over it); a PNG pack runs from its conversion folder.
 */
fun TexPackStore.prepare(context: android.content.Context, p: TexPack, romName: String): TexPackStore.Prep {
    releaseHeld()
    // In the data folder's textures/: read there through a descriptor, as a pack read in place.
    p.kept?.let { name ->
        val pfd = try { DataFolders.current(context).openFd(DataKind.Textures, name, "r") } catch (e: Exception) {
            JLog.w(TAG, "texture packs: can't open textures/$name: $e"); null } ?: return TexPackStore.NotReady(TexPackStore.Why.Unreachable)
        return linked(pfd, p, romName, name)
    }
    // A .hts still being copied in (queue 5ad) is read where it is meanwhile; its pick's grant is held until it's in.
    if (p.converts && !(p.copies && !isConverted(p))) {
        // A copied or taken-out .hts the core can't load whole is never handed over (audit 0.2.9: GLideN64 writes an
        // empty cache over a pack it can't load, and conv/ is writable): it goes, so it's copied again.
        val made = converted(p)
        if (made != null && !p.png && TexPacks.htsWhole(made) && !TexPacks.htsLoads(made)) {
            JLog.w(TAG, "texture packs: ${made.name} of ${p.shown} doesn't load whole, made again")
            convDir(p).deleteRecursively()
            return TexPackStore.NotReady(TexPackStore.Why.NotCopied)
        }
        // Renamed only once it's made (audit 0.2.9): a header name differing in case renamed the folder the
        // converter was copying PNGs into.
        if (!playable(p)) return TexPackStore.NotReady(TexPackStore.Why.NotCopied)
        nameFor(p, romName)
        return TexPackStore.Ready(convDir(p), p)
    }
    val pfd = try { context.contentResolver.openFileDescriptor(Uri.parse(p.id), "r") } catch (e: Exception) { JLog.w(TAG, "texture packs: can't open ${p.file}: $e"); null }
        ?: return TexPackStore.NotReady(TexPackStore.Why.Unreachable)
    return linked(pfd, p, romName, p.file)
}

/** [pfd] (held for the process) linked as `run/<romName>_HIRESTEXTURES.hts` and checked to load whole through it. */
private fun TexPackStore.linked(pfd: android.os.ParcelFileDescriptor, p: TexPack, romName: String, shownFile: String): TexPackStore.Prep {
    val run = File(dir, "run")
    run.deleteRecursively(); run.mkdirs()
    heldFd = pfd
    val link = File(run, romName + TexPacks.SUFFIX)
    val why = try {
        android.system.Os.symlink("/proc/self/fd/${pfd.fd}", link.path)
        if (htsLoadableFd(pfd.fileDescriptor)) null else { JLog.w(TAG, "texture packs: $shownFile isn't a pack the core loads whole"); TexPackStore.Why.NotAPack }
    } catch (e: Exception) { JLog.w(TAG, "texture packs: can't read $shownFile: $e"); TexPackStore.Why.Unreachable }
    if (why == null) return TexPackStore.Ready(run, p)
    releaseHeld()
    run.deleteRecursively()
    return TexPackStore.NotReady(if (p.copies && p.kept == null) TexPackStore.Why.NotCopied else why)
}


/** [TexPacks.htsLoadable] for an open descriptor, read with pread (its offset untouched). */
fun htsLoadableFd(fd: java.io.FileDescriptor): Boolean =
    TexPacks.htsLoadable(android.system.Os.fstat(fd).st_size) { pos, dst ->
        var done = 0
        while (done < dst.size) {
            val n = android.system.Os.pread(fd, dst, done, dst.size - done, pos + done)
            if (n <= 0) throw java.io.EOFException()
            done += n
        }
    }
