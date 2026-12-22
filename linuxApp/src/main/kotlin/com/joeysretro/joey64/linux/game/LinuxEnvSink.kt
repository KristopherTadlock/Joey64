package com.joeysretro.joey64.linux.game

import com.joeysretro.joey64.game.EnvSink

/**
 * The game's environment on Linux: glibc setenv through the shell library,
 * for the host and the core to read. The JVM's own System.getenv is a copy
 * from the process start, so what was written here is remembered here.
 * GameEnv stops writing once the game starts.
 */
class LinuxEnvSink(
    private val write: (String, String?) -> Unit = com.joeysretro.joey64.linux.shell.Sdl::setEnv,
    private val atStart: (String) -> String? = System::getenv,
) : EnvSink {
    private val written = HashMap<String, String?>()
    override fun set(key: String, value: String) { write(key, value); written[key] = value }
    override fun unset(key: String) { write(key, null); written[key] = null }
    override fun get(key: String): String? = if (key in written) written[key] else atStart(key)
}
