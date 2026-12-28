package com.joeysretro.joey64.linux

import androidx.lifecycle.SavedStateHandle
import com.joeysretro.joey64.launcher.host.SavedStatePersist
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** The saved state through the file itself: SavedStatePersistTest only goes through memory. */
class SavedStateFileTest {
    private val cache: File = Files.createTempDirectory("joey64-saved-state").toFile()

    @AfterTest fun clean() {
        SavedStatePersist.clear()
        cache.deleteRecursively()
    }

    @Test fun `every type comes back as it went, a small Long too`() {
        SavedStatePersist.register("LibraryModel", SavedStateHandle(mapOf<String, Any>(
            "focus" to 123L, "big" to 5_000_000_000L, "scroll" to 42, "view" to "all", "flag" to true)))
        SavedStateFile.write(cache)
        SavedStatePersist.clear()
        SavedStateFile.readAndDelete(cache)
        val back = SavedStateHandle()
        SavedStatePersist.seed("LibraryModel", back)
        assertEquals<Any?>(123L, back.get<Any?>("focus"))
        assertEquals<Any?>(5_000_000_000L, back.get<Any?>("big"))
        assertEquals<Any?>(42, back.get<Any?>("scroll"))
        assertEquals<Any?>("all", back.get<Any?>("view"))
        assertEquals<Any?>(true, back.get<Any?>("flag"))
        assertFalse(File(cache, "run/saved-state.json").exists(), "read once")
    }

    @Test fun `a file of the older form is still read`() {
        File(cache, "run").mkdirs()
        File(cache, "run/saved-state.json").writeText("""{"LibraryModel":{"focus":7,"view":"all"}}""")
        SavedStateFile.readAndDelete(cache)
        val back = SavedStateHandle()
        SavedStatePersist.seed("LibraryModel", back)
        assertEquals(7L, (back.get<Any?>("focus") as Number).toLong())
        assertEquals("all", back.get<String>("view"))
    }
}
