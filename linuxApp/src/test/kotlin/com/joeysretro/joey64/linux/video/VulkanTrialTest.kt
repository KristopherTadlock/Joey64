package com.joeysretro.joey64.linux.video

import com.joeysretro.joey64.platform.JvmKeyValueStore
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What becomes of Vulkan after starts that show a picture, end in order, fail, or take the process with them. */
class VulkanTrialTest {
    @get:Rule val tmp = TemporaryFolder()
    private var driver = "Mali-G52|1.1|25.2"

    private enum class End { PICTURE, KILLED, IN_ORDER, FAILED }

    /** One start in a process of its own; true: it was Vulkan's. */
    private fun start(end: End, pick: String = "auto"): Boolean {
        val trial = VulkanTrial(JvmKeyValueStore(tmp.root, "device"), driver)
        val picked = pick == "parallel"
        val vulkan = pick != "gliden64" && !trial.avoids(picked)
        trial.starts(vulkan, picked)
        assertEquals(vulkan, trial.open)
        when (end) {
            End.PICTURE -> { trial.shows(); assertFalse(trial.open); trial.ends() }
            End.IN_ORDER -> trial.ends()
            End.FAILED -> { trial.failed(picked); trial.shows() }
            End.KILLED -> {}
        }
        return vulkan
    }

    @Test fun `a driver that works is used`() {
        repeat(3) { assertTrue(start(End.PICTURE)) }
    }

    @Test fun `one start cut off does not end it`() {
        assertTrue(start(End.KILLED)) // the power key, or a game that takes the core down
        assertFalse(start(End.PICTURE), "the next start is the safe one")
        assertTrue(start(End.PICTURE))
        assertTrue(start(End.PICTURE))
    }

    @Test fun `a driver that takes the process down twice is left alone`() {
        assertTrue(start(End.KILLED))
        assertFalse(start(End.PICTURE))
        assertTrue(start(End.KILLED))
        repeat(3) { assertFalse(start(End.PICTURE)) }
    }

    @Test fun `what GLideN64 can't start either is not Vulkan's doing`() {
        assertTrue(start(End.KILLED))
        assertFalse(start(End.KILLED))
        assertTrue(start(End.PICTURE))
    }

    @Test fun `a start that ends in order says nothing`() {
        assertTrue(start(End.IN_ORDER))
        assertTrue(start(End.KILLED))
        assertFalse(start(End.IN_ORDER))
        assertFalse(start(End.PICTURE), "GLideN64 still has to show that it was Vulkan")
        assertTrue(start(End.IN_ORDER))
        assertTrue(start(End.KILLED))
        assertFalse(start(End.PICTURE), "that was its second")
        assertFalse(start(End.PICTURE))
    }

    @Test fun `a driver that says it can't is left alone at once`() {
        assertTrue(start(End.FAILED))
        repeat(3) { assertFalse(start(End.PICTURE)) }
        driver = "Mali-G52|1.1|26.0"
        assertTrue(start(End.PICTURE), "another driver is another matter")
    }

    @Test fun `picking parallel-RDP asks it once more`() {
        assertTrue(start(End.FAILED))
        assertFalse(start(End.PICTURE))
        assertTrue(start(End.KILLED, "parallel"))
        repeat(2) { assertFalse(start(End.PICTURE, "parallel")) }
        // Another pick, and back: asked again.
        assertFalse(start(End.PICTURE, "gliden64"))
        assertTrue(start(End.FAILED, "parallel"))
        assertFalse(start(End.PICTURE, "parallel"))
        assertFalse(start(End.PICTURE))
        assertTrue(start(End.PICTURE, "parallel"))
        assertTrue(start(End.PICTURE))
    }
}
