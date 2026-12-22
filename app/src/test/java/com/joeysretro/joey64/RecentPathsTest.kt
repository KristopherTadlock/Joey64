package com.joeysretro.joey64

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Android's document-id paths (item 14 section 8: these stay in :app). */
class RecentPathsTest {
    @Test fun pathsFromDocumentIds() {
        assertEquals("/storage/emulated/0/ROMs/n64/x.z64", RecentPaths.pathFromDocumentId("primary:ROMs/n64/x.z64"))
        assertEquals("/storage/6439-6232/ROMs/n64/x.zip", RecentPaths.pathFromDocumentId("6439-6232:ROMs/n64/x.zip"))
        assertNull(RecentPaths.pathFromDocumentId("msf:1234"))
        assertNull(RecentPaths.pathFromDocumentId("raw"))
    }
}
