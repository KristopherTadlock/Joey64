package com.joeysretro.joey64.linux.video

import com.joeysretro.joey64.JLog
import java.io.File
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.StandardOpenOption

/**
 * Item 11 sections 8-9: the Linux helper processes (`joey64 --texconv`,
 * `joey64 --warm`). One instance by flock, never beside a game: before
 * game mode the launcher writes the stop file, waits up to 2 s for the
 * lock to free, then SIGKILLs the helper (a .hts cut short is made again
 * next run; the PNG copy resumes where it stopped).
 */
object HelperProcess {
    private const val TAG = "Joey64Video"

    /** A held flock; close releases it. */
    class Lock(private val channel: FileChannel, private val lock: FileLock) : AutoCloseable {
        override fun close() {
            try { lock.release() } catch (_: Exception) {}
            try { channel.close() } catch (_: Exception) {}
        }
    }

    /** Take [file]'s flock without waiting; null when another helper holds it. */
    fun tryLock(file: File): Lock? = try {
        file.parentFile?.mkdirs()
        val channel = FileChannel.open(file.toPath(),
            StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        val lock = channel.tryLock()
        if (lock == null) { channel.close(); null } else Lock(channel, lock)
    } catch (e: Exception) {
        JLog.w(TAG, "helper lock $file: $e")
        null
    }

    /** Is [file]'s flock held by a helper right now? */
    fun lockHeld(file: File): Boolean {
        if (!file.exists()) return false
        val lock = tryLock(file) ?: return true
        lock.close()
        return false
    }

    /**
     * Start this same program as a helper ([mode] `--texconv`/`--warm`):
     * a JVM with a small heap, no Compose or Skia classes touched. The
     * classpath and system properties of this process carry over, so the
     * helper finds the same dirs/native libs. Returns the process, or null.
     */
    fun spawn(mode: String, heapMb: Int = 96): Process? = try {
        val java = File(System.getProperty("java.home"), "bin/java").absolutePath
        val cmd = ArrayList<String>()
        // Behind everything else: it works while the library is on screen, on a handheld's four small cores.
        // nice runs java in its own process, so the pid stays the helper's.
        listOf("/usr/bin/nice", "/bin/nice").firstOrNull { File(it).canExecute() }?.let { cmd += listOf(it, "-n", "19") }
        cmd += java
        cmd += "-Xmx${heapMb}m"
        cmd += listOf("-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-XX:-UsePerfData")
        for (key in listOf("joey64.install", "joey64.nativeDir", "joey64.dataDir", "java.library.path")) {
            System.getProperty(key)?.let { cmd += "-D$key=$it" }
        }
        cmd += listOf("-cp", System.getProperty("java.class.path"),
            "com.joeysretro.joey64.linux.MainKt", mode)
        JLog.i(TAG, "starting helper $mode (-Xmx${heapMb}m)")
        ProcessBuilder(cmd).redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.INHERIT).start()
    } catch (e: Exception) {
        JLog.w(TAG, "helper $mode didn't start: $e")
        null
    }

    /**
     * Stop a helper before a game (sections 8-9): write [stopFile], wait up
     * to [waitMs] for [lockFile] to free, then SIGKILL the pid in [pidFile].
     * True when the lock is free at the end.
     */
    fun stop(stopFile: File, lockFile: File, pidFile: File, waitMs: Long = 2000): Boolean {
        if (!lockHeld(lockFile)) return true
        try {
            stopFile.parentFile?.mkdirs()
            stopFile.writeText("${System.currentTimeMillis()}\n")
        } catch (_: Exception) {}
        val deadline = System.currentTimeMillis() + waitMs
        while (System.currentTimeMillis() < deadline) {
            if (!lockHeld(lockFile)) return true
            Thread.sleep(50)
        }
        val pid = try { pidFile.readText().trim().toLongOrNull() } catch (_: Exception) { null }
        if (pid != null && pid > 0) {
            JLog.w(TAG, "helper $pid didn't stop in ${waitMs}ms: SIGKILL")
            ProcessHandle.of(pid).ifPresent { it.destroyForcibly() }
        }
        val killDeadline = System.currentTimeMillis() + 1000
        while (System.currentTimeMillis() < killDeadline) {
            if (!lockHeld(lockFile)) return true
            Thread.sleep(50)
        }
        return !lockHeld(lockFile)
    }

    /** This process's pid into [pidFile] (the launcher's SIGKILL target). */
    fun writePid(pidFile: File) {
        try {
            pidFile.parentFile?.mkdirs()
            pidFile.writeText("${ProcessHandle.current().pid()}\n")
        } catch (_: Exception) {}
    }
}
