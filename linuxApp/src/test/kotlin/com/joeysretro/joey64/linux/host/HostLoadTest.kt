package com.joeysretro.joey64.linux.host

import com.joeysretro.joey64.NativeBridge
import com.joeysretro.joey64.linux.HostTestHooks
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * The Linux host in a JVM (design 02 section 10): NativeBridge loads libjoey64host.so, the fake
 * core runs headless on the offscreen EGL window, frames advance and capture shows its colour.
 * Runs only when JOEY64_HOST_TEST_DIR points at a build-host.sh native output (with test hooks);
 * the Gradle test task then puts it on java.library.path. Skipped otherwise.
 */
class HostLoadTest {
    private val dir: File? = System.getenv("JOEY64_HOST_TEST_DIR")?.let(::File)
    private val fakeCore: File get() = File(dir, "hosttest/libjoey64_fakecore.so")

    private fun assumeHost() {
        assumeTrue("JOEY64_HOST_TEST_DIR not set: host not built", dir != null)
        assumeTrue("fake core missing in $dir", fakeCore.isFile)
    }

    private fun tempGame(): Triple<File, File, File> {
        val root = Files.createTempDirectory("joey64-host-test").toFile()
        val system = File(root, "system").apply { mkdirs() }
        val save = File(root, "save").apply { mkdirs() }
        val rom = File(root, "fake.z64").apply { writeBytes(ByteArray(1024 * 1024)) }
        return Triple(system, save, rom)
    }

    @Test fun hostRunsFakeCore() {
        assumeHost()
        val (system, save, rom) = tempGame()
        val log = File(system, "session.log")
        NativeBridge.openLog(log.path)
        NativeBridge.log(4, "HostLoadTest", "hello from the JVM")
        assertTrue("log written", log.readText().contains("hello from the JVM"))
        assertTrue("loadCore", NativeBridge.loadCore(fakeCore.path, system.path, save.path))
        NativeBridge.setRenderer(false)
        NativeBridge.setSurfaceHandle(HostTestHooks.offscreenSurface(320, 240))
        assertTrue("loadGame", NativeBridge.loadGame(rom.path, "fake", false))
        NativeBridge.start()
        val deadline = System.currentTimeMillis() + 20_000
        while (NativeBridge.framesRun() < 120 && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertTrue("framesRun passes 120 (was ${NativeBridge.framesRun()})", NativeBridge.framesRun() >= 120)
        val frame = NativeBridge.captureFrame(5000)
        assertTrue("captureFrame", frame != null && frame.size > 8)
        val w = (0..3).fold(0) { acc, i -> acc or ((frame!![i].toInt() and 0xff) shl (8 * i)) }
        val h = (0..3).fold(0) { acc, i -> acc or ((frame!![4 + i].toInt() and 0xff) shl (8 * i)) }
        assertTrue("capture is 320x240 (was ${w}x$h)", w == 320 && h == 240)
        // The fake core clears green to 0.5: the centre pixel's green channel is about 127.
        val centre = 8 + ((h / 2) * w + w / 2) * 4
        val green = frame!![centre + 1].toInt() and 0xff
        assertTrue("capture colour (green=$green)", green in 100..155)
        assertTrue("stop", NativeBridge.stop())
        NativeBridge.setSurfaceHandle(0)
        NativeBridge.openLog(null)
    }

    @Test fun crashFlushOffWithoutLibjsig() {
        assumeHost()
        val (system, save, rom) = tempGame()
        val java = File(System.getProperty("java.home"), "bin/java").path
        val pb = ProcessBuilder(
            java, "-Djava.library.path=${dir!!.path}",
            "-cp", System.getProperty("java.class.path"),
            "com.joeysretro.joey64.linux.host.HostCrashChild",
            fakeCore.path, system.path, save.path, rom.path,
        ).redirectErrorStream(true)
        pb.environment().apply {
            remove("LD_PRELOAD")
            put("SDL_AUDIODRIVER", "disk")
            put("EGL_PLATFORM", "surfaceless")
        }
        val proc = pb.start()
        try {
            val log = File(system, "crash-child.log")
            val deadline = System.currentTimeMillis() + 30_000
            var text = ""
            while (System.currentTimeMillis() < deadline) {
                if (log.isFile) text = log.readText()
                if (text.contains("crash flush off: no libjsig")) break
                assertTrue("child ended early", proc.isAlive)
                Thread.sleep(200)
            }
            assertTrue("log says the crash flush is off\n$text", text.contains("crash flush off: no libjsig"))
            assertTrue("child keeps running", proc.isAlive)
        } finally {
            proc.destroyForcibly()
        }
    }

    @Test fun crashFlushWithLibjsig() {
        assumeHost()
        val (system, save, rom) = tempGame()
        val java = File(System.getProperty("java.home"), "bin/java").path
        val libjsig = File(System.getProperty("java.home"), "lib/libjsig.so")
        assumeTrue("no libjsig in this JDK", libjsig.isFile)
        val pb = ProcessBuilder(
            java, "-Djava.library.path=${dir!!.path}",
            "-cp", System.getProperty("java.class.path"),
            "com.joeysretro.joey64.linux.host.HostCrashChild",
            fakeCore.path, system.path, save.path, rom.path,
        ).redirectErrorStream(true)
        pb.environment().apply {
            put("LD_PRELOAD", libjsig.path)
            put("N64_CRASH_TEST", "60")
            put("SDL_AUDIODRIVER", "disk")
            put("EGL_PLATFORM", "surfaceless")
        }
        val proc = pb.start()
        val out = StringBuilder()
        val reader = Thread { proc.inputStream.bufferedReader().forEachLine { synchronized(out) { out.appendLine(it) } } }
        reader.isDaemon = true; reader.start()
        if (!proc.waitFor(60, TimeUnit.SECONDS)) {
            proc.destroyForcibly()
            assertTrue("crash child did not end within 60 s\n$out", false)
        }
        reader.join(2000)
        val code = proc.exitValue()
        println("crash child exit=$code\n$out")
        assertTrue("child ended by the crash (exit $code)", code != 0)
        val srm = save.walkTopDown().firstOrNull { it.extension == "srm" }
        assertTrue("save RAM written by the crash flush", srm != null && srm.length() > 0)
    }
}

/** Child JVM for the crash-flush test: runs the fake core until N64_CRASH_TEST kills it. */
object HostCrashChild {
    @JvmStatic fun main(args: Array<String>) {
        val (core, system, save, rom) = args
        NativeBridge.openLog(File(system, "crash-child.log").path)
        check(NativeBridge.loadCore(core, system, save)) { "loadCore" }
        NativeBridge.setRenderer(false)
        NativeBridge.setSurfaceHandle(HostTestHooks.offscreenSurface(320, 240))
        check(NativeBridge.loadGame(rom, "fake", false)) { "loadGame" }
        NativeBridge.start()
        Thread.sleep(30_000)
        println("crash child: still running (crash flush test did not fire)")
    }
}
