package com.joeysretro.joey64.linux.cli

import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException

/**
 * Item 14 section 3: one Joey64 at a time. The supervisor (bin/joey64)
 * holds this lock for its whole life, across mode switches, so a re-exec
 * cannot lose it; this is the same lock for a JVM started directly, and
 * the shape the tests pin. flock semantics via FileChannel.tryLock: the
 * kernel drops it when the holder dies, so kill -9 leaves no stale lock.
 * The file holds the holder's pid for the "already running" message.
 */
class InstanceLock private constructor(
    private val raf: RandomAccessFile,
    private val lock: FileLock,
    val file: File,
) : AutoCloseable {
    override fun close() {
        runCatching { lock.release() }
        runCatching { raf.close() }
    }

    sealed interface Result {
        data class Held(val lock: InstanceLock) : Result
        data class Busy(val pid: Long?) : Result
    }

    companion object {
        /** $XDG_RUNTIME_DIR/joey64, else the cache folder's run/ (item 4). */
        fun lockFile(env: Map<String, String> = System.getenv(),
                     cache: File = com.joeysretro.joey64.linux.run.RunContract.cacheDir()): File {
            val runtime = env["XDG_RUNTIME_DIR"]?.takeIf { it.isNotBlank() }
            return if (runtime != null) File(File(runtime, "joey64"), "joey64.lock")
            else File(File(cache, "run"), "joey64.lock")
        }

        fun tryAcquire(file: File): Result {
            file.parentFile?.mkdirs()
            val raf = RandomAccessFile(file, "rw")
            val lock = try {
                raf.channel.tryLock()
            } catch (e: OverlappingFileLockException) {
                null // held by this JVM (the tests' second acquire)
            }
            if (lock == null) {
                val pid = runCatching {
                    raf.seek(0)
                    val buf = ByteArray(64)
                    val n = raf.read(buf)
                    if (n > 0) String(buf, 0, n).trim().toLongOrNull() else null
                }.getOrNull()
                raf.close()
                return Result.Busy(pid)
            }
            raf.setLength(0)
            raf.write("${ProcessHandle.current().pid()}\n".toByteArray())
            raf.channel.force(true)
            return Result.Held(InstanceLock(raf, lock, file))
        }
    }
}
