package com.joeysretro.joey64.platform

import com.joeysretro.joey64.launcher.data.LibraryDb
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlatformActualsTest {
    private fun tmp(): File = Files.createTempDirectory("joey64-test").toFile()

    @Test fun sharedPrefsXmlRoundTrip() {
        val xml = """<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="tree">/storage/1234-ABCD/Joey64 &amp; &lt;x&gt;</string>
    <boolean name="nosticks_note" value="true" />
    <int name="v" value="3" />
    <long name="lastExitTime" value="1766300000000" />
    <float name="k:0:1" value="0.75" />
    <set name="s"><string>a</string><string>b&#10;c</string></set>
    <null name="gone" />
</map>"""
        val m = SharedPrefsXml.parse(xml)
        assertEquals("/storage/1234-ABCD/Joey64 & <x>", m["tree"])
        assertEquals(true, m["nosticks_note"]); assertEquals(3, m["v"])
        assertEquals(1766300000000L, m["lastExitTime"]); assertEquals(0.75f, m["k:0:1"])
        assertEquals(setOf("a", "b\nc"), m["s"]); assertFalse("gone" in m)
        assertEquals(m, SharedPrefsXml.parse(SharedPrefsXml.write(m)))
        assertFailsWith<Exception> { SharedPrefsXml.parse("<map><string name=\"x\">trunc") }
        assertFailsWith<Exception> { SharedPrefsXml.parse("<map><bogus name=\"x\"/></map>") }
    }

    @Test fun keyValueStoreContract() {
        val dir = tmp()
        val kv = JvmKeyValueStore(dir, "device")
        assertTrue(kv.edit().putString("a", "1").putInt("n", 2).commit())
        assertEquals("1", JvmKeyValueStore(dir, "device").getString("a", null))
        kv.edit().clear().putString("b", "2").apply(); KeyValueStores.flush()
        assertNull(kv.getString("a", null)); assertEquals("2", kv.getString("b", null))
        kv.edit().putString("b", null).commit(); assertFalse(kv.contains("b"))
        kv.edit().putInt("n", 5).commit()
        assertFailsWith<ClassCastException> { kv.getString("n", null) }
        // .bak from a cut write is restored
        File(dir, "device.xml.bak").writeText(SharedPrefsXml.write(mapOf("x" to "bak")))
        assertEquals("bak", JvmKeyValueStore(dir, "device").getString("x", null))
        // damaged reads empty, kept aside
        File(dir, "bad.xml").writeText("not xml")
        val bad = JvmKeyValueStore(dir, "bad")
        assertNull(bad.getString("x", null)); assertTrue(File(dir, "bad.xml.damaged").exists())
    }

    @Test fun appDirsResolution() {
        val env = mapOf("HOME" to "/home/u", "XDG_DATA_HOME" to "/xdg/data", "XDG_CACHE_HOME" to "/xdg/cache")
        var d = JvmAppDirs.resolve(emptyArray(), env)
        assertEquals("/xdg/data/joey64/files", d.files.path); assertEquals("/xdg/cache/joey64", d.cache.path)
        d = JvmAppDirs.resolve(arrayOf("--home", "/card/joey64"), env)
        assertEquals("/card/joey64/files", d.files.path); assertEquals("/card/joey64/cache", d.cache.path)
        d = JvmAppDirs.resolve(emptyArray(), mapOf("HOME" to "/home/u", "JOEY64_HOME" to "/env/home"))
        assertEquals("/env/home/shared_prefs", d.sharedPrefs.path)
        d = JvmAppDirs.resolve(emptyArray(), mapOf("HOME" to "/home/u"))
        assertEquals("/home/u/.local/share/joey64/databases", d.databases.path)
        assertEquals("/home/u/.cache/joey64", d.cache.path)
    }

    @Test fun pathStorage() {
        val root = tmp(); val sub = File(root, "ROMs/n64").apply { mkdirs() }
        val st = PathStorage()
        assertTrue(st.isOwn("/x")); assertFalse(st.isOwn("content://x"))
        assertTrue(st.readableNow(sub.path)); assertFalse(st.readableNow(File(root, "nope").path))
        assertTrue(st.overlaps(root.path, sub.path)); assertFalse(st.overlaps(sub.path, File(root, "other").path))
        assertEquals(sub.path + "/", st.childPrefix(sub.path))
        assertEquals(File(sub, "a.z64").path, st.fileRef(sub.path, listOf("a.z64")))
        assertNull(st.gameFile("content://x")); assertEquals("/a/b.z64", st.gameFile("file:///a/b.z64"))
        val space = st.space(sub.path)
        space.openWrite(listOf("saves", "a.srm")).use { it.write(byteArrayOf(1, 2)) }
        assertTrue(space.exists(listOf("saves", "a.srm")))
        // missing root is never created
        val missing = File(root, "gone")
        assertFailsWith<Exception> { st.space(missing.path).list(emptyList()) }
        assertFalse(missing.exists())
        // mount guard: dev changes -> writes refused
        var dev = 1L
        val guarded = PathSpace(sub, devOf = { dev })
        dev = 2L
        assertFailsWith<Exception> { guarded.openWrite(listOf("x")) }
        assertFailsWith<Exception> { guarded.list(emptyList()) }
    }

    @Test fun platformValuesRoundTrip() {
        val android = JSONObject().put("uri", "content://tree/1").put("name", "Shaders")
        val linuxOwn = JSONObject().put("uri", "/card/shaders").put("name", "Shaders")
        val merged = PlatformValues.merge(linuxOwn, android, PlatformKind.Linux)
        assertEquals("content://tree/1", merged.getString("uri"))
        assertEquals("/card/shaders", merged.getJSONObject("linux").getString("uri"))
        // Android writer preserves linux
        val rewritten = PlatformValues.preserving(
            JSONObject().put("uri", "content://tree/2").put("name", "S2"), merged, PlatformKind.Android)
        assertEquals("/card/shaders", rewritten.getJSONObject("linux").getString("uri"))
        assertEquals("rom_folders_linux", PlatformValues.flatKey("rom_folders", PlatformKind.Linux))
        assertEquals("rom_folders", PlatformValues.flatKey("rom_folders", PlatformKind.Android))
        assertTrue(PlatformValues.validLinuxFolders(listOf("/a/b")))
        assertFalse(PlatformValues.validLinuxFolders(listOf("relative", "/a/../b")))
    }

    @Test fun credentialStore() {
        val dir = tmp()
        val store = FileCredentialStore(File(dir, "no_backup"))
        val sealed = store.seal("token".toByteArray())
        assertEquals("token", String(store.open(sealed)!!))
        val key = File(dir, "no_backup/signin.key")
        assertTrue(key.exists())
        runCatching {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(key.toPath())))
        }
        // Android version-1 sealed text refused
        val androidBox = GcmBox(1) { SecretKeySpec(ByteArray(32) { 1 }, "AES") }
        assertNull(store.open(androidBox.seal("x".toByteArray())))
        assertNull(androidBox.open(sealed))
        assertNull(store.open("garbage"))
    }

    @Test fun jdbcLibraryDb() {
        val dir = tmp()
        val exec = JdbcSqlExecutor(File(dir, "library.db"), File(dir, "cache"))
        val s = exec.writeSession()
        val v = s.query("PRAGMA user_version").use { it.moveToFirst(); it.getInt(0) }
        assertEquals(10, v)
        val jm = s.query("PRAGMA journal_mode").use { it.moveToFirst(); it.getString(0) }
        assertEquals("wal", jm?.lowercase())
        val fk = s.query("PRAGMA foreign_keys").use { it.moveToFirst(); it.getInt(0) }
        assertEquals(1, fk)
        // insert + ignore conflict + null getters
        val id = s.insert("games", RowValues().apply {
            put("md5", "abc"); put("crc32", "1"); put("title", "T"); put("added_at", 1L)
        }, Conflict.Throw)
        assertTrue(id > 0)
        assertEquals(-1L, s.insert("games", RowValues().apply {
            put("md5", "abc"); put("crc32", "1"); put("title", "T"); put("added_at", 1L)
        }, Conflict.Ignore))
        s.query("SELECT header_id FROM games").use {
            assertTrue(it.moveToFirst()); assertTrue(it.isNull(0)); assertNull(it.getString(0)); assertEquals(0L, it.getLong(0))
        }
        // transaction sees own writes; rollback discards
        s.transaction {
            insert("collections", RowValues().apply { put("name", "C"); put("position", 0); put("created_at", 1L) }, Conflict.Throw)
            query("SELECT COUNT(*) FROM collections").use { it.moveToFirst(); assertEquals(1, it.getInt(0)) }
        }
        runCatching { s.transaction { exec("INSERT INTO collections(name,position,created_at) VALUES('D',1,1)"); error("boom") } }
        s.query("SELECT COUNT(*) FROM collections").use { it.moveToFirst(); assertEquals(1, it.getInt(0)) }
        s.execStep("ALTER TABLE games ADD COLUMN title TEXT") // duplicate column passed over
        // LibraryDb over JDBC
        val db = LibraryDb(exec)
        assertTrue(db.exportLists().toString().isNotEmpty())
    }

    @Test fun platformStoresPathAndDamaged() = runBlocking {
        val root = tmp()
        val dirs = SimpleAppDirs(File(root, "files"), File(root, "cache"), File(root, "no_backup"),
            File(root, "shared_prefs"), File(root, "databases"), File(root, "lib"))
        val store = PlatformStores.get(dirs, "launcher_settings", "launcher settings")
        val key = stringPreferencesKey("theme")
        store.edit { it[key] = "Dark" }
        assertEquals("Dark", store.data.first()[key])
        assertTrue(File(root, "files/datastore/launcher_settings.preferences_pb").exists())
        // damaged file reads empty through handler (fresh name)
        val f = File(root, "files/datastore/signin.preferences_pb")
        f.parentFile.mkdirs(); f.writeBytes(byteArrayOf(1, 2, 3, 4, 5))
        val signin = PlatformStores.get(dirs, "signin", "sign-in settings")
        assertNull(signin.data.first()[stringPreferencesKey("user")])
    }

    @Test fun logSessionsPrune() {
        val dir = tmp()
        for (i in 1..25) {
            val name = "202612%02d-120000-%d".format(i, 1000 + i)
            File(dir, "$name-app.log").writeText("x"); File(dir, "$name-system.log").writeText("y")
        }
        LogSessions.prune(dir)
        val apps = dir.listFiles()!!.count { it.name.endsWith("-app.log") }
        assertEquals(19, apps)
        assertEquals(dir.listFiles()!!.count { it.name.endsWith("-system.log") }, apps)
        assertTrue(LogSessions.sessionName(java.util.Date(0), 42).endsWith("-42"))
    }

    @Test fun deviceAndAssetsAndClipboard() {
        assertEquals("RG ARC-D", LinuxDeviceInfo(read = { p ->
            when (p) { "/proc/device-tree/model" -> "RG ARC-D\u0000"; else -> null } }).model())
        val root = tmp(); File(root, "pakdb.tsv").writeText("hi")
        assertEquals("hi", JvmBundledAssets(root).readText("pakdb.tsv"))
        assertFailsWith<Exception> { JvmBundledAssets(root).open("../escape") }
        val clip = InAppClipboard(); clip.setText("abc", "label"); assertEquals("abc", clip.text)
        var shown: String? = null
        JvmUrlOpener(showAddress = { shown = it }, env = emptyMap()).open("https://example.com")
        assertEquals("https://example.com", shown)
    }

    @Test fun jvmResourcesResolve() {
        val cl = javaClass.classLoader
        for (name in listOf("ic_add", "ic_folder", "rail_logo"))
            assertTrue(cl.getResource(
                "composeResources/com.joeysretro.joey64.shared.generated.resources/drawable/$name.xml") != null, name)
        for (name in listOf("rubik_variable", "rubik_black_italic"))
            assertTrue(cl.getResource(
                "composeResources/com.joeysretro.joey64.shared.generated.resources/font/$name.ttf") != null, name)
        assertEquals("ic_add", com.joeysretro.joey64.launcher.text.resName(
            com.joeysretro.joey64.Drawables, com.joeysretro.joey64.Drawables.ic_add.value))
    }
}
