package com.joeysretro.joey64.linux.video

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Item 11 sections 8-9: one helper by flock; the stop file ends it. */
class TexConvMainTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun lockAdmitsOneHelper() {
        val lockFile = File(tmp.root, "texpacks/texconv.lock")
        val first = HelperProcess.tryLock(lockFile)
        assertTrue(first != null)
        assertNull(HelperProcess.tryLock(lockFile))
        assertTrue(HelperProcess.lockHeld(lockFile))
        first!!.close()
        assertFalse(HelperProcess.lockHeld(lockFile))
        val second = HelperProcess.tryLock(lockFile)
        assertTrue(second != null)
        second!!.close()
    }

    @Test fun stopWaitsForLockThenKills() {
        val files = tmp.root
        val lock = HelperProcess.tryLock(TexConvMain.lockFile(files))!!
        // A helper that notices the stop file and exits within the wait.
        val helper = Thread({
            val deadline = System.currentTimeMillis() + 5000
            while (!TexConvMain.stopFile(files).exists() && System.currentTimeMillis() < deadline)
                Thread.sleep(20)
            lock.close()
        }).apply { start() }
        val t0 = System.currentTimeMillis()
        assertTrue(TexConvMain.stopForGame(files))
        assertTrue(System.currentTimeMillis() - t0 < 2000)
        helper.join(5000)
    }

    @Test fun stopWithNoHelperIsImmediate() {
        assertTrue(TexConvMain.stopForGame(tmp.root))
        assertTrue(WarmMain.stopForGame(tmp.root))
    }

    @Test fun resultsRoundTrip() {
        val files = tmp.root
        val file = TexConvMain.resultsFile(files)
        file.parentFile.mkdirs()
        file.writeText("""[{"id":"a","kind":"ready","need":0,"free":0,"title":"Game A"},
            {"id":"b","kind":"room","need":100,"free":10,"title":"Game B"}]""")
        val results = LinuxTexConversion.readResults(files)
        assertTrue(results.size == 2)
        assertTrue(results[0].kind == "ready" && results[0].title == "Game A")
        assertTrue(results[1].kind == "room" && results[1].need == 100L)
    }
}
