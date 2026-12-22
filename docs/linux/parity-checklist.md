# Linux parity checklist

One row per parity-map row in `docs/linux/design/00-plan.md`. Status is
`same`, `Linux way: <reason>` or `decided exception: <decision>`.
Evidence is a host test, a device check with device/date, or a decision;
a row whose evidence says "not done" or "owed" is not finished, however
its status reads. `play_test.py` and `thimsy_test.py` are the end-to-end
tests in `linuxApp/src/test/e2e`: the real core and a homebrew game on an
aarch64 runner, the second on the installed tarball. "wired, not played"
means the shared code runs in game mode but no test plays a game with it. No row below claims a device check that has not run:
RG ARC-S / RG ARC-D checks are owed for every row.

| Feature | Owning item | Status | Evidence | Devices |
|---|---|---|---|---|
| Library grid, letter rail, search, filters, sort, favourites, collections, version folding, hidden games | 7 | same | host tests item 7; play_test.py starts a game from the grid and returns to it; device check owed | none yet (ARC-S/ARC-D owed) |
| Per-game pages: game settings, saves, screenshots, cheats, achievements; game options popup | 7, 8 | same | host tests item 7, 8; device check owed | none yet (ARC-S/ARC-D owed) |
| First run, data folder, RetroArch and M64Plus FZ import, Transfer Pak write-back | 7 | same | host tests item 7; device check owed | none yet (ARC-S/ARC-D owed) |
| BIOS and 64DD IPL by MD5 | 7 | same | host tests item 7; disks wired, not played; device check owed | none yet (ARC-S/ARC-D owed) |
| Box art: ScreenScraper, Joey64 covers, own image, mirror | 7 (screens), 12 (network) | same | host tests item 7 (screens), 12 (network); device check owed | none yet (ARC-S/ARC-D owed) |
| Settings tabs: Appearance, Video, Emulation, Audio, On-screen, Saves, Library, RetroAchievements, About; settings search; reset | 8 | same | host tests item 8; device check owed | none yet (ARC-S/ARC-D owed) |
| Controls: players 1-4, hotkeys, connecting, profiles, auto map, stick feel, tap to hold, turbo, macros, paks | 8 (screens), 5 (input) | same | host tests item 8 (screens), 5 (input); play_test.py: a new controller's card, its player, its loss; device check owed | none yet (ARC-S/ARC-D owed) |
| Touch controls and editor | 10 (in game), 8 (settings page), 5 (touch input) | same | host tests item 10 (in game), 8 (settings page), 5 (touch input); device check owed | none yet (ARC-S/ARC-D owed) |
| Text entry (search, sign-in, cheat codes, names, room codes) | 6 | same | host tests item 6; device check owed | none yet (ARC-S/ARC-D owed) |
| Folder and file picking | 6 (browser), 4 (seam) | same | host tests item 6 (browser), 4 (seam); device check owed | none yet (ARC-S/ARC-D owed) |
| parallel-RDP (Vulkan), GLideN64 (GLES) | 3, 11 | same | host tests item 3, 11; play_test.py plays with both, parallel-RDP on lavapipe, and with GLideN64 after Vulkan failed; PanVK not done, needs the image's launcher to ask for it (building.md, Vulkan); device check owed | none yet (ARC-S/ARC-D owed) |
| GPU drivers, driver trial, speed check | 11 (hidden on Linux, D6) | decided exception: D6 hidden on Linux | decision D6 in docs/linux/design/00-plan.md; device check owed | none yet (ARC-S/ARC-D owed) |
| Texture packs and background conversion | 11 | same | host tests item 11; wired, not played; device check owed | none yet (ARC-S/ARC-D owed) |
| Shaders, `.slangp`, sides, overlays, look, colour, sharpening, crop, trim | 11 | same | host tests item 11; device check owed | none yet (ARC-S/ARC-D owed) |
| Pause menu and every sub-page | 10 | same | host tests item 10, GameMenuTest; play_test.py opens it over the game, saves a state from it and reads the screen; device check owed | none yet (ARC-S/ARC-D owed) |
| In-game pop-ups, challenge badges, stats overlay, net chip, held picture | 10 | same | host tests item 10, GameMenuTest; play_test.py sees a pop-up over the running game; device check owed | none yet (ARC-S/ARC-D owed) |
| Hotkeys and their dispatch, fast-forward, slow motion, rewind, frame advance | 9 | same | host tests item 9; play_test.py and thimsy_test.py use the menu, state, pop-up and quit hotkeys; device check owed | none yet (ARC-S/ARC-D owed) |
| States, quit save, recovery, Continue on Play, undo | 9 | same | host tests item 9; play_test.py: each of them but undo; device check owed | none yet (ARC-S/ARC-D owed) |
| Restart flows (settings, Hardcore, trial), one game per process | 3, 9 | same | host tests item 3, 9, GameMenuTest, LibraryStartsTest; device check owed | none yet (ARC-S/ARC-D owed) |
| Cheats in game, GameShark button | 9, 10 | same | host tests item 9, 10; wired, not played; device check owed | none yet (ARC-S/ARC-D owed) |
| RetroAchievements, hardcore, offline unlocks, leaderboards, unlock sounds | 12, 9 | same | host tests item 12, 9; wired, not played; device check owed | none yet (ARC-S/ARC-D owed) |
| Netplay rooms, LAN discovery, UPnP and NAT-PMP, rollback | 12, 2 (native) | same | host tests item 12, 2 (native); wired, not played; device check owed | none yet (ARC-S/ARC-D owed) |
| Emulation and audio settings | 8, 13 | same | host tests item 8, 13; device check owed | none yet (ARC-S/ARC-D owed) |
| VRU voice | 13 | same | host tests item 13; wired, not played; device check owed | none yet (ARC-S/ARC-D owed) |
| Recovery, save backups, full backup and restore, data folder moves | 7, 4 | same | host tests item 7, 4; device check owed | none yet (ARC-S/ARC-D owed) |
| Updater (notify-only, D6) | 12 | Linux way: notify-only, no self-install (D6) | host tests item 12; device check owed | none yet (ARC-S/ARC-D owed) |
| Opt-in reports, share logs, state requests | 12 | same | host tests item 12; device check owed | none yet (ARC-S/ARC-D owed) |
| About, licences, credits, device info | 8, 14 | same | host tests items 8/14, LinuxLicences list; device check owed | none yet (ARC-S/ARC-D owed) |
| Language, theme, docked/TV layout | 13 | same | host tests item 13; device check owed | none yet (ARC-S/ARC-D owed) |
| Frontend launches (`joey64 <rom>`) | 14 | same | host test CliTest + joey64_run_test.sh; the shipped tarball plays a homebrew game on an aarch64 runner (play_test.py, thimsy_test.py); device check owed | none yet (ARC-S/ARC-D owed) |
| Battery, brightness, volume, suspend, lid, Wi-Fi state, thermal stats | 13 | same | host tests item 13; device check owed | none yet (ARC-S/ARC-D owed) |
| Packaging, capability probe, tiers | 14 | same | host test ProbeTest, CliTest, check-linux-deps test, supervisor test; tarball check; device check owed | none yet (ARC-S/ARC-D owed) |
| thimsy-os package and Nano integration | 15 | Linux way: thimsy-os#143 is the packaging source; docs/linux/thimsy-os/ says what it relies on here | devtools/test_thimsy_os_kit.py + ThimsyOsKitTest pass; no device checks | none yet (ARC-S/ARC-D owed) |
