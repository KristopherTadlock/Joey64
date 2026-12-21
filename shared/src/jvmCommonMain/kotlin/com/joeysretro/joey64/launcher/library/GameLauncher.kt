package com.joeysretro.joey64.launcher.library

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.ZipNames
import com.joeysretro.joey64.launcher.host.JoeyPlatform
import com.joeysretro.joey64.launcher.data.GameFile
import com.joeysretro.joey64.launcher.data.LibraryDb
import com.joeysretro.joey64.launcher.data.LibraryGame
import com.joeysretro.joey64.launcher.storage.FileCopy.readNBytesCompat
import java.io.File
import java.io.IOException

/**
 * Starts a game from the library (plan, Phase 1: Launch). The game screen ([MainActivity]) takes a
 * ROM the way a frontend hands one over, as a VIEW intent, so the library and ES-DE-style
 * frontends start games the same way. A `.z64`/`.v64`/`.n64` goes as its document in the picked
 * folder. A `.zip` or `.7z` is unpacked to the cache first (the core reads no archives), named after the
 * zip as RetroArch does, so its save gets the same name; the last [KEEP] unpacked games stay, so
 * playing one again starts at once.
 */
class GameLauncher(private val platform: JoeyPlatform, private val db: LibraryDb) {

    /**
     * The start for [game], or null when none of its files could be opened. Runs off the
     * main thread (unpacking reads the whole zip); the screen starts it through the platform.
     */
    fun startFor(game: LibraryGame, loadState: String? = null): GameStart? {
        val files = readableFiles(game)
        for (f in files) {
            val rom = try {
                kindOf(f).let { k -> if (k != ArchiveReader.Kind.PLAIN) unpacked(game, f, k)?.let { Rom.Unpacked(it) } else Rom.Picked(f.uri) }
            } catch (e: IOException) {
                JLog.w(TAG, "can't open ${f.name}" + "\n" + e.stackTraceToString()); null
            } catch (e: SecurityException) {
                JLog.w(TAG, "can't open ${f.name}" + "\n" + e.stackTraceToString()); null
            } ?: continue
            val disk = isDisk(f, rom)
            var ddCart: String? = null
            var needsCart: String? = null
            if (disk) {
                cartCode(game)?.let { code ->
                    val cart = cartFor(game, code)
                    if (cart != null) ddCart = cart else needsCart = code
                }
            }
            JLog.i(TAG, "playing ${game.title} from ${f.name}" + (loadState?.let { ", loading the $it state" } ?: ""))
            return GameStart(
                rom = rom, loadState = loadState, isDisk = disk, ddCart = ddCart, needsCart = needsCart,
                sourceRef = f.uri, sourceName = f.name, title = game.title, md5 = game.md5,
                gameCode = game.headerId,
                // A game we'd ask players for a state of keeps the host's ring of recent states (state requests).
                stateRing = platform.ports.stateRequests.ringFor(game.md5),
            )
        }
        return null
    }

    /** [f] (or the file unpacked from it) is a 64DD disk. */
    private fun isDisk(f: GameFile, rom: Rom) =
        RomReader.isDiskName(f.name) || RomReader.isDiskName(
            when (rom) { is Rom.Picked -> rom.ref.substringAfterLast('/'); is Rom.Unpacked -> rom.file.name })

    /**
     * The cartridge [disk] plays with, [code] from [cartCode]: the newest-played game in the library with that header
     * game code, as a stored reference (an unpacked file's path when it's in an archive). Null: it isn't in the library
     * (the start then carries needsCart and the library asks for it, 2026-11-07).
     */
    private fun cartFor(disk: LibraryGame, code: String): String? {
        for (cart in db.gamesWithCode(code)) {
            for (f in readableFiles(cart)) {
                val ref = try {
                    kindOf(f).let { k -> if (k != ArchiveReader.Kind.PLAIN) unpacked(cart, f, k)?.path else f.uri }
                } catch (e: Exception) { JLog.w(TAG, "can't open ${f.name}: $e"); null } ?: continue
                JLog.i(TAG, "64DD: ${disk.title} plays with ${cart.title}")
                return ref
            }
        }
        JLog.w(TAG, "64DD: ${disk.title} needs the $code cartridge, which isn't in the library")
        return null
    }

    /** Zip, 7z or plain, by name or, failing that, by the first bytes (a zip renamed .z64, report 278, 2026-11-30). */
    private fun kindOf(f: GameFile) = ArchiveReader.kindOf(f.name) { platform.storage.openRead(f.uri) }

    private fun readableFiles(game: LibraryGame) =
        db.filesOf(game.id).filter { platform.storage.stillReadable(it.treeUri) }

    /**
     * The name [game]'s save and states go by when [startFor] starts it: the file it would start,
     * without extension (a zip's own name, as RetroArch names them). Null when none can be opened.
     */
    fun saveNameFor(game: LibraryGame): String? =
        readableFiles(game).firstOrNull()?.let { com.joeysretro.joey64.states.GameStates.saveNameOf(it.name) }

    /** The ROM inside [f] (a zip or 7z), unpacked to `cache/launch/<md5>/` under the archive's name: reused only for the same ROM under the same name. */
    private fun unpacked(game: LibraryGame, f: GameFile, kind: ArchiveReader.Kind): File? {
        val root = File(platform.dirs.cache, LAUNCH_DIR)
        val dir = File(root, game.md5)
        // Reused only under this archive's name: the same ROM in two archives named apart has two saves.
        val title = ScanPlanner.titleOf(f.name)
        dir.listFiles()?.firstOrNull { it.isFile && !it.name.endsWith(PART) && it.nameWithoutExtension == title }?.let { done ->
            dir.setLastModified(System.currentTimeMillis())
            return done
        }
        // The first entry that starts like an N64 ROM, as the scan's ArchiveReader picks it.
        val done = if (kind == ArchiveReader.Kind.SEVEN_Z) {
            platform.storage.withChannel(f.uri) { ch ->
                ArchiveReader.firstIn7z(ch) { name, input -> unpackEntry(name, input, dir, f) }
            }
        } else {
            val input = platform.storage.openRead(f.uri) ?: return null
            var out: File? = null
            try {
                input.buffered(256 * 1024).use { source ->
                    ZipNames.romZip(source).use { zip ->
                        while (out == null) {
                            val e = ZipNames.nextEntry(zip) ?: break
                            if (e.isDirectory || ArchiveReader.skip(e.name)) continue
                            ArchiveReader.checkStored(e)
                            out = unpackEntry(e.name, zip, dir, f)
                        }
                    }
                }
            } catch (e: java.util.zip.ZipException) {
                // Deflate64 and the like (the scan reads them the same way, LibraryScanner.zipOrCompat): open it again
                JLog.w(TAG, "${f.name}: java.util.zip can't read it ($e), unpacking with Commons Compress")
                dir.listFiles()?.filter { it.name.endsWith(PART) }?.forEach { it.delete() }   // a cut-off unpack
                // Through the file's descriptor when it has one: nothing held in memory (0.2.13 audit S1)
                out = ArchiveReader.firstInZipCompat({ platform.storage.openChannel(f.uri) }, { platform.storage.openRead(f.uri) }) { name, input ->
                    unpackEntry(name, input, dir, f)
                }
            }
            out
        } ?: return null
        trim(root)
        return done
    }

    /**
     * Writes [input] to [dir] when it starts like an N64 ROM, named after the archive [f] (so its save
     * is named as RetroArch names it) with the entry's extension. Null when it isn't a ROM.
     */
    private fun unpackEntry(entry: String, input: java.io.InputStream, dir: File, f: GameFile): File? {
        val head = ByteArray(4)
        val n = input.readNBytesCompat(head)
        // A 64DD disk by its name (disks have no common first word); a ROM by its first word.
        if (!RomReader.isDiskName(entry.substringAfterLast('/')) && (n < 4 || RomByteOrder.of(head) == null)) return null
        dir.mkdirs()
        val ext = entry.substringAfterLast('.', "z64").lowercase()
        val target = File(dir, ScanPlanner.titleOf(f.name) + "." + ext)
        val part = File(dir, target.name + PART)
        part.outputStream().use { o -> o.write(head, 0, n.coerceAtLeast(0)); input.copyTo(o, 256 * 1024) }
        if (!part.renameTo(target)) { part.delete(); throw IOException("can't unpack ${f.name}") }
        return target
    }

    /** Keeps the [KEEP] most recently played unpacked games. */
    private fun trim(root: File) {
        val dirs = root.listFiles()?.filter { it.isDirectory }?.sortedByDescending { it.lastModified() } ?: return
        for (old in dirs.drop(KEEP)) old.deleteRecursively()
    }

    companion object {
        const val LAUNCH_DIR = "launch"
        const val KEEP = 3
        /** On the intent: the game is a 64DD disk (the library checks for the BIOS before starting it). */
        const val EXTRA_IS_DISK = GameStart.EXTRA_IS_DISK
        /** On the intent: the disk plays with the cartridge of this header game code, which isn't in the library (not started then). */
        const val EXTRA_NEEDS_CART = GameStart.EXTRA_NEEDS_CART
        /**
         * 64DD disks that play with a cartridge in (the cartridge boots and reads the disk), by the disk's MD5: the
         * cartridge's header game code. F-Zero X - Expansion Kit (Japan): F-Zero X (Japan); Dezaemon DD (Japan)
         * (Proto): Dezaemon 3D (Japan).
         */
        val DD_CARTS = mapOf(
            "cb2fb00c3921245ae04bb38ba01abe92" to "CFZJ",
            "40aa8ec52c5e025d6c6ad94cebc2218f" to "CDZJ",
        )
        /** The same by title, for other dumps of those disks. */
        val DD_CART_TITLES = mapOf("F-Zero X - Expansion Kit" to "CFZJ", "Dezaemon DD" to "CDZJ")
        /** The cartridge a disk needs, by header game code, and the disk, as the missing-cartridge popup names them. */
        val CART_NAMES = mapOf("CFZJ" to "F-Zero X (Japan)", "CDZJ" to "Dezaemon 3D (Japan)")
        val DISK_NAMES = mapOf("CFZJ" to "F-Zero X Expansion Kit", "CDZJ" to "Dezaemon DD")

        /** The header game code of the cartridge [disk] plays with ([DD_CARTS], else by title), or null when it needs none. */
        fun cartCode(disk: LibraryGame): String? =
            DD_CARTS[disk.md5] ?: DD_CART_TITLES.entries.firstOrNull { disk.title.startsWith(it.key) }?.value
        private const val PART = ".part"
        private const val TAG = "Joey64Launch"
    }
}
