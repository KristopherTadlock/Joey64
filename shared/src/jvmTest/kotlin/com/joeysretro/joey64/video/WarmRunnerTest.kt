package com.joeysretro.joey64.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Item 11 section 9: the shared warm-up pure parts. */
class WarmRunnerTest {
    private val key = WarmRunner.key("1", "auto", "-", 1, "-", "6.1+Mesa", 0, "-")

    @Test fun doneLine() {
        assertTrue(WarmRunner.doneLine("$key none 2 0 GLideN64_picked", key) { false })
        assertTrue(WarmRunner.doneLine("$key ${"a".repeat(32)} 0 10 system,built", key) { true })
        assertFalse(WarmRunner.doneLine("$key ${"a".repeat(32)} 0 10 system,built", key) { false })
        assertFalse(WarmRunner.doneLine("other none 2 0 x", key) { true })
    }

    @Test fun failedRetryRule() {
        val failed = "$key none -8 10 system,failed"
        assertFalse(WarmRunner.doneLine(failed, key) { true })
        assertTrue(WarmRunner.failedBefore(failed, key))
        val retried = WarmRunner.doneLineFor(key,
            WarmRunner.Result(null, -8, 10, "system,failed"), failed)
        assertTrue(retried.contains(WarmRunner.RETRIED))
        assertTrue(WarmRunner.doneLine(retried.trim(), key) { false })
    }

    @Test fun parseProgress() {
        val now = 1_000_000L
        val r = WarmRunner.parseProgress("123 $now 5 50 system 2 $now 0 0", now)!!
        assertEquals(123, r.pid)
        assertEquals(5, r.built)
        assertNull(WarmRunner.parseProgress("123 ${now - 10_000} 5 50 system 2", now))
        assertNull(WarmRunner.parseProgress("junk", now))
    }

    @Test fun checkpointSteps() {
        assertEquals(WarmRunner.CheckpointStep.WAIT, WarmRunner.checkpointStep(100, true, -1))
        assertEquals(WarmRunner.CheckpointStep.STOP,
            WarmRunner.checkpointStep(WarmRunner.CHECKPOINT_GRACE_MS, true, -1))
        assertEquals(WarmRunner.CheckpointStep.ENDED, WarmRunner.checkpointStep(100, false, -1))
        assertEquals(WarmRunner.CheckpointStep.KILL,
            WarmRunner.checkpointStep(100 + WarmRunner.CHECKPOINT_KILL_MS, true, 100))
    }

    @Test fun runAppliesEnvAndParsesResult() {
        val env = HashMap<String, String>()
        val host = object : WarmRunner.WarmHost {
            override fun plan(): Any = WarmRunner.WarmHost.Plan(
                corePath = "/core.so", cacheFolder = File("/tmp"),
                listPath = null, scale = 2, helpers = 1, driverId = "system",
                tested = false,
                env = listOf(
                    com.joeysretro.joey64.GpuRules.Setting("N64_X", "1", false, "rule"),
                    com.joeysretro.joey64.GpuRules.Setting("OPT", "v", true, "rule"),
                ))
            override fun setEnv(key: String, value: String) { env[key] = value }
            override fun warm(plan: WarmRunner.WarmHost.Plan): String =
                "0|built uuid=${"b".repeat(32)}"
        }
        val result = WarmRunner.run(host)
        assertEquals(0, result.rc)
        assertEquals("b".repeat(32), result.uuid)
        assertEquals(mapOf("N64_X" to "1"), env) // core options are not env
    }
}
