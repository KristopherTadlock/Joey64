package com.joeysretro.joey64

import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * Which joey64-core extensions the bundled core has (item 11 section 10),
 * read from the core's ELF `.dynsym` names without loading it, cached by the
 * core's md5 in `files/core-features.json`. joey64-core exports all three;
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

        /** [core]'s features, from the md5 cache in [cacheFile] when it matches, else read and cached. */
        fun read(core: File, cacheFile: File): CoreFeatures {
            if (!core.isFile) return NONE
            val md5 = md5(core) ?: return ofSymbols(dynsym(core))
            try {
                if (cacheFile.isFile) {
                    val o = JSONObject(cacheFile.readText())
                    if (o.optString("md5") == md5 && o.has("glide64")) // a cache from before Glide64 is read again
                        return CoreFeatures(o.optBoolean("texpacks"), o.optBoolean("warmup"), o.optBoolean("netplay"), o.optBoolean("glide64"))
                }
            } catch (_: Exception) { /* a damaged cache reads as no cache */ }
            val f = ofSymbols(dynsym(core))
            try {
                cacheFile.parentFile?.mkdirs()
                val part = File(cacheFile.parentFile, cacheFile.name + ".part")
                part.writeText(JSONObject().put("md5", md5).put("texpacks", f.texpacks)
                    .put("warmup", f.warmup).put("netplay", f.netplay).put("glide64", f.glide64).toString())
                if (!part.renameTo(cacheFile)) { cacheFile.delete(); part.renameTo(cacheFile) }
            } catch (_: Exception) { /* the cache is an optimisation only */ }
            return f
        }

        private fun md5(f: File): String? = try {
            val d = MessageDigest.getInstance("MD5")
            f.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) { val n = input.read(buf); if (n < 0) break; d.update(buf, 0, n) }
            }
            d.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Exception) { null }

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
                    if (sh.off + sh.size > len || str.off + str.size > len || str.size > 64L * 1024 * 1024) continue
                    val strtab = ByteArray(str.size.toInt())
                    raf.seek(str.off); raf.readFully(strtab)
                    var at = sh.off
                    val end = sh.off + sh.size
                    val sym = ByteArray(24)
                    while (at + 24 <= end) {
                        raf.seek(at); raf.readFully(sym)
                        val nameOff = (0..3).fold(0L) { a, j -> a or ((sym[j].toLong() and 0xff) shl (8 * j)) }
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
