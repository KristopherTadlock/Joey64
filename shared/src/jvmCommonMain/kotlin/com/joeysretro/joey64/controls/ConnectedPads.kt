package com.joeysretro.joey64.controls

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The connected-device list as one shared source (item 5 design section 4):
 * a StateFlow of every device, with added/removed/changed events for
 * listeners. Android feeds it from one InputDeviceListener adapter; Linux
 * from the evdev registry. A listener added late sees the current list
 * through [devices]. Thread-safe: platform layers may call from any thread.
 */
class ConnectedPads {
    private val _devices = MutableStateFlow<List<PadInfo>>(emptyList())
    val devices: StateFlow<List<PadInfo>> = _devices.asStateFlow()

    interface Listener {
        fun added(info: PadInfo) {}
        fun removed(info: PadInfo) {}
        fun changed(info: PadInfo) {}
    }

    private val listeners = ArrayList<Listener>()

    @Synchronized
    fun addListener(l: Listener) {
        if (l !in listeners) listeners += l
    }

    @Synchronized
    fun removeListener(l: Listener) {
        listeners -= l
    }

    /** Pads only (not keyboards/touchscreens), as PadRules.pads reads them. */
    fun pads(): List<PadInfo> = devices.value.filter { it.pad && !it.virtual }

    fun byId(id: Int): PadInfo? = devices.value.firstOrNull { it.id == id }

    /** A device appeared, or an existing id's description changed (replaced, not doubled). */
    fun upsert(info: PadInfo) {
        val (event, snapshot) = synchronized(this) {
            val cur = _devices.value
            val old = cur.firstOrNull { it.id == info.id }
            _devices.value = if (old == null) cur + info else cur.map { if (it.id == info.id) info else it }
            (if (old == null) 0 else 1) to listeners.toList()
        }
        for (l in snapshot) if (event == 0) l.added(info) else l.changed(info)
    }

    /** A device went; unknown ids are ignored (removal announced once). */
    fun remove(id: Int) {
        val (gone, snapshot) = synchronized(this) {
            val old = _devices.value.firstOrNull { it.id == id } ?: return
            _devices.value = _devices.value.filter { it.id != id }
            old to listeners.toList()
        }
        for (l in snapshot) l.removed(gone)
    }

    /** Replace the whole list (Android's initial enumeration); diffs fire as events. */
    fun replaceAll(infos: List<PadInfo>) {
        val ids = infos.map { it.id }.toSet()
        for (old in devices.value) if (old.id !in ids) remove(old.id)
        for (info in infos) upsert(info)
    }
}
