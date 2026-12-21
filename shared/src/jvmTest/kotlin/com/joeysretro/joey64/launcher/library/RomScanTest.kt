package com.joeysretro.joey64.launcher.library

import com.joeysretro.joey64.launcher.storage.RomFolderRules
import com.joeysretro.joey64.launcher.storage.SpaceEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Item 7 host tests: RomScan over a fake ScanTree, and PathScanTree over a temp tree. */
class RomScanTest {
    private fun entry(name: String, dir: Boolean = false) = SpaceEntry(name, dir, if (dir) 0 else 10, 1)

    /** A fake tree: folder id -> children (id to entry); a missing id fails to list. */
    private class FakeTree(
        override val pickedName: String,
        val folders: Map<String, List<Pair<String, SpaceEntry>>>,
    ) : WalkScanTree() {
        override fun rootId(dir: List<String>): String = if (dir.isEmpty()) "root" else dir.joinToString("/")
        override fun children(id: String) = folders[id]
        override fun fileRef(id: String) = "ref:$id"
        override fun keepUnder(parent: String, id: String): String? =
            if (parent.isNotEmpty() && id.startsWith("$parent/")) "ref:$id" else null
    }

    @Test fun pickedRomsFolderScansN64Subfolder() {
        val tree = FakeTree("ROMs", mapOf(
            "root" to listOf("n64" to entry("n64", true), "snes" to entry("snes", true), "readme.txt" to entry("readme.txt")),
            "n64" to listOf("n64/Mario.z64" to entry("Mario.z64"), "n64/notes.txt" to entry("notes.txt")),
        ))
        val skips = RomFolderRules.Skips()
        val found = RomScan.scan(tree, "tree", keepUnder = mutableSetOf(), skips = skips)
        assertEquals(listOf("Mario.z64"), found.map { it.name })
        assertEquals(listOf("n64", "Mario.z64"), found[0].path)
        assertEquals(listOf("snes"), skips.dirs)
        assertEquals(listOf("notes.txt"), skips.files)
    }

    @Test fun pickedN64FolderScansItself() {
        val tree = FakeTree("n64", mapOf("root" to listOf("a.z64" to entry("a.z64"))))
        assertEquals(listOf("a.z64"), RomScan.scan(tree, "tree").map { it.name })
    }

    @Test fun failedSubfolderLenientKeepsSiblingsAndMarksIncomplete() {
        val tree = FakeTree("n64", mapOf(
            "root" to listOf("good" to entry("good", true), "bad" to entry("bad", true)),
            "good" to listOf("good/a.z64" to entry("a.z64")),
            // "bad" missing: fails to list
        ))
        val skips = RomFolderRules.Skips()
        val keep = mutableSetOf<String>()
        val found = RomScan.scan(tree, "tree", keepUnder = keep, skips = skips)
        assertEquals(listOf("a.z64"), found.map { it.name })
        assertTrue(keep.isNotEmpty() || skips.incompleteTree)
    }

    @Test fun failedRootThrows() {
        val tree = FakeTree("ROMs", emptyMap())
        try { RomScan.scan(tree, "tree"); fail("expected IOException") } catch (e: IOException) { /* expected */ }
    }

    @Test fun strictWalkThrowsOnFailedSubfolder() {
        val tree = FakeTree("n64", mapOf("root" to listOf("bad" to entry("bad", true))))
        try { RomScan.scan(tree, "tree"); fail("expected IOException") } catch (e: IOException) { /* expected */ }
    }

    @Test fun pathScanTreeFollowsTheSameRules() {
        val root = Files.createTempDirectory("joey64-romscan").toFile()
        try {
            val n64 = File(root, "ROMs/n64").apply { mkdirs() }
            listOf("a.z64", "b.v64", "c.n64", "d.zip", "e.7z", "notes.txt", ".hidden.z64").forEach { File(n64, it).writeBytes(byteArrayOf(1)) }
            var deep = n64
            repeat(5) { deep = File(deep, "sub$it").apply { mkdirs() } }
            File(deep, "too-deep.z64").writeBytes(byteArrayOf(1))
            val shallow = File(n64, "sub0/sub1").apply { mkdirs() }
            File(shallow, "nested.z64").writeBytes(byteArrayOf(1))
            val found = RomScan.scan(PathScanTree(File(root, "ROMs")), File(root, "ROMs").path, keepUnder = mutableSetOf(), skips = RomFolderRules.Skips())
            val names = found.map { it.name }.toSet()
            assertTrue(names.containsAll(setOf("a.z64", "b.v64", "c.n64", "d.zip", "e.7z", "nested.z64")))
            assertTrue("notes.txt" !in names && ".hidden.z64" !in names)
            assertTrue(found.all { it.ref.startsWith(root.path) })
        } finally { root.deleteRecursively() }
    }
}
