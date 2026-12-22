package com.joeysretro.joey64.launcher.files

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StorageRootsTest {
    private val mounts = """
        /dev/root / ext4 rw,relatime 0 0
        tmpfs /run tmpfs rw,nosuid 0 0
        /dev/mmcblk1p1 /media/sd vfat rw,relatime 0 0
        /dev/sda1 /media/usb exfat ro,relatime 0 0
        /dev/mmcblk0p2 /storage/emulated ext4 rw 0 0
        overlay /var/lib/docker overlay rw 0 0
    """.trimIndent()

    @Test fun parseAndFilterMounts() {
        val roots = StorageRoots.fromMounts(StorageRoots.parseMounts(mounts)) { true }
        assertEquals(listOf("/media/sd", "/media/usb", "/storage/emulated"), roots.map { it.path })
        assertEquals(listOf(false, true, false), roots.map { it.readOnly })
    }

    @Test fun joey64RootsAndHome() {
        val home = Files.createTempDirectory("joey64-home").toFile()
        val extra = Files.createTempDirectory("joey64-extra").toFile()
        val roots = StorageRoots.roots(
            dataFolder = null,
            env = mapOf("JOEY64_ROOTS" to extra.absolutePath, "HOME" to home.absolutePath),
            mountsText = "",
        )
        assertEquals(listOf(extra.absolutePath, home.absolutePath), roots.map { it.path })
    }

    @Test fun startFolderFindsRomsN64() {
        val root = Files.createTempDirectory("joey64-card").toFile()
        File(root, "ROMs/n64").mkdirs()
        File(root, "ROMs/n64/game.z64").writeText("x")
        val start = StorageRoots.startFolder(listOf(StorageRoot("Card", root.absolutePath)))
        assertEquals(File(root, "ROMs/n64").absolutePath, start)
    }

    @Test fun startFolderWithoutRomsIsRoot() {
        val root = Files.createTempDirectory("joey64-card2").toFile()
        val start = StorageRoots.startFolder(listOf(StorageRoot("Card", root.absolutePath)))
        assertTrue(start == root.absolutePath)
    }
}
