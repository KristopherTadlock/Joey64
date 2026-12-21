package com.joeysretro.joey64.launcher.host

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackDispatcherTest {
    @Test fun newestEnabledWins() {
        val seen = ArrayList<String>()
        val d = BackDispatcher { seen += "fallback" }
        d.register(true) { seen += "first" }
        d.register(true) { seen += "second" }
        assertTrue(d.dispatch())
        assertEquals(listOf("second"), seen)
    }

    @Test fun disabledSkippedAndFallbackRuns() {
        val seen = ArrayList<String>()
        val d = BackDispatcher { seen += "fallback" }
        val h = d.register(false) { seen += "disabled" }
        assertFalse(d.dispatch())
        assertEquals(listOf("fallback"), seen)
        h.enabled = true
        assertTrue(d.dispatch())
        assertEquals(listOf("fallback", "disabled"), seen)
    }

    @Test fun removalOnDispose() {
        val seen = ArrayList<String>()
        val d = BackDispatcher { seen += "fallback" }
        val h = d.register(true) { seen += "handler" }
        d.unregister(h)
        assertFalse(d.dispatch())
        assertEquals(listOf("fallback"), seen)
    }

    @Test fun topLayerFirst() {
        BackDispatchers.clear()
        val seen = ArrayList<String>()
        val screen = BackDispatcher { seen += "screen" }
        val popup = BackDispatcher { seen += "popup" }
        BackDispatchers.push(screen)
        BackDispatchers.push(popup)
        BackDispatchers.top?.dispatch()
        BackDispatchers.pop(popup)
        BackDispatchers.top?.dispatch()
        assertEquals(listOf("popup", "screen"), seen)
        BackDispatchers.clear()
    }
}
