package com.joeysretro.joey64.linux

/**
 * Test-only native hooks (design 02 section 10), exported only by a host built with
 * JOEY64_HOST_TEST_HOOKS=ON. The class name is the JNI name's:
 * Java_com_joeysretro_joey64_linux_HostTestHooks_offscreenSurface.
 */
object HostTestHooks {
    /** An offscreen EGL pbuffer HostWindow handle for NativeBridge.setSurfaceHandle. */
    @JvmStatic external fun offscreenSurface(w: Int, h: Int): Long
}
