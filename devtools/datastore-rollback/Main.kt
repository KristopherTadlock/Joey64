// DataStore format provenance + rollback check (PR 1 review).
//
// Modes:
//   write <file>            write the golden values (the fixture's contents)
//   read  <file>            read and assert the golden values
//   edit  <file>            change theme, assert the rest survives
//
// verify.sh compiles this twice: against DataStore 1.1.7 (write) and
// against 1.0.0 (read + edit), proving a 1.1.7-written file rolls back to
// the version every installed copy shipped with. The committed fixture
// (datastore-1.0.0.preferences_pb.b64) is this program's `write` output
// under 1.0.0, base64-encoded; rerun verify.sh to regenerate/check it.
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File

val theme = stringPreferencesKey("theme")
val romFolders = stringSetPreferencesKey("rom_folders")
val boxArt = booleanPreferencesKey("download_box_art")
val lastLookDay = longPreferencesKey("last_look_day")
val roms = setOf("content://com.android.externalstorage.documents/tree/primary%3AROMs")

fun store(file: File) = PreferenceDataStoreFactory.create(
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
    produceFile = { file },
)

fun main(args: Array<String>) { runBlocking {
    val file = File(args[1])
    when (args[0]) {
        "write" -> store(file).edit {
            it[theme] = "Dark"; it[romFolders] = roms; it[boxArt] = true; it[lastLookDay] = 20454L
        }
        "read" -> {
            val p = store(file).data.first()
            check(p[theme] == "Dark") { "theme=${p[theme]}" }
            check(p[romFolders] == roms) { "rom_folders=${p[romFolders]}" }
            check(p[boxArt] == true) { "download_box_art=${p[boxArt]}" }
            check(p[lastLookDay] == 20454L) { "last_look_day=${p[lastLookDay]}" }
            println("read OK: theme=${p[theme]} rom_folders=${p[romFolders]} box_art=${p[boxArt]} day=${p[lastLookDay]}")
        }
        "edit" -> {
            val s = store(file)
            s.edit { it[theme] = "Light" }
            val p = s.data.first()
            check(p[theme] == "Light" && p[romFolders] == roms && p[boxArt] == true && p[lastLookDay] == 20454L) {
                "after edit: $p"
            }
            println("edit OK")
        }
        else -> error("mode ${args[0]}")
    }
} }
