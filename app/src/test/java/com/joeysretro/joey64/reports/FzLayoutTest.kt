package com.joeysretro.joey64.reports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Split from FzImportTest (now in :shared jvmTest): ImportRecords is :app's. */
class FzLayoutTest {
    @Test fun layoutFromWhereTheFilesWere() {
        assertEquals("pergame", ImportRecords.fzLayout(loose = 0, inFolders = 3))
        assertEquals("mixed", ImportRecords.fzLayout(loose = 5, inFolders = 1))
        assertEquals("flat", ImportRecords.fzLayout(loose = 5, inFolders = 0))
        assertNull(ImportRecords.fzLayout(loose = 0, inFolders = 0))
    }
}
