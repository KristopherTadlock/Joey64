package com.joeysretro.joey64.launcher.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The settings file's format across DataStore versions (docs/linux-port-design.md
 * section 6): `launcher_settings.preferences_pb` was written by DataStore 1.0.0
 * on every installed copy, so a newer DataStore must read that file as-is, and
 * what it writes must stay readable if the upgrade is rolled back. The fixture
 * beside this test (datastore-1.0.0.preferences_pb.b64, base64 so the fixture
 * stays reviewable text) is devtools/datastore-rollback's write output under
 * 1.0.0 with the values below; that script also proves the rollback
 * direction on the JVM (1.0.0 reads and edits a 1.1.7-written file), so
 * neither direction is owed on device. theme/rom_folders/download_box_art
 * are SettingsStore's real keys; last_look_day is deliberately not (the real
 * key is library_last_look_day), so the write test also proves unknown keys
 * survive an edit untouched.
 */
class DataStoreGoldenTest {
    private val theme = stringPreferencesKey("theme")
    private val romFolders = stringSetPreferencesKey("rom_folders")
    private val boxArt = booleanPreferencesKey("download_box_art")
    private val lastLookDay = longPreferencesKey("last_look_day")

    private fun fixtureBytes(): ByteArray = listOf(
        File("src/test/java/com/joeysretro/joey64/launcher/settings/datastore-1.0.0.preferences_pb.b64"),
        File("app/src/test/java/com/joeysretro/joey64/launcher/settings/datastore-1.0.0.preferences_pb.b64"),
    ).first { it.exists() }.let { java.util.Base64.getMimeDecoder().decode(it.readText()) }

    // The production handler, so deleting or breaking it fails here. The
    // scope is the caller's so a test can cancel one store before reopening
    // the same file (DataStore forbids two active stores on one file).
    private fun storeOn(
        file: File,
        scope: kotlinx.coroutines.CoroutineScope =
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.SupervisorJob()),
    ) = PreferenceDataStoreFactory.create(
        corruptionHandler = damagedPreferencesHandler("launcher settings"),
        scope = scope,
        produceFile = { file },
    )

    @Test fun aFileWrittenByDataStore100ReadsBack() = runBlocking {
        val dir = Files.createTempDirectory("datastore-golden").toFile()
        val file = File(dir, "launcher_settings.preferences_pb")
        file.writeBytes(fixtureBytes())
        val prefs = storeOn(file).data.first()
        assertEquals("Dark", prefs[theme])
        assertEquals(setOf("content://com.android.externalstorage.documents/tree/primary%3AROMs"), prefs[romFolders])
        assertEquals(true, prefs[boxArt])
        assertEquals(20454L, prefs[lastLookDay])
    }

    @Test fun writingKeepsTheSameKeysAndValues() = runBlocking {
        val dir = Files.createTempDirectory("datastore-golden").toFile()
        val file = File(dir, "launcher_settings.preferences_pb")
        file.writeBytes(fixtureBytes())
        val scope = kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.SupervisorJob())
        storeOn(file, scope).edit { it[theme] = "Light" }
        // Join, not just cancel: DataStore forbids two active stores on one
        // file, and a bare cancel returns while the first store may still
        // hold it, racing the reopen below.
        scope.coroutineContext[Job]!!.cancelAndJoin()
        // Reopen a fresh store: the same instance's cache could mask a
        // serialization break.
        val prefs = storeOn(file).data.first()
        assertEquals("Light", prefs[theme])
        assertEquals(setOf("content://com.android.externalstorage.documents/tree/primary%3AROMs"), prefs[romFolders])
        assertEquals(true, prefs[boxArt])
        assertEquals(20454L, prefs[lastLookDay])
        assertTrue(file.length() > 0)
    }

    /**
     * Writing the fixture's values from empty under the current DataStore
     * produces the fixture's exact bytes: the format did not move, which is
     * what makes the rollback direction (devtools/datastore-rollback) hold.
     */
    @Test fun writingTheSameValuesProducesTheSameBytes() = runBlocking {
        val dir = Files.createTempDirectory("datastore-golden").toFile()
        val file = File(dir, "launcher_settings.preferences_pb")
        storeOn(file).edit {
            it[theme] = "Dark"
            it[romFolders] = setOf("content://com.android.externalstorage.documents/tree/primary%3AROMs")
            it[boxArt] = true
            it[lastLookDay] = 20454L
        }
        assertEquals(fixtureBytes().toList(), file.readBytes().toList())
    }

    @Test fun aDamagedFileStartsFromEmpty() = runBlocking {
        val dir = Files.createTempDirectory("datastore-golden").toFile()
        val file = File(dir, "launcher_settings.preferences_pb")
        file.writeBytes(byteArrayOf(0x7f, 0x01, 0x02, 0x03))
        val prefs = storeOn(file).data.first()
        assertEquals(emptyPreferences(), prefs)
    }
}
