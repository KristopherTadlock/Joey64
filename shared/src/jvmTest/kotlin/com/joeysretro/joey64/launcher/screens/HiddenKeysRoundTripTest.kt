package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.achievements.OfflineBy
import com.joeysretro.joey64.achievements.RaSettings
import com.joeysretro.joey64.audio.AudioKey
import com.joeysretro.joey64.audio.AudioStore
import com.joeysretro.joey64.emulation.EmuKey
import com.joeysretro.joey64.emulation.EmuStore
import com.joeysretro.joey64.platform.JvmKeyValueStore
import com.joeysretro.joey64.video.VideoKey
import com.joeysretro.joey64.video.VideoStore
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Item 8 D7: rows a platform hides keep their stored values untouched, so an
 * SD card moved between Android and Linux loses nothing. The stores are
 * written and read back whole here, hidden keys included.
 */
class HiddenKeysRoundTripTest {
    private fun dir(name: String) = Files.createTempDirectory(name).toFile()

    @Test fun audioAppsKeySurvives() {
        val d = dir("joey64-audio")
        AudioStore(d).saveAll(mapOf(AudioKey.Apps to "on"))
        assertEquals("on", AudioStore(d).all()[AudioKey.Apps])
        assertEquals(true, File(d, "all.json").readText().contains("\"apps\""))
    }

    @Test fun thermalKeySurvives() {
        val d = dir("joey64-emu")
        EmuStore(d, null).saveAll(mapOf(EmuKey.Thermal to "on"))
        assertEquals("on", EmuStore(d, null).all()[EmuKey.Thermal])
    }

    @Test fun driverKeySurvives() {
        val d = dir("joey64-video")
        VideoStore(d).saveAll(mapOf(VideoKey.Driver to "user:mine"))
        assertEquals("user:mine", VideoStore(d).all()[VideoKey.Driver])
    }

    @Test fun raOfflineProxySurvives() {
        val d = dir("joey64-ra")
        // One cached store per name, as LinuxOnline.kv hands out.
        val stores = mutableMapOf<String, JvmKeyValueStore>()
        val kv = { name: String -> stores.getOrPut(name) { JvmKeyValueStore(d, name) } }
        RaSettings.reload(kv)
        RaSettings.update(kv) { it.copy(offlineBy = OfflineBy.Proxy) }
        com.joeysretro.joey64.platform.KeyValueStores.flush()
        RaSettings.reload(kv)
        assertEquals(OfflineBy.Proxy, RaSettings.current(kv).offlineBy)
    }
}
