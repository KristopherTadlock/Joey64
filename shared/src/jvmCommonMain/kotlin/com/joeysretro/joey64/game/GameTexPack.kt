package com.joeysretro.joey64.game

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.StrId
import com.joeysretro.joey64.launcher.host.JoeyPlatform
import com.joeysretro.joey64.launcher.ingame.InGamePopup
import com.joeysretro.joey64.launcher.storage.DataFolders
import com.joeysretro.joey64.launcher.storage.DataKind
import com.joeysretro.joey64.video.TexConvStatus
import com.joeysretro.joey64.video.TexPack
import com.joeysretro.joey64.video.TexPackStore
import com.joeysretro.joey64.video.TexPacks
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * The texture pack of a play on a platform whose files are paths: the
 * game's pack by Settings › Video's choice, made ready for the core, and
 * the pop-up that names it or says why the game has its own textures
 * (MainActivity.setUpTexPack; there a pack is read through its grant).
 */
internal class GameTexPack private constructor(
    /** N64_RDP_TEXPACK; null: the game plays with its own textures. */
    val dir: File?,
    /** The core's warm-up list for this game and pack. */
    val warm: File?,
    val pop: InGamePopup,
    /** Where a picture of the game with the pack goes, when it has none yet. */
    val picture: File?,
) {
    companion object {
        private const val TAG = "TexPacks"

        /** [name]: the ROM header's, as packs are filed. Null: no pack for the game. */
        fun setUp(platform: JoeyPlatform, name: String, choice: String): GameTexPack? {
            val words = platform.words
            fun word(id: StrId, vararg args: Any) = words.get(id, *args)
            fun own(title: String, line: String) =
                GameTexPack(null, null, InGamePopup("texpack", InGamePopup.Kind.TexPackNote, title, word(Str.ingame_texpack_own_textures), line), null)

            val store = TexPackStore(platform)
            store.finishConversions()
            try { store.adoptKept() } catch (e: Exception) { JLog.w(TAG, "texture packs: reading the data folder's textures/: $e") }
            val index = store.index() ?: return null
            // A picked pack that's gone falls back to Auto; with no other pack for the game, that is said.
            val gone = choice.startsWith(TexPacks.PICK) && index.none { it.id == choice.removePrefix(TexPacks.PICK) }
            if (gone) JLog.w(TAG, "texture packs: the pack picked for $name isn't in your packs any more, using Auto's")
            val pick = TexPacks.pick(index, name, choice, store::playable)
                ?: return if (gone) own(word(Str.ingame_texpack_not_found), word(Str.ingame_texpack_removed)) else null

            return when (val ready = prepare(platform, store, pick, name)) {
                is TexPackStore.Ready -> {
                    val building = pick.png && !store.isConverted(pick)
                    JLog.i(TAG, "texture packs: ${pick.shown} (${pick.file}) for $name" + if (building) ", converting it this play" else "")
                    GameTexPack(ready.dir, TexPacks.warmFile(platform.dirs.files, pick, name),
                        InGamePopup("texpack", InGamePopup.Kind.TexPack, word(Str.ingame_texpack_label), pick.shown,
                            word(if (building) Str.ingame_texpack_getting_ready else Str.ingame_texpack_hd_as_you_play), stayMs = 4_000),
                        store.shot(pick, "pack").takeIf { !building && !it.isFile })
                }
                is TexPackStore.NotReady -> {
                    JLog.w(TAG, "texture packs: ${pick.shown}: ${ready.why}, playing without it")
                    when (ready.why) {
                        TexPackStore.Why.NotCopied -> {
                            // It goes on outside play: how far it is, or why it waits.
                            val st = TexConvStatus.read(store)
                            val room = st?.room?.get(pick.id)
                            val why = st?.failed?.get(pick.id)
                            val cur = st?.cur?.takeIf { st.fresh && it.id == pick.id }
                            val doing = word(if (pick.copies) Str.ingame_texpack_doing_copying else if (pick.takenOut) Str.ingame_texpack_doing_taking_out
                                else Str.ingame_texpack_doing_converting)
                            when {
                                room != null -> own(word(Str.ingame_texpack_waits_room),
                                    word(Str.ingame_texpack_needs_free, TexPacks.sizeLabel(room.first), TexPacks.sizeLabel(room.second)))
                                why != null && why.cant -> own(word(Str.ingame_texpack_cant_use), why.short(words))
                                why != null -> own(word(Str.ingame_texpack_cant_convert), why.text(words))
                                cur != null -> own(word(Str.ingame_texpack_not_ready), word(Str.ingame_texpack_doing_percent, doing, cur.percent))
                                else -> own(word(Str.ingame_texpack_not_ready), word(Str.ingame_texpack_doing_after, doing))
                            }
                        }
                        TexPackStore.Why.NotAPack -> own(word(Str.ingame_texpack_cant_read), word(Str.ingame_texpack_not_whole, pick.file))
                        TexPackStore.Why.Unreachable -> own(word(Str.ingame_texpack_folder_unreachable), word(Str.ingame_texpack_pick_again))
                    }
                }
            }
        }

        /**
         * [p] where the core finds it, named after [name]: `<name>_HIRESTEXTURES.hts`, or the folder it was converted
         * in. A .hts the core can't load whole is never handed over: it would write an empty cache over it.
         */
        internal fun prepare(platform: JoeyPlatform, store: TexPackStore, p: TexPack, name: String): TexPackStore.Prep {
            p.kept?.let { return linked(store, p, name, File(File(DataFolders.current(platform).treeUri ?: platform.dirs.files.path, DataKind.Textures.dir), it)) }
            // A .hts still being copied in is read where it is meanwhile.
            if (!p.converts || p.copies && !store.isConverted(p)) return linked(store, p, name, File(p.id))
            val made = store.converted(p)
            if (made != null && !p.png && TexPacks.htsWhole(made) && !TexPacks.htsLoads(made)) {
                JLog.w(TAG, "texture packs: ${made.name} of ${p.shown} doesn't load whole, made again")
                store.convDir(p).deleteRecursively()
                return TexPackStore.NotReady(TexPackStore.Why.NotCopied)
            }
            if (!store.playable(p)) return TexPackStore.NotReady(TexPackStore.Why.NotCopied)
            store.nameFor(p, name)
            return TexPackStore.Ready(store.convDir(p), p)
        }

        private fun linked(store: TexPackStore, p: TexPack, name: String, pack: File): TexPackStore.Prep {
            val run = File(store.dir, "run")
            run.deleteRecursively(); run.mkdirs()
            val why = try {
                if (!TexPacks.htsLoadable(pack)) TexPackStore.Why.NotAPack
                else { Files.createSymbolicLink(File(run, name + TexPacks.SUFFIX).toPath(), pack.absoluteFile.toPath()); null }
            } catch (e: IOException) { JLog.w(TAG, "texture packs: can't read $pack: $e"); TexPackStore.Why.Unreachable }
            if (why == null) return TexPackStore.Ready(run, p)
            run.deleteRecursively()
            return TexPackStore.NotReady(if (p.copies && p.kept == null) TexPackStore.Why.NotCopied else why)
        }
    }
}
