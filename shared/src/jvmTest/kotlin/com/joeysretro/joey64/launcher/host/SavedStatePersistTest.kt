package com.joeysretro.joey64.launcher.host

import androidx.lifecycle.SavedStateHandle
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SavedStatePersistTest {
    @AfterTest fun clean() = SavedStatePersist.clear()

    @Test fun libraryKeysRoundTrip() {
        val handle = SavedStateHandle(
            mapOf<String, Any>(
                "view" to "grid", "game" to "Mario", "scroll" to 42,
                "when" to 123L, "flag" to true,
            ),
        )
        SavedStatePersist.register("library", handle)
        val snapshot = SavedStatePersist.snapshot()
        val restored = SavedStatePersist.restore(snapshot).getValue("library")
        assertEquals("grid", restored.get<String>("view"))
        assertEquals("Mario", restored.get<String>("game"))
        assertEquals(42, restored.get<Int>("scroll"))
        assertEquals(123L, restored.get<Long>("when"))
        assertEquals(true, restored.get<Boolean>("flag"))
    }

    @Test fun seedOnceAndEntriesDeletedAfterReading() {
        SavedStatePersist.restoredFrom(mapOf("LibraryModel" to mapOf("view" to "grid", "scroll" to 7)))
        val handle = SavedStateHandle()
        SavedStatePersist.seed("LibraryModel", handle)
        assertEquals("grid", handle.get<String>("view"))
        assertEquals(7, handle.get<Int>("scroll"))
        // Read once: a second seed finds nothing.
        val again = SavedStateHandle()
        SavedStatePersist.seed("LibraryModel", again)
        assertNull(again.get<String>("view"))
    }

    @Test fun unsupportedTypesSkipped() {
        val handle = SavedStateHandle(mapOf<String, Any>("list" to listOf(1, 2), "ok" to "yes"))
        SavedStatePersist.register("m", handle)
        val restored = SavedStatePersist.restore(SavedStatePersist.snapshot()).getValue("m")
        assertNull(restored.get<Any>("list"))
        assertEquals("yes", restored.get<String>("ok"))
    }
}
