package com.joeysretro.joey64.launcher.host

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlin.test.Test
import kotlin.test.assertEquals

class ShellLifecycleOwnerTest {
    @Test fun eventTableInOrder() {
        val owner = ShellLifecycleOwner()
        val events = ArrayList<Lifecycle.Event>()
        owner.lifecycle.addObserver(LifecycleEventObserver { _, e -> events += e })
        owner.create()
        owner.presented()
        owner.suspend()
        owner.resumed()
        var savedAt: Lifecycle.State? = null
        owner.finish { savedAt = owner.lifecycle.currentState }
        assertEquals(
            listOf(
                Lifecycle.Event.ON_CREATE,
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME,
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP,
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME,
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP,
                Lifecycle.Event.ON_DESTROY,
            ),
            events,
        )
        // Saved state is written after ON_STOP, before ON_DESTROY.
        assertEquals(Lifecycle.State.CREATED, savedAt)
        assertEquals(Lifecycle.State.DESTROYED, owner.lifecycle.currentState)
    }
}
