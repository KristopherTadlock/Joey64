package com.joeysretro.joey64

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Item 11 section 10: core extensions from ELF .dynsym, cached by md5. */
class CoreFeaturesTest {
    @get:Rule val tmp = TemporaryFolder()

    /** A minimal ELF64-LE file whose .dynsym names [symbols]. */
    private fun elf(symbols: List<String>): File {
        val strtab = ByteArrayOutputStreamCompat()
        strtab.write(0)
        val offsets = symbols.map { val at = strtab.size(); strtab.write(it.toByteArray()); strtab.write(0); at }
        val strBytes = strtab.toByteArray()
        val dynsymSize = 24 * (symbols.size + 1)
        val ehSize = 64
        val dynsymOff = ehSize
        val strOff = dynsymOff + dynsymSize
        val shOff = strOff + strBytes.size
        val buf = ByteBuffer.allocate(shOff + 64 * 3).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(0x7f); buf.put('E'.code.toByte()); buf.put('L'.code.toByte()); buf.put('F'.code.toByte())
        buf.put(2); buf.put(1) // ELF64, little-endian
        buf.position(40); buf.putLong(shOff.toLong())
        buf.position(58); buf.putShort(64); buf.putShort(3) // shentsize, shnum
        // .dynsym entries (first is the null symbol)
        offsets.forEachIndexed { i, off ->
            buf.position(dynsymOff + 24 * (i + 1)); buf.putInt(off)
        }
        buf.position(strOff); buf.put(strBytes)
        fun section(i: Int, type: Int, off: Int, size: Int, link: Int, entsize: Int) {
            buf.position(shOff + 64 * i + 4); buf.putInt(type)
            buf.position(shOff + 64 * i + 24); buf.putLong(off.toLong()); buf.putLong(size.toLong())
            buf.position(shOff + 64 * i + 40); buf.putInt(link)
            buf.position(shOff + 64 * i + 56); buf.putLong(entsize.toLong())
        }
        section(1, 11, dynsymOff, dynsymSize, 2, 24) // SHT_DYNSYM -> strtab is section 2
        section(2, 3, strOff, strBytes.size, 0, 0)   // SHT_STRTAB
        return tmp.newFile("core.so").apply { writeBytes(buf.array()) }
    }

    private class ByteArrayOutputStreamCompat : java.io.ByteArrayOutputStream()

    @Test fun allSymbols() {
        val core = elf(listOf("joey64_texpack_build", "joey64_rdp_warmup",
            "joey64_netplay_abort", "joey64_netplay_rb_window", "joey64_glide64", "retro_run"))
        val f = CoreFeatures.read(core, File(tmp.root, "core-features.json"))
        assertEquals(CoreFeatures.ALL, f)
    }

    @Test fun stockCoreHasNone() {
        val core = elf(listOf("retro_run", "retro_init"))
        assertEquals(CoreFeatures.NONE, CoreFeatures.read(core, File(tmp.root, "c.json")))
    }

    @Test fun netplayNeedsBothSymbols() {
        val core = elf(listOf("joey64_netplay_abort"))
        assertFalse(CoreFeatures.read(core, File(tmp.root, "c.json")).netplay)
    }

    @Test fun truncatedAndMissing() {
        val bad = tmp.newFile("bad.so").apply { writeBytes(byteArrayOf(0x7f, 'E'.code.toByte())) }
        assertEquals(CoreFeatures.NONE, CoreFeatures.read(bad, File(tmp.root, "c.json")))
        assertEquals(CoreFeatures.NONE, CoreFeatures.read(File(tmp.root, "nope.so"), File(tmp.root, "c.json")))
    }

    @Test fun cacheFromBeforeGlide64IsReadAgain() {
        val cache = File(tmp.root, "core-features.json")
        val core = elf(listOf("joey64_glide64"))
        CoreFeatures.read(core, cache)
        cache.writeText(org.json.JSONObject(cache.readText()).apply { remove("glide64") }.toString())
        assertTrue(CoreFeatures.read(core, cache).glide64)
    }

    @Test fun cacheByMd5() {
        val cache = File(tmp.root, "core-features.json")
        val core = elf(listOf("joey64_texpack_build"))
        assertTrue(CoreFeatures.read(core, cache).texpacks)
        assertTrue(cache.isFile)
        // Same md5: the cache answers even if the file is then unreadable as ELF.
        val again = CoreFeatures.read(core, cache)
        assertTrue(again.texpacks)
        assertFalse(again.warmup)
    }
}
