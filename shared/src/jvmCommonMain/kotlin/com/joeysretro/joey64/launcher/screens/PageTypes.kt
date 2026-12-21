package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.launcher.data.LibraryGame

/** The game whose Cheats page is open (LibraryModel.cheatsFor). */
data class CheatsGame(val title: String, val saveName: String, val keys: List<String>)

/** The game whose Saves/Screenshots page is open (LibraryModel.savesFor). */
data class SavesGame(val game: LibraryGame, val saveName: String)

/** The game whose Achievements page is open (LibraryModel.achievementsFor). */
data class AchievementsGame(val gameId: Long, val title: String)

/** "Play from this state?": Casual loads the slot for this play, Fresh starts from power-on in Hardcore. */
enum class HardcoreStart { Casual, Fresh }
