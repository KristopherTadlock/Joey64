package com.joeysretro.joey64.launcher.files

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BrowserModelTest {
    private fun tree(): File {
        val root = Files.createTempDirectory("joey64-browser").toFile()
        File(root, "ROMs/n64").mkdirs()
        File(root, "ROMs/snes").mkdirs()
        File(root, ".hidden").mkdirs()
        File(root, "b.zip").writeText("x")
        File(root, "A.PNG").writeText("x")
        File(root, "notes.txt").writeText("x")
        return root
    }

    @Test fun sortingDotHiddenAndDimmedFiles() {
        val root = tree()
        val model = BrowserModel(PickMode.Folder, roots = listOf(StorageRoot("Card", root.absolutePath)), start = root.absolutePath)
        assertEquals(listOf("ROMs", "A.PNG", "b.zip", "notes.txt"), model.entries.map { it.name })
    }

    @Test fun fileFilterCaseInsensitive() {
        val root = tree()
        val model = BrowserModel(
            PickMode.File,
            filter = FileFilter(listOf("image/*"), setOf("png")),
            roots = listOf(StorageRoot("Card", root.absolutePath)),
            start = root.absolutePath,
        )
        assertEquals(listOf("ROMs", "A.PNG"), model.entries.map { it.name })
        assertEquals("A.PNG", model.pickFile(model.entries.last())?.name)
    }

    @Test fun upAtTopLeaves() {
        val root = tree()
        val model = BrowserModel(PickMode.Folder, roots = listOf(StorageRoot("Card", root.absolutePath)))
        assertTrue(model.atRoots)
        assertFalse(model.up())
        assertTrue(model.open(model.entries.first()))
        assertEquals(root.absolutePath, model.current)
        assertTrue(model.up())
        assertTrue(model.atRoots)
    }

    @Test fun readOnlyTaggingAndWriteProbe() {
        val root = tree()
        val ro = StorageRoot("Card", root.absolutePath, readOnly = true)
        val model = BrowserModel(PickMode.Folder, needWrite = true, roots = listOf(ro), start = root.absolutePath)
        val state = model.useFolderState()
        assertTrue(state is BrowserModel.UseState.Disabled)
        assertEquals(BrowserModel.Reason.ReadOnly, (state as BrowserModel.UseState.Disabled).reason)
        // A writable folder passes the probe.
        val rw = BrowserModel(PickMode.Folder, needWrite = true,
            roots = listOf(StorageRoot("Card", root.absolutePath)), start = root.absolutePath)
        assertTrue(rw.useFolderState() is BrowserModel.UseState.Enabled)
        assertTrue(root.listFiles()!!.none { it.name.startsWith(".joey64-probe-") })
    }

    @Test fun saveReplacePrompt() {
        val root = tree()
        val model = BrowserModel(PickMode.Save, roots = listOf(StorageRoot("Card", root.absolutePath)), start = root.absolutePath)
        assertTrue(model.saveTarget("b.zip")!!.replaces)
        assertFalse(model.saveTarget("new.zip")!!.replaces)
        assertEquals(null, model.saveTarget("  "))
        assertEquals("x.zip", model.saveTarget("../x.zip")!!.ref.name)
    }

    @Test fun breadcrumb() {
        val root = tree()
        val model = BrowserModel(PickMode.Folder,
            roots = listOf(StorageRoot("SD card", root.absolutePath)),
            start = File(root, "ROMs/n64").absolutePath)
        assertEquals(listOf("SD card", "ROMs", "n64"), model.breadcrumb())
    }
}
