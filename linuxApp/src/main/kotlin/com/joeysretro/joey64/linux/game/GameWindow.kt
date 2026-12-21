package com.joeysretro.joey64.linux.game

/** The SDL game window as a host surface handle (design 03 sections 3, 5, 6). */
object GameWindow {
    /** HostWindow handle for NativeBridge.setSurfaceHandle; 0 on failure. */
    external fun create(windowPtr: Long, rotation: Int, vulkan: Boolean): Long
    external fun releaseHandle(handle: Long)
    external fun vulkanAvailable(windowPtr: Long): Boolean
}
