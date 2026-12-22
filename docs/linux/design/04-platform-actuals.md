# Platform actuals: storage, settings files, database and services on Linux

> Design only. Item 4 of 15 in the Linux port stack (docs/linux/design/00-plan.md). No code in this PR.

## Problem

PR 1 (`refactor/shared-architecture` at `73097018`) gave shared code a few seams and Android actuals for them, and left the rest for the Linux shell:

- Seams with an Android actual and nothing on the JVM: `KeyValueStore` (`shared/src/commonMain/kotlin/com/joeysretro/joey64/platform/KeyValueStore.kt:14`, "Android's shared_prefs/<name>.xml files are byte-identical", `:11-12`), `SqlExecutor` (`.../platform/SqlExecutor.kt:42`, "SQLiteOpenHelper on Android and JDBC on Linux", `:5`), and `BundledAssets`, `Clipboard`, `ShareService`, `UrlOpener` (`shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/platform/Seams.kt:18-36`; Android actuals in `app/src/main/java/com/joeysretro/joey64/platform/AndroidSeams.kt:10-48`).
- JVM stubs: `resPainter` draws nothing (`shared/src/jvmMain/kotlin/com/joeysretro/joey64/launcher/text/ResTextJvm.kt:48`), `resFontFamily` is the platform default (`:56`), and there is "no JVM Words yet" (`:18`).
- Seams that do not exist yet: "picked folder, pad identity, app dirs, build info, credential store ... arrive with the Linux shell in PR 2" (`Seams.kt:12-13`).

What Android does today, which Linux must match:

| Area | Android today | Evidence |
|---|---|---|
| App directories | `filesDir` (136 uses under `app/src/main/java`), `cacheDir` (21), `noBackupFilesDir`, `getExternalFilesDir`, `nativeLibraryDir` | `DataFolder.kt:49`; `DataFolderMove.kt:121`; `MainActivity.kt:216, 2014` |
| Small settings | ~25 `SharedPreferences` files through `Context.kv(name)` (for example `device`, `data_folder`, `settings_mirror`, `ra_settings`, `sticks`) | `shared/src/androidMain/.../platform/AndroidKeyValueStore.kt:13-14` |
| Launcher settings | DataStore `launcher_settings`, keys `rom_folders`, `gb_folders`, `data_folder` hold SAF tree URIs | `app/.../launcher/settings/SettingsStore.kt:69, 156-158`; `LauncherSettings.romFolders` "Tree URIs" `:31-36` |
| Sign-in | DataStore `signin` (`user`, `token_sealed`), the token sealed by AES-256/GCM with an AndroidKeyStore key (alias `joey64_signin`, version byte 1) | `SignInStore.kt:21, 53-54, 59-99` |
| Library database | `library.db`, schema v10, WAL and foreign keys in `onConfigure`, upgrade steps in the helper | `shared/src/androidMain/.../launcher/data/LibraryDbAndroid.kt:22-57`; `LibraryDb.kt:22, 872` |
| Picked folders | SAF tree URIs with persisted grants; `TreeSpace` lists by document id; `content://` launches | `launcher/storage/RomFolders.kt:24-93`; `TreeSpace.kt:26-31`; `FileLaunch.kt:13-52` |
| Data folder | `shared_prefs/data_folder.xml` key `tree` (a tree URI) or Joey64's own storage (`DirSpace(filesDir)`) | `DataFolders.kt:21-26`; `DataFolder.kt:49-55` |
| Data folder layout | `saves`, `states`, `screenshots`, `textures`, `cheats`, `boxart`, `backups`, `bios`, `.nomedia` in the hidden ones; `settings/Joey64 settings.zip` | `shared/.../launcher/storage/DataKind.kt:8-25`; `saves/SettingsMirror.kt:39-40` |
| Image decode/encode | `BitmapFactory` and `Bitmap.compress` (27 `BitmapFactory.` calls) in box art, covers, states, screenshots, previews | `BoxArt.kt:79-91, 379-388`; `CoverImages.kt:37`; `FramePicture.kt:37-44`; `GameScreenshots.kt:37-42` |
| Build info | `BuildConfig.PLAY` (9 uses), `DEBUG` (27), `VERSION_NAME` (16), `GIT_COMMIT`, `GIT_DIRTY`, `BUILD_TIME`, `TRANSLATIONS`, `SS_DEV_*` | `app/build.gradle.kts:108-134, 159-162` |
| Logging | `JLog` sink: the native session-log sink, logcat as fallback; sessions in `files/logs/`, 20 kept | `app/.../JLog.kt:6-14`; `LogFiles.kt:40, 49, 58-69` |

Folder references that travel between devices today: `launcher.json` in every backup and in the settings copy carries `gb_folders` as `content://` tree URIs (`AppBackup.kt:201`; `GameBoyFolders.kt:11-17` accepts only the `content` scheme); `files/video/slang/folder.json` and `files/video/overlays/folder.json` carry a `uri` (`video/Slang.kt:37`, `video/RaOverlay.kt:40`) and both sit in the Settings part (`AppBackup.kt:91`); `controls/all.json` and `games/*.json` carry `gbGame`/`gbSave` URIs (`shared/.../controls/ControlsModel.kt:232-233`). A firmware may also copy `shared_prefs` and `files/controls` etc. between installs: thimsy-os's "Keep Emulator Files on microSD" copies exactly those for Joey64 and leaves `files/datastore` alone because it names folders by grant (`nano/NanoEmuSync.cpp:48-57`). On Linux none of the above exists.

## Goal

Every platform seam shared code calls has a working JVM actual on Linux handhelds, the files Joey64 writes are the same files with the same names, keys and formats as on Android (D7), and a folder reference written by one platform is never read or lost by the other (port design §7.5).

## Shared core and platform layers

This item defines the seams themselves, so its split is the plan's rule in its plainest form: every seam interface, every format rule and every piece of logic that does not call an operating-system API goes into `shared/src/jvmCommonMain` and is used by both platforms (the per-platform value rule, the database schema steps, the DataStore factory and corruption handler, the credential sealing format, the session-log naming and pruning, the install sequence); each platform layer is the thinnest wrapper over its own OS service (SAF, SharedPreferences, `SQLiteOpenHelper`, the Android Keystore, `BitmapFactory` on Android; plain files, a SharedPreferences-format writer, JDBC, a key file, Skia on Linux). Linux's actuals live in `shared/src/jvmMain`, so a later desktop target reuses them, and `:linuxApp` only wires them.

| Piece | Shared core | Android layer | Linux layer | Why platform-specific |
|---|---|---|---|---|
| Seam interfaces | `Storage`, `AppDirs`, `CredentialStore`, `BuildInfo`, `ImageCodec`, `PlatformValues` in `jvmCommonMain`; `KeyValueStore`, `SqlExecutor` in `commonMain` | actuals in `shared/src/androidMain` | actuals in `shared/src/jvmMain` | nothing in the interfaces |
| Install sequence | `Platform.install(parts)` in `jvmCommonMain`: sets `JLog.sink`, `BuildInfo`, the resource tables, `InputNames.platformName`, ScreenScraper's values, `NativeSevenZReader`, the stores | `AndroidShell.install()` builds Android's parts and calls it | `LinuxShell.install()` builds Linux's parts and calls it | each shell constructs its own actuals |
| App directories | `AppDirs` | `Context` directories | `JvmAppDirs` (`--home`, `JOEY64_HOME`, XDG) | Android's `Context` vs environment and XDG |
| Small settings | `KeyValueStore` contract | `AndroidKeyValueStore` over SharedPreferences | `JvmKeyValueStore`, `SharedPrefsXml` | SharedPreferences is Android's; Linux writes its format |
| DataStore files | `PlatformStores` (one `PreferenceDataStoreFactory` per file at `files/datastore/<name>.preferences_pb`) and `damagedPreferencesHandler` | none: the two `preferencesDataStore` delegates are replaced by `PlatformStores` | none | nothing platform-specific |
| Library database | `LibraryDb`, `LibrarySchema` create and upgrade steps | `SQLiteOpenHelper` actual | `JdbcSqlExecutor` | Android's SQLite framework vs JDBC |
| Picked folders | `Storage` contract, `FileSpace`, `DirSpace`, `FileCopy` | `TreeSpace`, SAF grants, `content://` launches | `PathStorage`, `PathSpace` (a wrapper of the shared `DirSpace` adding `fsync` and the mount guard) | SAF vs plain paths; the guard reads Unix device numbers |
| Per-platform values | `PlatformValues` and the naming rule | writers merge through it | writers merge through it | nothing platform-specific |
| Credential store | `GcmBox`: the sealed format (version byte, 12-byte IV, ciphertext and tag, base64), seal and open | AndroidKeyStore key, alias `joey64_signin`, version 1 | key file `no_backup/signin.key` (0600), version 2 | hardware key store vs a file key |
| Build info | `BuildInfo`; the values derived once in `buildSrc` (git commit, dirty flag, translations, scrambled ScreenScraper values) | `BuildConfig` fields from those values | `joey64-build.properties` from those values | Android's `BuildConfig` vs a jar resource |
| Device model | the `DeviceInfo` seam item 12 extends | `Build.MODEL` | device tree and DMI reader | OS identity sources |
| Image codec | `ImageCodec` | `BitmapFactory`, `Bitmap.compress` | `SkiaImageCodec` | Skiko is not on Android; `BitmapFactory` is not on the JVM |
| Assets, resources, words | resource ids and the generator (`devtools/gen-res.py`) | `AssetManager`, `R`, `ResTable` | `JvmBundledAssets`, `ResJvm`, `JvmWords` | Android's resource system |
| Clipboard, share, URL | `Clipboard`, `ShareService`, `UrlOpener` seams | Android services | in-app clipboard, copy to the data folder, `xdg-open` or a pop-up | OS services |
| Logging | `NativeLogSink` (native session sink with a platform fallback) and `LogSessions` (session names, the 20 kept, pruning, `openLog`) | logcat fallback and logcat capture | stderr fallback and the stderr pipe | logcat is Android's |

Shared-core share: by section 1's file list and the changes below, an estimate of 12 shared files (the six seam files, `Platform.kt`, `PlatformStores`, `LibrarySchema`, `GcmBox`, `NativeLogSink`, `LogSessions`, roughly 900 lines) against 11 Linux actual files in `jvmMain` plus `LinuxShell` (roughly 1,800 lines, the largest being `JdbcSqlExecutor`, `SharedPrefsXml` and `PathStorage`) and Android actuals that mostly wrap today's code (roughly 400 lines).

## Scope

- The picked-folder seam (seam 1) with its plain-path Linux actual, and `PathSpace`, the durable `FileSpace` for paths.
- App directories (seam 2): the Linux root, its internal layout, the cache, the data folder.
- `KeyValueStore` on Linux, in Android's SharedPreferences XML format.
- DataStore file locations (seam 3) for `launcher_settings` and `signin`.
- `SqlExecutor` over JDBC SQLite (seam 4), with the schema's create and upgrade steps shared.
- The per-platform value rule: naming, the writers that must keep the other platform's values, and the settings copy and backup filtering, with round-trip tests.
- Credential store (seam 15), build and device info (seam 14), image codec (seam 12).
- JVM actuals for `BundledAssets`, `Clipboard`, `ShareService`, `UrlOpener`, `resPainter`, `resFontFamily` and `Words`.
- The Linux log sink and the session log files' place and naming.
- The Android changes these need (listed in §13), with an Android device check list.

## Not in scope

- The folder and file browser that picks folders: item 6. This item defines what a pick returns.
- `PlatformBackHandler` and the window token (`PlatformUiJvm.kt:20, 29`): item 6. `rememberKeySender` and `rememberLeaveTouchMode` (`:23, 26`): item 5, which owns the input path they feed.
- Pad identity (seam 5): item 5. Controller bindings (each player's `device` in the controls files, `controls/seen.txt`, `shared_prefs/sticks.xml` and the like): not in this design; Kristopher decided on 2026-12-21 that they are platform-local and off the SD card, and separate controller binding work designs them (05 §5).
- Moving `DataFolder`, `DataFolders`, `RomFolders`, the scan, `SettingsStore`, `AppBackup` and `SettingsMirror` into shared code and onto these seams: item 7 (library, data folder, backups) and item 8 (settings). This item makes only the changes in §13.
- Switching each `BitmapFactory` call site to the codec: the item that moves the file (7 for box art and covers, 9 for states, 10 for screenshots and the held picture, 11 for previews and overlays).
- Texture packs' descriptor hand-off (`NativeFdSpace.kt:18-35`, used only by `TexturePacks.kt:728`): item 11.
- What the session log header holds, previous-exit records, Share logs and reports: item 12. Language choice: item 13. Packaging the assets, the JRE and native libraries: item 14. thimsy-os paths and the card mirror: item 15.
- `recent.json` for JoeyOS (`RecentlyPlayed.kt:10-18`): Android only. Frontends on Linux use item 14's CLI.

## Proposed design

### 1. Where the code lives

Following the port design (§4.4, "handheld-specific actuals ... are injected from `:linuxApp`"):

- `shared/src/jvmMain/kotlin/com/joeysretro/joey64/platform/`: JVM-common actuals a later desktop target also uses: `JvmKeyValueStore.kt`, `SharedPrefsXml.kt`, `JdbcSqlExecutor.kt`, `PathStorage.kt` (with `PathSpace`), `JvmAppDirs.kt`, `FileCredentialStore.kt`, `SkiaImageCodec.kt`, `JvmBundledAssets.kt`, `InAppClipboard.kt`, `JvmWords.kt`, `JvmLogSink.kt`.
- `shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/platform/`: the new seam interfaces (`Storage.kt`, `AppDirs.kt`, `CredentialStore.kt`, `BuildInfo.kt`, `ImageCodec.kt`, `PlatformValues.kt`) beside `Seams.kt`.
- `shared/src/androidMain/...`: Android actuals that wrap today's code without changing it (§13).
- `:linuxApp` (item 1): only the wiring, `LinuxShell.install()`, the counterpart of `AndroidShell.install()` (`app/.../JLog.kt:21-37`): it builds `AppDirs` from the command line and environment and the Linux actuals, and hands them to the shared install. Shared code reaches them through one `Platform` object (`shared/.../platform/Platform.kt`) set once at start, as `JLog.sink` is today.
- The install sequence itself is shared: `Platform.install(parts: PlatformParts)` in `jvmCommonMain` sets `JLog.sink`, `BuildInfo`, the resource tables, `InputNames.platformName` (item 5), ScreenScraper's scrambled values and version from `BuildInfo` (today read from `BuildConfig` at `JLog.kt:26-28`), the `NativeSevenZReader` reader (item 2) and the stores. `AndroidShell.install()` keeps its name and callers and becomes "build Android's parts, call `Platform.install`", so what is installed, and in which order, is one list for both platforms instead of two that can drift (changed from two hand-written install bodies).

### 2. App directories (seam 2)

```kotlin
interface AppDirs {
    val files: File        // Android filesDir
    val cache: File        // cacheDir
    val noBackup: File     // noBackupFilesDir
    val sharedPrefs: File  // <data dir>/shared_prefs
    val databases: File    // <data dir>/databases
    val nativeLibs: File   // nativeLibraryDir: host library and core (item 2, item 14)
}
```

Linux layout, one root that mirrors Android's private data directory so every relative path is the same:

| Linux | Android |
|---|---|
| `<root>/files/` (with `controls/`, `video/`, `audio/`, `emulation/`, `onscreen/`, `savesettings/`, `logs/`, `datastore/`, and the data kinds when no data folder is picked) | `/data/data/com.joeysretro.joey64/files/` |
| `<root>/shared_prefs/<name>.xml` | `shared_prefs/<name>.xml` |
| `<root>/databases/library.db` (and `-wal`, `-shm`) | `databases/library.db` |
| `<root>/no_backup/` | `no_backup/` |
| `<cache>` | `cache/` |
| `<install>/lib/` | `nativeLibraryDir` |

Root resolution, first match wins: `--home <dir>` on the command line; `JOEY64_HOME`; `$XDG_DATA_HOME/joey64`; `$HOME/.local/share/joey64`. Cache: `<root>/cache` when the root came from `--home` or `JOEY64_HOME` (a self-contained tree, the shape firmware packages want); otherwise `$XDG_CACHE_HOME/joey64`, else `$HOME/.cache/joey64`. `~/.config/joey64` is not used: splitting settings from data would give the settings copy, backups (`AppBackup.settingsFile`, "files/<path>", `AppBackup.kt:102-106`) and any firmware copier two roots where Android has one (open question 1, decided: one root).

At start the shell creates the root with mode 0700, checks it is writable with a probe file, and refuses to start with a plain message naming the path when it is not (the capability probe of item 14 shows it). External-files uses on Android are developer starts and Android-only files (`MainActivity.kt:2014, 2274, 5863`, `RecentlyPlayed.kt`): Linux has no external files directory; developer ROM paths come from item 14's CLI.

The data folder: Joey64's own storage is `<root>/files` exactly as Android's `DataFolder.internal` uses `filesDir` (`DataFolder.kt:49`); a picked data folder is a `FolderRef` (§6) with the identical `DataKind` layout, `.nomedia` files included (they keep a card's covers out of Android's gallery when the card moves back, `DataKind.kt:4-6`).

### 3. `KeyValueStore` on Linux: Android's SharedPreferences XML

`JvmKeyValueStore(dirs.sharedPrefs, name)` reads and writes `<root>/shared_prefs/<name>.xml` in the format Android's SharedPreferences writes:

```xml
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="tree">/storage/1234-ABCD/Joey64</string>
    <boolean name="nosticks_note" value="true" />
    <int name="v" value="3" />
    <long name="lastExitTime" value="1766300000000" />
    <float name="k:0:1" value="0.75" />
    <set name="s"><string>a</string></set>
</map>
```

Types map 1:1 to the interface's getters; `<null name=".."/>` is read as absent. Text is XML-escaped (`&amp; &lt; &gt; &quot; &apos;` and numeric references for control characters); floats use `Float.toString`. The reader is a small purpose-built pull parser for this format (no JAXP, so item 14's trimmed JRE needs no `java.xml` module), with a size cap and a strict element set; anything else makes the file damaged.

Why this format and not another. The alternatives were JSON per store, Java `Properties`, or one SQLite table. The XML wins on the one thing that matters for D7: a `shared_prefs` file copied from an Android install to a Linux one, or back, reads the same on both. That is not hypothetical: firmware copiers move `shared_prefs` between installs (`NanoEmuSync.cpp:51`), and the settings that live there (`device` flags, `ra_settings`, `states`; controller bindings such as `sticks.xml` are platform-local and not this design's, 05 §5) are exactly what such a copy carries. JSON or Properties would make every such copy silently empty on the other platform and need a converter in each copier. The cost of XML is about 250 lines and a golden test; the file is not byte-identical to Android's (Android writes in its own map order), only format-identical, which is what readers need.

Semantics follow the interface contract (`KeyValueStore.kt:3-12`) and Android's implementation:

- One in-memory map per file per process, loaded on first use; a get of the wrong type throws `ClassCastException`, as Android does.
- `edit()` batches; `clear()` applies before that editor's puts; `putString(k, null)` removes.
- `apply()` changes memory at once and queues the write on one writer thread per process; `commit()` writes and syncs before returning, and answers false on failure (the caller in `DataFolders.set` relies on that, `DataFolders.kt:32-46`).
- Durability as Android: rename `<name>.xml` to `<name>.xml.bak`, write the new file, `fsync` it and its directory, delete the `.bak`. On load, a `.bak` beside the file means the last write did not finish: the `.bak` is the good copy and is renamed back. A file that will not parse is logged, renamed to `<name>.xml.damaged`, and read as empty (Android drops it the same way, inferred from `SharedPreferencesImpl`; not in this repository).
- `KeyValueStores.flush()` waits for queued `apply()` writes; the shell calls it on pause, before the re-exec into game mode (item 3) and at exit, as Android's queued work waits at activity stop.
- Only one Joey64 process runs at a time on Linux (item 3's process model), so no cross-process reload is needed, as on Android with `MODE_PRIVATE`.

### 4. DataStore files (seam 3)

`launcher_settings` and `signin` stay Jetpack DataStore Preferences files with the same names and keys: `<root>/files/datastore/launcher_settings.preferences_pb` and `signin.preferences_pb`, the path Android's `preferencesDataStore(name = ...)` uses (`SettingsStore.kt:69`, `SignInStore.kt:21`). `jvmCommonMain` gains `datastore-preferences-core` (already in the version catalog, `gradle/libs.versions.toml:43`; its `PreferenceDataStoreFactory` is what `app/src/test/.../launcher/settings/DataStoreGoldenTest.kt` uses). `PlatformStores` (`jvmCommonMain`) hands out one `DataStore<Preferences>` per file per process, on both platforms: `PreferenceDataStoreFactory.create(corruptionHandler = damagedPreferencesHandler(...)) { File(dirs.files, "datastore/<name>.preferences_pb") }` with the same handler (`DataStoreCorruption.kt:14-18`, moved to `jvmCommonMain`). This is what Android's `preferencesDataStore` delegate does with `preferencesDataStoreFile(name)`, the same path, so Android replaces its two delegates (`SettingsStore.kt:69-70`, `SignInStore.kt:21-22`) with `PlatformStores` instead of keeping a second way to open the same files (changed from "Android keeps today's delegates"). Both delegates go in the same commit, because two `DataStore` instances on one file in one process fail at the first write. The golden fixture of `DataStoreGoldenTest` is read by the Linux test too.

### 5. Library database: JDBC SQLite (seam 4)

`JdbcSqlExecutor(File(dirs.databases, LibraryDb.NAME))` implements `SqlExecutor` over xerial `sqlite-jdbc` (bundled SQLite, Linux aarch64 glibc native included):

- **Opening**: `PRAGMA foreign_keys=ON`, `journal_mode=WAL`, `busy_timeout=5000`, matching `onConfigure` (`LibraryDbAndroid.kt:22-25`). Version handling copies `SQLiteOpenHelper`: read `PRAGMA user_version`; 0 runs the create steps; lower runs the upgrade steps; higher is kept and logged (`onDowngrade`, `:65-67`); each in one transaction that ends by setting `user_version`.
- **Shared steps**: the create list and the upgrade ladder move from the Android helper (`:27-57`) into `LibrarySchema.create(session)` and `LibrarySchema.upgrade(session, oldVersion)`, called by both actuals. The Android helper keeps its `onCreate`/`onUpgrade` signatures and calls them; the SQL and its order are unchanged.
- **Connections and threads**, as Android's connection pool behaves in WAL: one primary connection for writes, held by a reentrant lock for the length of a transaction, and used by any read on the thread that holds the transaction (so a query inside `transaction {}` sees its own writes); up to three read connections for other threads, each checked out for one cursor's life (readers see the last committed snapshot while a scan writes). Writes outside a transaction take the primary lock per statement.
- **Session calls**: `query` binds every argument as text; `insert` builds `INSERT [OR IGNORE | OR REPLACE] INTO`, returns `last_insert_rowid()`, and -1 when `Ignore` changed no row (as `insertWithOnConflict`); `execStep` passes over "duplicate column name" and "already exists" exactly as `AndroidSqlSession.execStep` (`AndroidSqlExecutor.kt:76-83`); `RowCursor` is forward-only, `getLong`/`getInt` give 0 on NULL and `getString` null (`SqlExecutor.kt:20-25`).
- **Native library**: sqlite-jdbc unpacks its `.so` to `java.io.tmpdir` by default, which is often a `noexec` tmpfs on handhelds. The shell sets `org.sqlite.lib.path` to `<install>/lib` when item 14 ships the library unpacked there, else `org.sqlite.tmpdir` to `<cache>/native`. A failure to load is a start-up error with the path in it, not a crash later.
- On Linux `files.uri` is the file's absolute path and `files.tree_uri` the picked folder's path (§6). `library.db` never leaves the device (backups carry lists by MD5, `LibraryDb.kt` export), so the column keeps its name with Linux values.

### 6. Picked folders and plain-path storage (seam 1)

A picked folder is a string reference plus a display name. Android's reference is the tree URI string it stores today; Linux's is an absolute, normalised path (`/storage/1234-ABCD/ROMs/n64`). Shared code never parses either; it asks the platform:

```kotlin
interface Storage {
    fun isOwn(ref: String): Boolean                 // Android: content:// tree URI; Linux: starts with '/'
    fun space(ref: String, readOnly: Boolean = false): FileSpace   // TreeSpace / PathSpace (ReadOnlySpace wrapped)
    fun readableNow(ref: String): Boolean           // RomFolders.readableNow
    fun displayName(ref: String): String?
    fun overlaps(a: String, b: String): Boolean     // TreeRules.overlaps / path containment
    fun childPrefix(ref: String): String            // ScanPlanner.childPrefix ("%2F" / "/")
    fun fileRef(ref: String, path: List<String>): String   // library files.uri
    fun place(ref: String?): Place                  // NoSpace.placeOf: name, free bytes, kind
    fun keep(ref: String, write: Boolean); fun release(ref: String)   // grants; no-ops on Linux
    fun gameFile(arg: String): String?              // a launch argument to a readable file reference
}
```

The Android actual wraps today's functions unchanged (`RomFolders.kt:53-93`, `DataFolder.kt:59-76`, `ScanPlan.kt:41`, `NoSpace.kt:55-60`, `FileLaunch.kt:40-49`). The Linux actual, `PathStorage`:

- `space()` gives a `PathSpace`: a wrapper that delegates every call to the shared `DirSpace` (`FileSpace.kt:40-74`, already used by Android for Joey64's own storage) and adds only durability and a mount guard, so listing, renaming and deleting are one copy rather than a Linux rewrite of `DirSpace`. Durability: writes `fsync` the file on close and the directory after a create or rename, so `FileCopy`'s `.joey64-part` and `.joey64-old` swap (`FileCopy.kt:15-16, 58-84`) keeps a whole file through a power cut on exFAT, which has no journal. The mount guard: `PathSpace` records the root's device number (`unix:dev`) when it is made and checks before each write and each listing that the root still exists with that device number. A card pulled out leaves the mount point as an empty directory on the root filesystem; without the guard a save would land there and vanish under the next mount. With it, the write fails like a SAF write to a missing card, and `FileCopy` keeps the old file.
- The picked root is never created by Joey64 (only folders inside it), so a missing card reads as an unreadable folder, which the screens already handle (`RomFolders.readableNow`, `RomFolders.kt:92-93`).
- `readableNow`: exists, is a directory, readable, guard passes. `overlaps`: one canonical path equals or contains the other. `childPrefix`: `"$path/"`. `fileRef`: the absolute path. `place`: the mount's free bytes (`FileStore.getUsableSpace`) and its label from `/dev/disk/by-label` when one points at the device, else the mount point's last segment. `gameFile`: a path, or a `file://` URI turned into one; `content://` is refused.
- exFAT: no Unix permissions, no symbolic links, names compared without case. Nothing in a data folder relies on permissions or links (texture packs' `run/` links live in `files/`, `AppBackup.kt:93-99`); two names that differ only by case are already a problem on Android's SAF and keep today's handling.

### 7. Per-platform values (port design §7.5)

A value that names something on one platform (a folder or a file) is written only by that platform and kept intact by the other. One naming rule for every file:

- **Flat stores** (DataStore, SharedPreferences): Linux uses the same keys as Android (`rom_folders`, `gb_folders`, `data_folder`, `tree`). Each install has its own store, and nothing of Joey64's carries one to the other platform.
- **JSON objects**: Linux puts its values in a `"linux"` object inside the object that holds Android's. Android's keys stay where they are.
- **Reading**: each platform reads only its own; a missing value reads as "not set" on that platform (Linux never tries to use a `content://` URI, Android never a path).
- **Writing**: a writer that replaces a whole object first copies the other platform's values from the file it replaces. `PlatformValues` (`jvmCommonMain`) does this: `split(o): Pair<Own, Other>` and `merge(own, other): JSONObject`, with `Platform.current` deciding which side is which.

Every platform value Joey64 writes today:

| File | Android (unchanged) | Linux | Travels in |
|---|---|---|---|
| `datastore/launcher_settings` | `rom_folders`, `gb_folders`, `data_folder` | the same keys | nothing of Joey64's (`NanoEmuSync.cpp:48-50` leaves it alone too) |
| `shared_prefs/data_folder.xml` | `tree` | `tree` | firmware copiers |
| `video/slang/folder.json`, `video/overlays/folder.json` | `uri`, `name` | `linux: {uri, name}` | backups, settings copy |
| `video/slang/index.json`, `video/overlays/index.json` | `uri` (cache key) | same key, own value | a cache: a mismatch rescans, as today (`Slang.kt:47`) |
| `controls/all.json`, `controls/games/*.json` player | `gbGame`, `gbSave` (`ControlsModel.kt:232-233`) | `linux: {gbGame, gbSave}` | backups, settings copy |
| `launcher.json` in a backup or the settings copy | `gb_folders` | `linux: {gb_folders}` | backups, settings copy |
| `video/texpacks/folders.json` | `uri` | own value, same key | never (`AppBackup.kt:99`) |

Controller bindings (which pad each player uses, and what is kept about pads for that) are not in this table and not under this rule: Kristopher decided on 2026-12-21 that they are platform-local system settings, kept in each platform's own app storage, not in the data folder and not shared between Linux and Android. Separate controller binding work owns which files and keys count as bindings and keeping them off the card; this design adds no per-platform values for them (05 §5).

`launcher.json` is built fresh from the store on each backup (`AppBackup.kt:200-213`), so keeping the other platform's part needs a local home: on restore or bring-in, the other platform's part of `launcher.json` is saved in `shared_prefs/settings_mirror.xml` key `foreign_launcher` (a JSON string, capped at 64 KB), and on write it is put back. `GameBoyFolders.write/read` (`GameBoyFolders.kt:19-27`) keep validating Android's list; a Linux list is validated as absolute paths without `..` segments, under the same 512 cap. The settings copy's removal rule (`SettingsMirror.kt:122-124`) is unchanged: whole files are mirrored, and the per-platform values inside them survive because every writer merges.

Order matters for safety: the Android writers learn to keep `"linux"` objects in this item, before any Linux build writes one, so an Android device that syncs with a Linux device never drops Linux values.

### 8. Credential store (seam 15)

```kotlin
interface CredentialStore { fun seal(plain: ByteArray): String; fun open(sealed: String): ByteArray? }
```

The sealed format is shared: `GcmBox(version: Byte, key: () -> SecretKey)` in `jvmCommonMain` holds `KeystoreBox`'s `seal` and `open` bodies (`SignInStore.kt:78-99`: AES/GCM/NoPadding with the IV the cipher picks, `version | 12-byte IV | ciphertext+tag`, base64 without line breaks through `java.util.Base64`, available since API 26 and `minSdk` is 29, `app/build.gradle.kts:105`), so both platforms seal and open with one copy. Android: `KeystoreBox` keeps only its key (`key()`, `:64-77`: AndroidKeyStore, alias `joey64_signin`, AES-256, GCM) and is `GcmBox(1, ::key)` behind the seam; the text it writes is unchanged. `SignInStore` calls the seam. Linux: `FileCredentialStore` is `GcmBox(2, ::fileKey)`, where `fileKey` is a random 256-bit key in `<root>/no_backup/signin.key`, created with mode 0600 in a 0700 directory (`2 | 12-byte IV | ciphertext+tag`, base64). (Changed from two separate sealing implementations.) The sealed token stays in `signin.preferences_pb` under `token_sealed`, as on Android. Each platform's `open` refuses the other's version byte and answers null, which is today's behaviour for a token from another device: "the user signs in again" (`SignInStore.kt:29-30`). Stated plainly for the parity checklist (item 14): on Linux the protection is file permissions on the device's own storage; there is no hardware key store. The key never goes in a backup or the settings copy (`no_backup/` and the `signin` file are in neither, `AppBackup.kt:67-68, 108-109`), and never on the card (open question 2).

### 9. Build and device info (seam 14)

```kotlin
data class BuildInfo(val play: Boolean, val debug: Boolean, val versionName: String, val versionCode: Int,
    val gitCommit: String, val gitDirty: Boolean, val buildTime: Long, val translations: List<String>,
    val ssDevId: String, val ssDevPassword: String, val platform: String)
```

Android fills it from `BuildConfig` in `AndroidShell.install`; existing `BuildConfig` call sites stay until their files move. The values are derived in one place for both builds: the code that computes them in `app/build.gradle.kts` (`git` and the commit and dirty flag, `:13-17`; `ssScramble`, `:33`; the translations list from `res/values-*/lang.xml`, `:123-134`) moves to `buildSrc/src/main/kotlin/joey64/BuildValues.kt`, which `app/build.gradle.kts` uses for its `buildConfigField`s (`:115-120`, `:134`), with the same values, and a `:linuxApp` Gradle task uses to write `joey64-build.properties` into the jar (changed from a second copy of the derivation in `:linuxApp`). `versionName`/`versionCode` move out of `app/build.gradle.kts:108-109` into `gradle.properties`, read by both builds. `play` is false on Linux; `debug` follows the build type. `DeviceInfo.model()` (for backups' manifest, `AppBackup.kt:113`): `/proc/device-tree/model` (trailing NUL removed), else `/sys/class/dmi/id/sys_vendor` and `product_name`, else `"Linux <machine>"`. This is the one Linux model reader: item 12's `DeviceInfo` seam extends the same actual (maker, SoC, board) rather than reading the device tree a second time.

### 10. Image codec (seam 12)

```kotlin
interface ImageCodec {
    fun bounds(src: ImageSource): IntSize?                         // inJustDecodeBounds
    fun decode(src: ImageSource, sample: Int = 1): ImageBitmap?    // inSampleSize, ARGB_8888
    fun decodeRgba(src: ImageSource, sample: Int = 1): Rgba?       // PictureImages' unpremultiplied pixels
    fun fromRgba(w: Int, h: Int, rgba: ByteArray, offset: Int = 0): ImageBitmap   // captures (FramePicture)
    fun scale(img: ImageBitmap, w: Int, h: Int): ImageBitmap       // createScaledBitmap(filter = true)
    fun encode(img: ImageBitmap, format: Format /* Jpeg(quality), Png */): ByteArray
}
```

`ImageSource` is a `File`, bytes or a stream opener. Android wraps `BitmapFactory`. Linux uses Skia through Skiko (already present under Compose on the JVM): `Codec.makeFromData` for bounds and for scaled decoding (`getScaledDimensions`), so a large photo is never decoded whole on a 1 GB device; `Image.encodeToData(JPEG, 90)` and `PNG` for writing, the qualities Android uses (`BoxArt.kt:91`, `FramePicture.kt:44`). Decoding failures answer null, as `BitmapFactory` does.

### 11. Assets, resources, clipboard, share, URL

- `JvmBundledAssets(root)`: files under `<install>/share/joey64/assets/` with the same relative names as Android assets (`pakdb.tsv`, `boxart/...`, `licenses/...`), opened synchronously; `JOEY64_ASSETS` points at `app/src/main/assets` for runs from a checkout.
- `resPainter`: the generator (`devtools/gen-res.py`) also emits the vector drawables into the JVM Compose resources, and the actual returns `painterResource(ResJvm.drawable(id))`. `resFontFamily`: `Font(ResJvm.font(id), weight, style, variationSettings)` per spec. A test resolves every `Drawables` and `FontRes` id.
- `JvmWords`: the generator also writes each locale's strings as a plain table into the jar; `JvmWords` reads it for the current locale (item 13 chooses it) and applies the float tables as `resString` does (`ResTextJvm.kt:13-29`). A test compares it with `TestWords` for every `Str` id.
- `InAppClipboard`: a process-wide text buffer (port design seam 11), read by the scene's clipboard for paste (item 6).
- `UrlOpener`: `xdg-open` when a desktop session is present (`WAYLAND_DISPLAY` or `DISPLAY`); otherwise the shell's `showAddress(url)` callback, which item 6 draws as a pop-up with the address, so the row still does something on a handheld.
- `ShareService`: saves a copy into the picked data folder's top level under the same file name, then the shell's pop-up names the place; with Joey64's own storage as the data folder there is nowhere a user can reach, so the row is hidden (open question 3, decided).

### 12. Logging

The sink is shared: `NativeLogSink(fallback: LogSink, hostReady: () -> Boolean)` in `jvmCommonMain` is `AndroidLogSink`'s body (`JLog.kt:6-14`): `NativeBridge.log` (the native sink writing the session file; `NativeBridge` is in `jvmCommonMain` from item 2) when the host is ready, the fallback otherwise or on `LinkageError`. Android passes logcat as the fallback and "always ready", so its behaviour is unchanged; Linux passes `JvmLogSink`, a stderr writer in the native sink's `threadtime` layout, and "ready once item 9's `HostLibrary` has loaded the host", so a log line never forces the host library to load before game mode's environment is set. Session naming and pruning are shared too: `LogSessions` (`jvmCommonMain`) takes `KEEP` = 20, the `yyyyMMdd-HHmmss-<pid>` session name, `prune` and the `NativeBridge.openLog` call out of `LogFiles.start` (`LogFiles.kt:40-43`, `:58-64`, `:71-77`), which keeps its header, previous-exit records and logcat capture and calls `LogSessions`. Session files keep Android's place and names: `<root>/files/logs/<yyyyMMdd-HHmmss>-<pid>-app.log`, 20 sessions kept, pruned by the same code (changed from a Linux copy of the naming and pruning). The `-system.log` counterpart of logcat is the process's own stderr: at session start the shell points file descriptor 2 at a pipe whose reader thread writes `-system.log` and the original stderr (so a frontend's launch log still sees it), which catches JVM, libc, Mesa and SDL lines. JLog lines go to `-app.log` only, so nothing is written twice.

### 13. Android changes in this item

All keep Android's files as they are; each is covered by the Android checks below.

1. `PlayerSetup` keeps the `"linux"` object of each player it reads and writes it back (`ControlsModel.kt:211-293` via `PlatformValues`).
2. `SlangStore.setFolder` and `RaOverlayStore.setFolder` merge the existing `folder.json`'s `"linux"` object (`Slang.kt:34-41`, `RaOverlay.kt:37-44`).
3. `AppBackup.write/restore` keep `launcher.json`'s `"linux"` object through `settings_mirror`'s `foreign_launcher` (`AppBackup.kt:200-213, 314, 323-352`).
4. `LibrarySchema.create/upgrade` shared; the helper calls them (`LibraryDbAndroid.kt:27-57`).
5. `KeystoreBox` behind `CredentialStore`, keeping only its key and sealing through the shared `GcmBox` (same sealed text); `damagedPreferencesHandler` moved to `jvmCommonMain`.
6. `versionName`/`versionCode` read from `gradle.properties`; `AndroidShell.install` sets `BuildInfo`; the build values are computed by `buildSrc`'s `BuildValues`, with the same `BuildConfig` fields.
7. `AndroidShell.install` builds Android's parts and calls the shared `Platform.install`.
8. The `launcher_settings` and `signin` delegates replaced by `PlatformStores` (same files, same handler).
9. `AndroidLogSink` becomes the shared `NativeLogSink` with logcat as its fallback; `LogFiles.start` takes the session name, pruning and `openLog` from `LogSessions`.

## Dependencies

- PR 1: the seams, `FileSpace`/`DirSpace`, `LibraryDb` over `SqlExecutor`, the resource generator.
- Item 1: `:linuxApp`, the shell thread, the scene's clipboard hook, `LinuxShell.install`'s place in start-up.
- Item 2: `NativeBridge` in `jvmCommonMain` (its `log` and `openLog`) for the shared sink and `LogSessions`; the shared `NativeSevenZ` that `Platform.install` installs.
- Item 9: `HostLibrary`, which tells the Linux sink when the host is loaded; until item 9 lands, Linux's `hostReady` is true once the shell has loaded the host itself.
- Item 3: the single-process model that §3 relies on, and the flush before re-exec.
- Items 5, 6, 7, 8, 11, 12, 13, 14 consume these seams as listed under Not in scope.
- thimsy-os facts (for device checks only, nothing thimsy-specific in code): `/storage` is ext4 (`docs/linux/DECISIONS.md:1304`), the game library is on the card's exFAT partition (`:76`), and the card mirror copies `shared_prefs` and `files/controls` (`nano/NanoEmuSync.cpp:48-57`).

## Risks

- **A writer missed in §7.** A whole-file writer that does not merge drops the other platform's values. Mitigation: `PlatformValuesScanTest` fails when a shared file writes a JSON key listed in the table without going through `PlatformValues`; the round-trip tests below cover each row.
- **Android code moved into the shared core.** The install sequence, the DataStore opening, the sealing and the log naming now run from shared code on Android too. Mitigation: each move keeps Android's files and texts identical (the `GcmBox` fixture test, `PlatformInstallTest`, the golden DataStore test), a test fails if a `preferencesDataStore` delegate remains in `:app` (two instances on one file break writes), and Android checks A1, A6, A9 and A10 cover them on hardware.
- **XML edge cases.** Android's writer emits rare forms (surrogate pairs, `&#10;` in strings). Mitigation: fixtures captured from a device (Android check A8) in the golden test.
- **sqlite-jdbc native load** on a `noexec` mount or an unusual glibc. Mitigation: §5's paths, the start-up error, the probe in item 14.
- **WAL on unusual filesystems.** WAL needs shared memory on the database's filesystem; if a firmware puts the root on exFAT or FUSE, it may fail. Mitigation: on `SQLITE_IOERR_SHMMAP` the executor reopens in `journal_mode=DELETE` and logs it (readers then wait for writers, slower scans, same data).
- **Device-number guard false alarms** on filesystems that report a different device number per subvolume (btrfs). Mitigation: the guard compares the root only, recorded when the space is made, not per file.
- **Plaintext-equivalent credential.** Anyone with root on the device can read the key and the token. Stated in the parity checklist, as the port design asks (§10, "plaintext RA credential file").

## Testing

### Host

All under `shared/src/jvmTest/kotlin/com/joeysretro/joey64/platform/` unless named; run with `./gradlew :shared:jvmTest`.

- `SharedPrefsXmlTest`: parses Android-format fixtures of every type (A8's captures and hand-written ones with escapes, sets, `<null>`, empty map); writes and re-reads; rejects truncated and oversized files.
- `JvmKeyValueStoreTest`: the interface contract (`KeyValueStore.kt:3-12`) case by case: batches, `clear()` before puts, null removes, type mismatch throws, `commit()` false on a read-only directory, `apply()` visible at once and on disk after `flush()`; a `.bak` left by a cut write is restored; a damaged file reads empty and is kept as `.damaged`.
- `PlatformStoresTest`: `launcher_settings` reads `DataStoreGoldenTest`'s 1.0.0 fixture and keeps unknown keys; a damaged file reads empty through the shared handler.
- `JdbcSqlExecutorTest`: create gives `user_version` 10 and the same `sqlite_master` as the schema lists; upgrades from v1 to v9 fixtures; a newer version is kept; foreign keys cascade (`ON DELETE SET NULL`); WAL on; `Conflict` semantics and the -1 on ignore; NULL getters; a reader thread sees the committed snapshot while another thread holds a write transaction; a query inside a transaction sees its writes; `execStep` passes over duplicates.
- `LibraryDbJvmTest`: `LibraryDb`'s existing behaviour tests run over `JdbcSqlExecutor` (record play, export and import lists, scan plan writes).
- `PathStorageTest`: the `FileSpace` contract shared with `DirSpace` (`TreeWalkTest`'s cases); the root is never created; the device-number guard (a fake `dev` source) refuses writes and listings; `overlaps`, `childPrefix`, `fileRef`, `gameFile` (`file://` and paths; `content://` refused).
- `PlatformValuesTest` and `PlatformRoundTripTest`: every row of §7's table, Android file to Linux edit to Android edit and back, both platforms' values intact; `launcher.json` through a backup and through the settings copy both ways with `foreign_launcher`; a Linux `gb_folders` list rejects relative and `..` paths.
- `PlatformValuesScanTest`: no shared writer of a listed key bypasses `PlatformValues`.
- `JvmAppDirsTest`: resolution order (`--home`, `JOEY64_HOME`, XDG, `HOME`), cache placement, unwritable root reported.
- `FileCredentialStoreTest`: key file mode 0600 and directory 0700, seal and open round trip, version 1 (Android) sealed text answers null, a damaged key file is replaced and old tokens answer null.
- `GcmBoxTest` (`jvmCommonMain` test, a software key): the sealed text has the `version | IV | body` layout `KeystoreBox` writes today (a fixture sealed by the pre-change Android code opens with the same key), a wrong version byte or a cut text answers null.
- `LogSessionsTest`: names `yyyyMMdd-HHmmss-<pid>`; with 25 sessions, `prune` keeps the newest 19 plus the one starting; `-app.log` and `-system.log` of one session go together.
- `PlatformInstallTest`: `Platform.install` with fake parts sets every global the Android install set before this item (sink, resource tables, input names, ScreenScraper values, 7z reader).
- `SkiaImageCodecTest`: bounds without full decode; sample 2 and 4 sizes; JPEG 90 and PNG round trips; `fromRgba` byte order matches `FramePicture`'s capture layout; a corrupt file answers null.
- `BuildInfoTest` (`:linuxApp`): the properties file has every field, `translations` equals the `lang.xml` list.
- `JvmResourcesTest`: every `Drawables` and `FontRes` id resolves; `JvmWords` equals `TestWords` for every `Str` and `Plurals` id in English.
- `JvmLogSinkTest`: through `NativeLogSink`, stderr before the host is ready and native after; no host load is triggered by a log line.
- `devtools/exfat-check.sh` (needs `mkfs.exfat` and a loop mount, so it runs with sudo on the dev machine, as the port design's §9 "exFAT-image" test): a data folder on an exFAT image survives a write cut by `kill -9` mid-copy (old or new file whole) and an unmount mid-run (writes refused, no files on the mount point).

### Device

On the RG ARC-D and ARC-S with thimsy-os:

1. First start with no root: `<root>` is made with `files/`, `shared_prefs/`, `databases/`, `no_backup/`; the root's mode is 0700.
2. Pick a data folder on the card's exFAT partition (item 6's browser): saves, states and screenshots land there in the Android layout, with `.nomedia` in the hidden kinds.
3. Pull the card while the launcher is open, then start nothing: no file appears on the root filesystem under the mount point; the folder shows as unavailable; reinsert and it is back.
4. Power off by holding power during a settings change and during a save copy: on the next start every settings file and the save are whole (old or new).
5. A card whose data folder was used by an Android Joey64: its settings copy is brought in; Video, Controls and the library lists match; then back in the Android device, Android's shader folder, Transfer Pak picks and Game Boy folders are intact.
6. A backup made on Android restored on Linux, and one made on Linux restored on Android.
7. Sign in to RetroAchievements, restart: still signed in; `signin.key` is 0600.
8. A 500-game library scan and browse: `library.db` in WAL mode; a scan does not stall the grid.
9. With `/tmp` mounted `noexec`: the library still opens (native library from `<install>/lib` or `<cache>/native`).
10. ARC-S: setting a 12-megapixel photo as a game's cover does not exceed 64 MB extra heap (sampled decode).

### Android device checks

On named hardware (the Thor and the Odin 2 Portal used for PR 1), upgrading from the PR 1 build:

- A1. Settings, controls, the library, favourites and play time are unchanged after the upgrade.
- A2. Pick a shader folder and an overlays folder; both work; a `folder.json` with a hand-added `"linux"` object keeps it after the pick.
- A3. Transfer Pak game and save picks work; `all.json` keeps a hand-added player `"linux"` object after a change in Controls.
- A4. Back up and restore Everything; the restored `launcher.json` part keeps a `"linux"` object.
- A5. Settings copy: a data folder holding a copy with `"linux"` objects; after a settings change and a push the objects are still there.
- A6. RetroAchievements stays signed in across the upgrade.
- A7. A device with a v9 `library.db` (installed from 0.2.16 or earlier) upgrades to v10 with play time kept.
- A8. Capture `shared_prefs/*.xml` from a used install (with `adb run-as` on a debug build) as fixtures for `SharedPrefsXmlTest`.
- A9. Session logs: after the upgrade a new session's `-app.log` and `-system.log` appear in `files/logs/` with the same names and layout, 20 sessions kept; logcat still shows Joey64's lines.
- A10. Settings and the sign-in written before the upgrade read back after it through `PlatformStores` (launcher settings, folders, RetroAchievements account).

## Acceptance criteria

- [ ] `Storage`, `AppDirs`, `CredentialStore`, `BuildInfo`, `ImageCodec` and `PlatformValues` exist in `jvmCommonMain` with Android and JVM actuals.
- [ ] Linux writes `shared_prefs/*.xml` that Android's SharedPreferences reads, and reads Android's (golden test with device fixtures).
- [ ] `launcher_settings` and `signin` are DataStore files at `files/datastore/*.preferences_pb` on Linux.
- [ ] `library.db` on Linux has schema v10, WAL, foreign keys; create and upgrade steps are shared code used by both platforms.
- [ ] No Linux code stores or reads a `content://` value, and no Android code reads a `"linux"` object other than to keep it.
- [ ] Every row of §7's table has a passing round-trip test.
- [ ] The sign-in key is 0600 in `no_backup/`, never in a backup, the settings copy or the data folder.
- [ ] `resPainter`, `resFontFamily` and `Words` have real JVM actuals; no stub remains in `ResTextJvm.kt`.
- [ ] One copy each, in `jvmCommonMain`, used by both platforms: the install sequence (`Platform.install`), the DataStore factory (`PlatformStores`), the sealed format (`GcmBox`), the log sink (`NativeLogSink`) and session naming and pruning (`LogSessions`); `PathSpace` delegates to `DirSpace`; build values come from `buildSrc` for both builds.
- [ ] Host tests pass; device checks 1-10 pass on both ARC models; CI passes; Android checks A1-A7, A9 and A10 are recorded when run (plan open question 5: CI is the merge bar); A8's fixtures are committed.

## Success criteria

- A card moved between an Android and a Linux handheld keeps saves, states, screenshots, settings and backups usable on both, and each platform's folder choices survive the other's use.
- Nothing Linux writes needs a converter for Android to read, and nothing is lost when Android writes after Linux.
- A pulled card or a power cut costs at most the change being made, never an older file.

## Open questions

1. **One app root or split XDG directories.** Decided by Kristopher on 2026-12-21: (a), one root (`$XDG_DATA_HOME/joey64`, overridable) holding `files/`, `shared_prefs/`, `databases/`, `no_backup/`, as Android's one private directory, because the settings copy, backups and firmware copiers address files by Android's relative paths. The option not taken was (b), settings in `~/.config/joey64` and data in `~/.local/share/joey64`, as the port design's §7.5 wording suggests.
2. **Where the RetroAchievements key lives.** Decided by Kristopher on 2026-12-21: (a), `no_backup/signin.key` in the app root, mode 0600, never on the card, as Android keeps the sign-in in private storage only, because the card is exFAT (no 0600) and travels between devices. The option not taken was (b), in the data folder, as the port design's §4.4 item 15 wrote.
3. **Share rows on Linux (Share logs and the other share actions).** Decided by Kristopher on 2026-12-21: (b), the share rows save a copy (Share logs writes its zip) into the picked data folder's top level and say where, and are hidden when the data folder is Joey64's own storage, the nearest to Android's "the file leaves the app", because testers send logs this way and the card is where a handheld user can reach a file. The option not taken was (a), hiding the rows because no share target exists.
