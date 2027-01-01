package com.joeysretro.joey64

import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap

/**
 * Which joey64-core extensions the bundled core has (item 11 section 10),
 * read from the core's ELF `.dynsym` names without loading it, once for each
 * core file in a process. joey64-core exports all three;
 * the stock-core fallback build exports none, and there each missing symbol
 * hides its rows instead of offering a feature the core ignores.
 */
data class CoreFeatures(val texpacks: Boolean = false, val warmup: Boolean = false, val netplay: Boolean = false,
                        /** The Glide64 renderer is built in. */
                        val glide64: Boolean = false) {
    companion object {
        val NONE = CoreFeatures()
        val ALL = CoreFeatures(texpacks = true, warmup = true, netplay = true, glide64 = true)

        const val SYM_TEXPACK = "joey64_texpack_build"
        const val SYM_WARMUP = "joey64_rdp_warmup"
        const val SYM_NETPLAY_ABORT = "joey64_netplay_abort"
        const val SYM_NETPLAY_RB = "joey64_netplay_rb_window"
        const val SYM_GLIDE64 = "joey64_glide64"

        fun ofSymbols(symbols: Set<String>) = CoreFeatures(
            texpacks = SYM_TEXPACK in symbols,
            warmup = SYM_WARMUP in symbols,
            netplay = SYM_NETPLAY_ABORT in symbols && SYM_NETPLAY_RB in symbols,
            glide64 = SYM_GLIDE64 in symbols,
        )

        private class Kept(val size: Long, val time: Long, val features: CoreFeatures)
        private val kept = ConcurrentHashMap<String, Kept>()

        /**
         * [core]'s features. The menus ask on every change of a page, on the thread that draws, so an unchanged file
         * (its size and time) is read once: a checksum of the whole core here cost each page 0.5 s on an RK3566.
         */
        fun read(core: File): CoreFeatures {
            if (!core.isFile) return NONE
            val size = core.length()
            val time = core.lastModified()
            kept[core.path]?.let { if (it.size == size && it.time == time) return it.features }
            return ofSymbols(dynsym(core)).also { kept[core.path] = Kept(size, time, it) }
        }

        /**
         * The dynamic symbol names of an ELF64 little-endian file (aarch64 and
         * x86_64 cores alike), or empty for anything truncated or not ELF64-LE.
         * Section headers are read only for `.dynsym` and its linked strtab.
         */
        fun dynsym(file: File): Set<String> = try {
            RandomAccessFile(file, "r").use { raf ->
                val len = raf.length()
                if (len < 64) return emptySet()
                val eh = ByteArray(64); raf.readFully(eh)
                if (eh[0] != 0x7f.toByte() || eh[1] != 'E'.code.toByte() || eh[2] != 'L'.code.toByte() ||
                    eh[3] != 'F'.code.toByte() || eh[4] != 2.toByte() /* ELFCLASS64 */ ||
                    eh[5] != 1.toByte() /* little-endian */) return emptySet()
                fun u16(o: Int) = (eh[o].toInt() and 0xff) or ((eh[o + 1].toInt() and 0xff) shl 8)
                fun u32(o: Int) = (0..3).fold(0L) { a, i -> a or ((eh[o + i].toLong() and 0xff) shl (8 * i)) }
                fun u64(o: Int) = (0..7).fold(0L) { a, i -> a or ((eh[o + i].toLong() and 0xff) shl (8 * i)) }
                val shoff = u64(40); val shentsize = u16(58); val shnum = u16(60)
                if (shoff <= 0 || shentsize < 64 || shnum == 0 || shoff + shentsize.toLong() * shnum > len)
                    return emptySet()
                data class Sh(val type: Long, val off: Long, val size: Long, val link: Long, val entsize: Long)
                fun section(i: Int): Sh? {
                    val b = ByteArray(64)
                    raf.seek(shoff + i.toLong() * shentsize); raf.readFully(b)
                    fun s32(o: Int) = (0..3).fold(0L) { a, j -> a or ((b[o + j].toLong() and 0xff) shl (8 * j)) }
                    fun s64(o: Int) = (0..7).fold(0L) { a, j -> a or ((b[o + j].toLong() and 0xff) shl (8 * j)) }
                    return Sh(s32(4), s64(24), s64(32), s32(40), s64(56))
                }
                val out = HashSet<String>()
                for (i in 0 until shnum) {
                    val sh = section(i) ?: continue
                    if (sh.type != 11L /* SHT_DYNSYM */ || sh.entsize < 24 || sh.link >= shnum) continue
                    val str = section(sh.link.toInt()) ?: continue
                    if (sh.off + sh.size > len || str.off + str.size > len ||
                        sh.size > 64L * 1024 * 1024 || str.size > 64L * 1024 * 1024) continue
                    val strtab = ByteArray(str.size.toInt())
                    raf.seek(str.off); raf.readFully(strtab)
                    val syms = ByteArray(sh.size.toInt())
                    raf.seek(sh.off); raf.readFully(syms)
                    var at = 0L
                    while (at + 24 <= syms.size) {
                        val nameOff = (0..3).fold(0L) { a, j -> a or ((syms[at.toInt() + j].toLong() and 0xff) shl (8 * j)) }
                        if (nameOff in 1 until str.size) {
                            var e = nameOff.toInt()
                            while (e < strtab.size && strtab[e] != 0.toByte()) e++
                            if (e > nameOff) out.add(String(strtab, nameOff.toInt(), e - nameOff.toInt(), Charsets.UTF_8))
                        }
                        at += sh.entsize
                    }
                }
                out
            }
        } catch (_: Exception) { emptySet() }
    }
}
