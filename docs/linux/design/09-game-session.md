# Game session: MainActivity's game logic as a shared controller

> Design only. Item 9 of 15 in the Linux port stack (docs/linux/design/00-plan.md). No code in this PR.

## Problem

On Android everything a running game does is one class: `app/src/main/java/com/joeysretro/joey64/MainActivity.kt`, 6,051 lines and 263 class-level fields at `73097018`. It is an `Activity` and a `SurfaceHolder.Callback2` (`MainActivity.kt:59`), so none of it can run in Linux game mode. What it holds, with the evidence:

| Responsibility | Where in `MainActivity.kt` |
|---|---|
| Start: folder reservation, logs, stores read, netplay and settings env, GPU set-up, core options, `loadCore` | `onCreate` `:143-332` (`loadCore` `:328`) |
| Surface and start order: held picture, Continue on Play for outside starts, file work off the main thread, warm-up gate, `loadGame`, `start` | `surfaceCreated` `:2456`, `beginStart` `:2470`, `showHeldPicture` `:2504`, `checkOutsideStart` `:2589`, `outsidePicked` `:2641`, `prepareGame` `:2670`, `warmGate` `:2890`, `launchGame` `:2951` (`loadGame` `:3114`, `start` `:3116`) |
| Settings to native: process env and core options | netplay env `:224-230`, settings env `:249-253`, dev env `:238-241`, core options `:288`, live options `:1810`, per-game env in `launchGame` (`N64_GAME_CODE` `:2985`, `N64_DRC_LIST` `:3049`, `N64_MOUSE` `:3051-3055`, `XDG_CACHE_HOME` `:3061`, `N64_VRU_MODEL` `:3067`, `N64_NETPLAY_RB_CAP` `:3089`, `N64_STATE_RING` `:3098`, texture pack `:1605-1613`, `:3106`) |
| Live and at-start settings | `applyGameSettings` `:1796`, `pendingAtStart` `:1820`, `startRowName` `:1866`, `askRestart` `:1881` |
| Restarts and switching games | `restartInHardcore` `:1915`, `restartForSettings` `:1953`, `switchGame` `:4586`, `restartForTrial` `:1256` (driver trial), `RestartActivity.kt:14-43` |
| Quit and endings | `quitWhilePreparing` `:4433`, `quitToLibrary` `:4447` (QuitTo `:4477`), `endStuckProcess` `:4570`, GPU-lost close `:3175-3184`, core shut down `:3170-3205`, `onDestroy` `:5695` |
| Lifecycle | `onPause` `:5573`, `onStop` `:5605`, `onResume` `:5617` |
| Hotkeys, macros, triggers | `dispatchKeyEvent` `:5328`, `dispatchGenericMotionEvent` `:5417`, `hotkey` `:3862`, `hotkeyEdge` `:3901`, `hotkeyHat` `:4051`, `macroKey` `:5281`, `playMacro` `:5291`, `triggerKeys` `:5412`, `pauseByY` `:5320` |
| Hotkey handlers | `setFastForward` `:544`, `setSlowMotion` `:576`, `rewindKey` `:659`, `togglePause` `:4003`, `frameAdvance` `:4028`, `stepVolume` `:3944`, `toggleMute` `:3963`, `stepUpscale` `:3978`, `nextShader` `:2216`, `toggleShader` `:2228`, `hotkeySave` `:4072`, `hotkeyLoad` `:4094`, `hotkeyUndoLoad` `:4114`, `hotkeyUndoSave` `:4128`, `toggleTurbo` `:4155`, `swapDPad` `:4174`, `stepSlot` `:4187`, `hotkeyScreenshot` `:4203`, `gameSharkButton` `:3628`, `openAchievementsHotkey` `:4037`, `stepStats` `:450` |
| Player routing | `playerFor` `:4841`, `claimFreePlayer` `:4868`, `reloadControls` `:4909`, `padListener` `:4962`, `padGone` `:4972`, `padBack` `:5014`, `padConnected` `:5061`, `connectAtStart` `:5082`, `showNextCard` `:5095`, `disconnected` `:5168` |
| States, cheats, RA, netplay, rumble | `startStates` `:3228`, `recoveryTick` `:3495`, `openPicker` `:3828`, `sendCheats` `:3609`, `pauseHeldBack` `:4291`, `netWatch` `:4336`, `netBlocked` `:4419`, `rumbleWatcher` `:525`, `setRumbling` `:500` |
| Pause menu actions | `openMenu` `:3526`, `closeMenu` `:3642`, `pauseActions` `:3670-3826` |
| Debug receivers (debug builds) | `registerDebugStick` `:5775-5895` (STICK, BUTTONS, DUMP, LOGS, RA_EVENT, PROBLEM, HARDCORE, ENV `:5887-5890`) |
| Launch extras | `MainActivity.kt:5963-6023`, trust filter `fromJoey64` `:84`, `LAUNCHER_EXTRAS` `:6013-6016`, `carriedExtras` `:103` |

The native host is reached through `object NativeBridge` (`app/.../NativeBridge.kt:6`), 97 `external fun`s, one of which takes an `android.view.Surface` (`:159`), loaded by `System.loadLibrary` in its `init` (`:7`). It lives in `:app`, so shared code cannot call it.

Much of the logic MainActivity uses is already shared at `73097018`: the hotkey model (`shared/.../controls/ControlsModel.kt:319-368` `HotkeyAction`, `:384` `QuitTo`, `:390` `Hotkeys`), `PlayerInput`, the settings stores and their apply tables (`VideoApply` `video/VideoSettings.kt:339`, `EmuApply` `emulation/EmulationSettings.kt:207`, `AudioStore` `audio/AudioSettings.kt:96`, `SavesStore` `saves/SavesSettings.kt:100`), `PakDb` (`controls/ControlsStore.kt:205`), `StateFormat`, `SlotDates`, `NetplayInGame`, `RollbackCap`. What is missing is the controller that strings them together, and every Android type it is built on (`Intent`, `Handler`, `InputDevice`, `KeyEvent`, `Vibrator`, `android.system.Os`, `Context`).

Linux has nothing here: item 3 gives a game-mode process with a surface and an overlay texture, item 5 gives pads, but no code decides what a game start, a hotkey or a quit does.

## Goal

One `GameSession` controller in `shared/src/jvmCommonMain` runs a game exactly as `MainActivity` does today, driven by the Android activity and by Linux game mode through small injected platform hooks. Android keeps every behaviour; Linux gets every behaviour except the decided exceptions (D6: no driver trial). Launch state is one serialisable `GameLaunch` record used by Android intents and by item 3's re-exec state file.

## Shared core and platform layers

The game session is the largest piece of shared core in the port: every decision `MainActivity` makes about a running game moves to `shared/src/jvmCommonMain` and runs on both platforms, and each platform keeps only the code that touches an operating-system type (`Activity`, `Surface`, `Intent`, `InputDevice`, `Vibrator`, `Os`, a broadcast receiver, an exit code). The native host is not changed by this item; `NativeBridge`, already in the shared core since item 2, gains the `GameHost` interface so both platforms reach the same JNI symbols.

| Piece | Shared core | Android layer | Linux layer | Why platform-specific |
|---|---|---|---|---|
| Session controller (start, live settings, restart, switch hand-over, quit, endings, lifecycle edges) | `jvmCommonMain` `game/GameSession.kt`, `StartSteps.kt`, `GameSettingsLive.kt` | `AndroidGameShell` (what is left of `MainActivity`): surface callbacks, window flags, lifecycle forwarding | `LinuxGameShell` in `:linuxApp`, fed by item 3's game-mode edges | the `Activity`, its `SurfaceHolder.Callback2` and its lifecycle are Android API; Linux's edges come from item 3's process |
| Host interface | `jvmCommonMain` `host/GameHost.kt`, `object NativeBridge`, `HostLibrary`; native `app/src/main/cpp` unchanged | `HostLibrary` default `System.loadLibrary`; `setSurface(Surface)` | `HostLibrary.loader` set to `System.load(<path>)` (item 2's path) | where the library sits (APK vs tarball) and how the window reaches the host |
| Launch record | `jvmCommonMain` `game/GameLaunch.kt` (fields, trust rule, JSON) | `GameLaunchIntents.kt` (Intent codec) | none (item 3 stores the JSON) | `Intent` is Android API |
| Environment and core options | `jvmCommonMain` `game/GameEnv.kt` (both phases, precedence, `view`), `game/CoreOptions.kt` | `EnvSink` over `Os.setenv`/`unsetenv` | `EnvSink` over item 1's JNI shim | Linux phase 1 must run before the host library loads, so the write cannot go through `NativeBridge`; on both it is one libc call |
| Exits and restarts | `jvmCommonMain` `SessionExit` interface and every quit rule | `finish()`, `finishAffinity()`, `RestartActivity` | item 3's exit codes and re-exec | activities vs processes |
| GPU set-up | `GpuSetup` interface; `GpuRules` (item 11) | `setupGpu`, trial, speed check, watches (D6) | item 11's Linux profile | D6: drivers and the trial are Android-only |
| Hotkeys, macros, trigger keys | `jvmCommonMain` `game/HotkeyInput.kt`, `TriggerKeys` logic | `dispatchKeyEvent`/`dispatchGenericMotionEvent` forwarding; `TriggerKeys`' `Window.Callback` wrapper | item 5's events forwarded | `KeyEvent`, `MotionEvent` and `Window.Callback` are Android types |
| Player routing | `jvmCommonMain` `game/PlayerRouter.kt` | `PadRef` actual over `InputDevice` (item 5) | item 5's `PadRef` | pad identity comes from the OS |
| Rumble | watcher and mask in `GameSession`; `RumbleOut` interface | vibrators (`setRumbling`) | SDL rumble (item 5) | OS haptics API |
| System hooks | `SystemHooks` interface | keep-awake, audio focus, Wi-Fi lock, `GameManager`, refresh vote, cutout | keep-awake through item 13, the rest none | Android system services |
| States, screenshots, cheats | `jvmCommonMain` `states/`, `saves/GameScreenshots.kt`, `cheats/GameCheats.kt` over item 4's seams | none | none | nothing platform-specific |
| Pause and pop-up models, `InGameUi` | `jvmCommonMain` `launcher/ingame/PauseModel.kt`, `InGamePopup.kt`; item 10's `InGameUiModel` | item 10's windows host it | item 10's scene hosts it | where the layers are shown (item 10) |
| RA, netplay, stats in game | `jvmCommonMain` `RaInGame` (one implementation over item 12's shared RA classes), `game/NetInGame.kt`, `game/StatsSampler.kt` | none | none | nothing platform-specific (device figures come from item 13's `DeviceStats`) |
| Timers | `jvmCommonMain` `MainTicker` over `Dispatchers.Main` | none | none | nothing platform-specific |
| Dev controls | `jvmCommonMain` `game/DevControl.kt` (verbs and arguments) | debug broadcast receivers | debug-build Unix socket | the transport (broadcasts vs a socket) is OS-specific |
| Mic, device stats, pad identity | `MicAccess`, `DeviceStats`, `PadIdentity` interfaces | today's Android code | items 13 and 5 | OS APIs |

Shared-core share: an estimate from section 14's file list. About 4,500 of `MainActivity.kt`'s 6,051 lines move to roughly 25 shared files, with the states, screenshots, cheats and pause-model files beside them; the Android layer is the remaining shell (under 1,500 lines) plus `GameLaunchIntents` and the hook actuals; the new Linux layer is `LinuxGameShell`, its hook actuals and the dev socket, roughly 500 lines. Roughly 80% of the item's code is shared.

## Scope

- `GameSession` and its hook interfaces, in `jvmCommonMain` under `com.joeysretro.joey64.game`.
- `GameHost`: a shared interface over `NativeBridge` (moved to `jvmCommonMain` by item 2), with its library loading made a seam (port design seam 7, `docs/linux-port-design.md:525`).
- `GameLaunch`: the launch record and its Android intent codec.
- `GameEnv`: the environment plan, its two phases and the Linux write rule; the host's dev env table on Linux.
- Start, restart, switch, quit, lifecycle edges, hotkey dispatch, macros, trigger keys, player routing, states and recovery, screenshots, cheats and GameShark in game, RetroAchievements in game, netplay in game, rumble, stats sampling.
- The non-UI model of the pause menu and pop-ups that the session writes (`PauseScreen` data types, `PauseActions`, `InGamePopup`, `PopupQueue`) and the `InGameUi` interface the session calls.
- A Linux replacement for the debug receivers.
- The Android extraction order and its device check list.

## Not in scope

- Drawing anything: the pause menu, pop-ups, badges, stats, net chip, held picture, touch controls and editor are item 10. Item 9 defines the `InGameUi` interface they implement.
- The game-mode process, re-exec, exit codes, crash guard, lock file, surfaces, overlay texture and the suspend state machine: item 3. Item 9 says what the session does on each edge.
- Pad events, pad identity, hotplug, rumble output, touch events, keyboard: item 5. Item 9 consumes them.
- The popup host, back and lifecycle seams, on-screen keyboard: item 6.
- Renderer choice on Linux (`GpuRules` Linux profile), shaders, librashader, texture-pack conversion, pipeline warm-up, refresh and rotation: item 11. Item 9 calls them through hooks and keeps their env and core-option writes in one place.
- The RA client, netplay rooms and LAN discovery, reports sending, state requests: item 12. Item 9 keeps their in-game use.
- Stats fields measured from the system (CPU, GPU, battery, RAM, temperature), audio device, VRU microphone, volume keys, power and lid: item 13.
- The `joey64 <rom>` CLI and its exit codes as a frontend sees them: item 14.
- The driver trial, GPU speed check, `restartForTrial`, `EXTRA_TRIAL_TOKEN`, `PauseScreen.GpuTry`/`GpuNone` on Linux: Android-only (D6). They stay in the Android shell behind the GPU hook.

## Proposed design

### 1. Shape

```
:app  MainActivity (thin)  ──┐                     ┌── :linuxApp GameMode (item 3)
      AndroidGameShell       ├─► GameSession ◄─────┤    LinuxGameShell
      GameOverlay : InGameUi │   (jvmCommonMain)   │    InGameScene : InGameUi (item 10)
                             └── GameHost (NativeBridge) ──┘
```

- `game/GameSession.kt`: the controller. Its public surface is the events a shell feeds it: `begin()`, `surfaceReady(up: Boolean)`, `hidden()`, `shown()`, `end(finishing: Boolean)`, `key(e: PadKeyEvent): Boolean`, `motion(e: PadMotionEvent): Boolean`, `padAdded(p: PadRef)`, `padRemoved(id: Int)`, `back()`, plus `pauseActions: PauseActions` for the UI. All state that is fields of MainActivity today becomes fields of `GameSession` or of the parts below, mutated only on the session thread (section 12).
- `game/GameShell.kt`: the hooks, each a small interface so Linux can no-op what it lacks:

| Hook | Android actual (from) | Linux actual |
|---|---|---|
| `SessionExit.close(end: SessionEnd)` (`Library`, `Exit`, `Failed(why)`) | `finish()` / `finishAffinity()` (`:4477`) | item 3: exit code quit-to-launcher or quit-to-frontend |
| `SessionExit.restart(next: GameLaunch)` | `RestartActivity.restart` (`RestartActivity.kt:35`) | item 3: re-exec with the state file |
| `SessionExit.endProcess()` | `endStuckProcess` (`:4570`) | item 3: exit after writes, launcher re-exec |
| `EnvSink` | `Os.setenv`/`unsetenv` | section 5 |
| `GpuSetup.beforeCore(): RendererPick` | `setupGpu` (`:733`), trial, speed check, `applyGpuSettings` | item 11's Linux profile, no trial |
| `GpuSetup.afterStart()`, `watches()` | swap, prepare and trial watches (`:1386`, `:1412`, `:1461`), speed sample (`:1098`) | none |
| `RumbleOut.set(player, on, strengthPct)` | `setRumbling` vibrators (`:500`) | item 5 (SDL rumble) |
| `SystemHooks` | keep-awake flag (`:174`), audio focus (`:5484`), Wi-Fi lock (`:5552`), `GameManager` state (`:5637`), refresh vote (`:4497`), cutout (`:1755`) | keep-awake through item 13, the rest no-ops |
| `PadIdentity` | `PadDevices` over `InputDevice` | item 5 |
| `DeviceStats` | `StatsOverlay.sample` sources | item 13 |
| `MicAccess` | `askMicForVoice` (`:1553`), silenced watch (`:1325`) | item 13 |
| `InGameUi` | item 10's shared `InGameUiModel`, hosted in `GameOverlay`'s windows | item 10's shared `InGameUiModel`, hosted in item 10's scene |
| `HeldPictureOut` | item 10's shared `HeldPictureLayer` in `HeldPicture`'s panel window | item 10's shared `HeldPictureLayer` in the scene |
| `Ticker` | shared `MainTicker` over `Dispatchers.Main` (replaces `fpsHandler`, `Handler`, `:335`) | the same `MainTicker` on item 1's `Dispatchers.Main` |

`InGameUi` and `HeldPictureOut` now have one shared implementation each (item 10) hosted by each platform, instead of an Android actual and a Linux actual. `Ticker` is now one shared class instead of a `Handler` on Android and a coroutine on Linux: Android's `Dispatchers.Main` is the main looper (`kotlinx-coroutines-android`, already used by `LibraryModel.kt:502`), so the `fpsHandler.postDelayed` sites become `Ticker` calls on both platforms, and `removeCallbacks` becomes cancelling the returned handle.

`GamePlatform` (a value the shell passes: `Android` or `Linux`) is read only where Android has a flow Linux does not (trial token, file:// folder pick at `:5510`, GammaOS Nano hold at `:158`). Nothing else branches on platform.

### 2. The host interface

- `shared/src/jvmCommonMain/.../host/GameHost.kt`: `interface GameHost` with the 96 calls other than `setSurface`, same names and signatures as `NativeBridge.kt` today, plus the event constants. `GameSession` and every shared caller (`GameStates`, `FramePicture`, `GameCrop`, `PipelineWarmup`, ...) take a `GameHost`, so host tests run against `FakeGameHost`.
- `object NativeBridge : GameHost`: item 2 has already moved the object unchanged to `jvmCommonMain` in the same package (`02-host-linux-build.md` §8); this item only adds the interface to it, so every JNI symbol (`Java_com_joeysretro_joey64_NativeBridge_*`, `libretro_host.cpp:3112`) still resolves on both platforms and the host is not touched. `setSurface(surface: Any?)` stays on the object, outside the interface: a `jobject` parameter has the same short JNI name, Android passes its `Surface`, Linux never calls it (item 3 hands the window over its own way).
- Loading: `init { HostLibrary.load() }`, where `HostLibrary` is a `jvmCommonMain` object holding `var loader: () -> Unit = { System.loadLibrary("joey64host") }`. Android keeps the default; `:linuxApp` sets `System.load(<path>)` (item 2 owns the path) before the session starts. On Linux the loader is called after env phase 1 (section 5).
- `RaBridge`'s 17 externals stay with item 12; the session calls the four it needs in game (`gameInfo`, `pauseWait`, `init`, `gameStarting`) through `RaInGame` (section 11).

### 3. GameLaunch

`game/GameLaunch.kt`, a data class with one field per extra in `MainActivity.kt:5963-6023`, plus the dev switches:

| Field | Android extra | Trusted only |
|---|---|---|
| `romPath`, `saveName` | `ROM_PATH`, `SAVE_NAME` | yes |
| `outsideStart` | `OUTSIDE_START` | yes |
| `loadState` (`auto`, `recovery`, `slot:<n>`) | `LOAD_STATE` (`STATE_AUTO` `:6017`, `STATE_RECOVERY` `:6023`, `STATE_SLOT` `:6027`) | yes |
| `casualState`, `wasHardcore`, `hardcorePlay` | `CASUAL_STATE`, `WAS_HARDCORE`, `HARDCORE_PLAY` | yes |
| `sourceUri`, `sourceName` | `SOURCE_URI`, `SOURCE_NAME` | yes |
| `title`, `md5`, `knownMd5`, `gameCode` | `TITLE`, `MD5`, `KNOWN_MD5`, `GAME_CODE` | yes |
| `stateRing` | `STATE_RING` | yes: read through `launcherBool` (`:3098`), though not in `LAUNCHER_EXTRAS` |
| `ddCart`, `isDisk`, `needsCart` | `DD_CART`, `GameLauncher.EXTRA_IS_DISK`, `EXTRA_NEEDS_CART` | yes |
| `netplayHost`, `netplayJoin`, `netplayName`, `netplayKeys`, `netplayKey` | `NETPLAY_*` | yes |
| `playNote` | `PLAY_NOTE` | yes |
| `trialToken` | `TRIAL_TOKEN` | Android only (D6) |
| `rom` (data URI or path the user handed) | `intent.data` / dev `rom` | no |
| `dev: DevStart?` (`env`, `opts`, `cheats`, `driver`, `renderer`, `sharp`, `sharp2`, `nocap`, `warmbudget`, `ddcart`) | debug-build extras (`devString` `:76`) | debug builds only |
| `trusted: Boolean` | `fromJoey64` (`:84`) | |

- `GameLaunch.fromTrusted(...)` and `GameLaunch.untrusted(...)` keep the rule of `:84`/`:6013`: a launch that did not come from Joey64 keeps only `rom` and `outsideStart` semantics; every trusted-only field is dropped, as `carriedExtras` drops them (`:103-109`).
- JSON form (`toJson()`/`fromJson()`, org.json as the shared code already uses): keys are the Android extra names, so the one table above is the whole mapping and a reviewer can diff it against `MainActivity.kt`. Item 3 writes it into the re-exec state file and reads it back; `trusted` is written by the process that makes the launch (launcher mode or the session's own restart) and is false for a CLI launch (item 14).
- Android: `app/.../GameLaunchIntents.kt` with `toIntent(ctx)` (through `GAME_START`, `:5961`) and `fromIntent(intent, debuggable)`. `restartForSettings`, `restartInHardcore`, `switchGame` and the library (`LibraryModel`, `GameLauncher`) build a `GameLaunch` and convert it, so the two producers cannot drift.

### 4. Start sequence

The order is Android's, as a list of steps in `game/StartSteps.kt`, each a method of `GameSession`:

1. `reserve`: `DataFolderMove.openGame()` (`:146`); on failure close with the "wait for the move" message.
2. `stores`: Emulation, Video, Audio for `earlySaveName()` (`:179-182`, `:248`), log start, `GameStates.commitAllLater` (`:173`).
3. `envPhase1` (section 5), then `GpuSetup.beforeCore()` (renderer and driver, `setupGpu` at `:257`), `NativeBridge.setRenderer`, GPU switches (`:270-272`).
4. On Linux only: `HostLibrary.load()` here, after phase 1.
5. `coreOptions` (`:288-322`) through `CoreOptions` (section 5), then `loadCore` (`:328`); failure closes with reason `load`.
6. Wait for `surfaceReady(true)` (`surfaceCreated` `:2456`). A surface that comes back while started shows the held frame again (`showAgain`, `:2462`).
7. Outside start: Continue on Play (`checkOutsideStart` `:2589`), which may show `PauseScreen.PickStart` and wait for `pickStartAnswered`.
8. `beginStart` (`:2470`): touch portrait top, held picture (`HeldPictureOut`), `prepareGame` (`:2670`) on the process-wide game I/O executor.
9. `warmGate` (`:2890`) over item 11's warm-up hook (Android: `PipelineWarmup`; Linux: whatever item 11 builds, or none).
10. `launchGame` (`:2951`): disk hash, Transfer Pak, controls, cheats, audio, emulation options, `envPhase2`, RA `init`/`gameStarting`, `loadGame`, `start`, then `startStates`, session record, watches, pad listener, `connectAtStart`.
11. Failure at any step goes through `notStarted` (`:3148`) to `SessionExit.close(Failed(why))`; Android shows the library's start-failed card, Linux does the same through item 3's return to launcher mode with the same `GameStartFailed` record.

### 5. Settings to native

**Core options.** `game/CoreOptions.kt` wraps `setOption` and `setOptionsLive`: before `start()` it calls `setOption`, after it only `setOptionsLive`, because the option map "has no lock and fast-forward writes it too, so never `setOption` while a game runs" (`CLAUDE.md:53`). `capUpscaling` (`:2255`) and the dev `opts` precedence move with it.

**The environment.** `game/GameEnv.kt` computes an ordered plan of `EnvWrite(key, value?)` in two phases, so the values and their precedence are tested once:

- Phase 1, before `loadCore`: clear `NETPLAY_ENV` (`:6011`) and the last start's settings keys (`:234`); netplay keys from the launch (`:226-230`); dev `env` (`:238-241`); `VideoApply.env` and `EmuApply.env` where no dev value is set (`:249-253`); GPU switches that are env (`applyGpuSettings` `:1280-1290`).
- Phase 2, before `loadGame`: `N64_GAME_CODE`, `N64_DRC_LIST`, `N64_MOUSE` (from `PakDb.mouse`), `XDG_CACHE_HOME`, `N64_VRU_MODEL`, `N64_NETPLAY_GW`, `N64_NETPLAY_RB_CAP`, `N64_STATE_RING`, the texture-pack keys; each "dev env wins" check as today (`:2983-3107`).
- `GameEnv.view` keeps what was written, so shared code asks it instead of `Os.getenv` (today `roomPlay` `:242`, `hardcoreFresh` `:2559`, `askRestart` `:1885` read the process env back). The JVM's `System.getenv` is a snapshot from process start and would miss Linux's writes.

Several of these are read by the core or librashader with `getenv`, not by the host: `N64_DRC_LIST`, `N64_MOUSE`, `N64_RDP_TEXPACK`, `N64_NETPLAY_RB_CAP` and `XDG_CACHE_HOME` appear nowhere in `app/src/main/cpp`. So a host-side table cannot replace the process environment; the variables must be real env before the core reads them.

**The Linux write rule.** glibc's `setenv` is not safe beside a `getenv` on another thread; the host already avoids it mid-game for that reason (`app/src/main/cpp/dev_env.h:4-5`, audit 0.2.10 Low 6). Linux therefore writes the env only when no host or core thread exists:

- Phase 1 is written by the shell's JNI shim (item 1's SDL shim gains `setenv`/`unsetenv`) before SDL video init and before `HostLibrary.load()`. Only JVM threads exist then.
- Phase 2 is written by the same shim on the session thread before `loadGame`. The host's own threads start only at `start()` (`libretro_host.cpp:3956-3963`) or later (netplay `netplay_server.cpp:1060`, UPnP `upnp.cpp:284`, VRU `vru.cpp:536`), so none exists yet. The window and the GL or Vulkan driver do exist by then (the held picture and the Preparing card need them), as Android's surface and render threads exist when `launchGame` writes today. This is Open question 1.
- `EnvSink` refuses any write after `start()` and logs it; a test holds every caller to that.
- Mid-game changes go only through the host's dev env table: `NativeBridge.setDevEnv` (`NativeBridge.kt:356`) queues into `devenv` (`libretro_host.cpp:3231-3245`), which the game thread applies between frames and which only `DevEnv` readers see (`dev_env.h:12-31`). Linux uses the same entry, from the dev control (section 13). It never carries user settings.
- The variables a frontend or the user put in the environment before `joey64` started stay as they are, with the same "already set wins" rule as `:250`.

### 6. Live settings, at-start settings, restart and switch

- `applyGameSettings`, `pendingAtStart`, `startRowName`, `askRestart` move as they are into `game/GameSettingsLive.kt`, with `VideoKey.AT_START`, `AudioKey.AT_START`, the Expansion Pak rule (`PakPlay.asksRestart`) and the Transfer Pak rows. Window parts of `applyWindowVideo` (`:1771`: orientation, refresh) go to `SystemHooks`; on Linux rotation is item 11's.
- `restartForSettings(fresh)` (`:1953`): pause, write the recovery state on the state thread unless fresh, a failed start load or a room, then build `GameLaunch` with `loadState = recovery` when saved, `casualState = saved`, `wasHardcore = saved && RaHardcore.on()`, outside start removed when fresh, and call `SessionExit.restart`. `restartInHardcore` (`:1915`) likewise with `hardcorePlay = true`, nothing saved, the recovery state kept.
- `switchGame` (`:4586`), a ROM arriving while a game is loaded, is Android-only in its trigger (a second intent to the exported activity); Linux has one game per process and no way to deliver a second ROM to a running game mode, so a new `joey64 <rom>` while a game runs is item 3's single-instance rule. The shared part (await quit writes, push the closing game's saves, clear its recovery once the new ROM is there, build the next `GameLaunch`) moves to `GameSession.handOver(next)` and Android keeps calling it.
- `afterLauncherSaved` (`:4542`) is Android-only (the library activity's saved state) and stays in the shell.

### 7. Quit and endings

- `quitToLibrary` (`:4447`): pause, release inputs, stop the recovery tick, then on the state thread: no quit save in a room, when the core is stuck over `STUCK_MS` (`:5905`), when the start load failed, or with Save on quit off; else `takeQuit` and `GameStates.writeLater` (`:4472`), recovery kept until the write is in; record recently played; `SessionExit.close(Library or Exit)` by `hotkeys.quitTo` (`:4477`). On Linux, `Library` re-execs to launcher mode, or ends with quit-to-frontend for an outside start, as Android's `finish()` returns to whatever started the game; `Exit` always ends with quit-to-frontend, as `finishAffinity` leaves Joey64.
- `quitWhilePreparing` (`:4433`), Leave the room (`netLeave` `:3798`), GPU lost (code 7, pop-up then close after `GPU_LOST_CLOSE_MS` with the recovery state kept, `:3175-3184`), core shut down codes 2-9 (`:3185-3204`) move as they are.
- `end(finishing)` is `onDestroy`'s logic (`:5695-5750`): session record, `stop()`, `RaHardcore.gameEnded`, `endStuckProcess` when `stop()` fails, `SrmSync.push` on the game I/O executor, recovery cleared unless kept, folder released. Linux calls it from item 3's teardown on every path, before the exit code.
- `endStuckProcess` (`:4570`): await writes (`GameStates.awaitWrites`), stop commits, then `SessionExit.endProcess()`.

### 8. Lifecycle edges

`hidden()` is `onPause` plus `onStop` (`:5573-5616`): pause, record the session, keep RA progress, stop stats, release held hotkeys and fast-forward, slow motion and rewind, stop rumble, save stick calibration; then, when started and not quitting, write the recovery state ("background") and push the save RAM. `shown()` is `onResume` (`:5617-5633`): resume unless the menu or the Pause hotkey holds it, rumble back, stats on, rumble watcher started. On Linux item 3's suspend state machine calls `hidden()` before the device sleeps (and waits for the recovery write it returns as a `Future`) and `shown()` after resume and surface recreation. Android's audio-focus, Wi-Fi lock and game-state calls inside these edges are `SystemHooks`.

### 9. Input

- **Events.** Item 5 delivers `PadKeyEvent(pad: PadRef?, code: Int, down: Boolean, repeat: Int, gamepadButton: Boolean)` with `code` in `PadKey` numbers (`shared/.../platform/PadKeys.kt`, Android's codes) and `PadMotionEvent(pad, axes)`. Android's `dispatchKeyEvent` builds them after `Controllers.faceKey` (`:5334`); the face-layout swap is item 5's on Linux.
- **`game/HotkeyInput.kt`** holds the dispatch of `:5328-5407` and `:5417-5469` as a state machine with no platform types: a trigger key copy already pressed through its axis (`:5338`), the pause menu button alone (`:5341-5344`), macros released (`:5346`), the hotkey button held (`:5348-5354`), the GameShark release (`:5355-5358`), volume repeat (`:5360-5361`), hotkey edges where a release whose press went to the game stays the game's (`:5362-5372`), macros with the hotkey button (`:5375`), pause by Y on pads with no Back (`:5380`, `pauseByY` `:5320`, `PadRef.hasBack` from item 5), alone hotkeys over the game (`:5387`), unused pad buttons swallowed in game (`:5393`), trigger key copies left out once the axis moved (`:5399-5400`), axis triggers as L2/R2 hotkeys (`TriggerKeys` logic, `controls/TriggerKeys.kt:15-55`, moved; its `Window.Callback` wrapper at `:72` stays in `:app`), the hat as slot keys while the hotkey button is held (`hotkeyHat` `:4051`), adaptive fast-forward from trigger depth (`:5462`). It calls `GameSession.hotkey(action)` and `hotkeyEdge(action, down, up)`, which are `:3862-3914` unchanged.
- **Handlers** move with the session; the ones that touch picture or sound call item 11's video apply and the shared audio apply. `netBlocked` (`:4419`) gates them in a room.
- **Player routing.** `game/PlayerRouter.kt` holds `playerOfDevice`, `playerFor`, `claimFreePlayer`, `padGone`, `padBack`, `padConnected`, the new-pad and disconnected card queues and `connectAtStart`, over item 5's `PadRef` (`id`, identity key, name, vendor/product, `builtIn`, `hasBack`) and the answers to whether a pad was seen before and which pad a player's saved choice names. On Android those come from `ControlsStore.padSeen`/`markPadSeen` and the player's `device`, keyed by the descriptor, as today. Where Linux keeps them is the separate controller binding work's: Kristopher decided on 2026-12-21 that controller bindings are platform-local and off the SD card, and this design does not design them (05 §5). The cards it raises are `PauseScreen.Disconnected` and `PauseScreen.NewPad`.
- Touch: item 10's touch layer reports `onTouchInput`, `onTouchAction` and `onEmptyTap` to the session's `TouchHost` (today `touchHost` `:4709-4744`).

### 10. States, screenshots, cheats

- `states/GameStates.kt`, `QuitStage.kt`, `FramePicture.kt`, `saves/GameScreenshots.kt`, `cheats/GameCheats.kt` take `Context` today (`GameStates.kt:26`, `QuitStage.kt:38-43`, `GameScreenshots.kt:20`, `GameCheats.kt:66`) and `android.graphics.Bitmap` (`FramePicture.kt:3`). They move to `jvmCommonMain` taking item 4's app dirs and image codec. File names, folders and formats do not change (D7); `QuitStageTest`, `RecoveryTest`, `FramePictureTest` and `CutWriteTest` move with them.
- The slot picker's data (`slotViews` `:3656`, `currentSlot` `:3513` from the `states` key store), undo, increment saves, `NoSpace` cards and `noSpace` (`:5203`) move as they are.
- `sendCheats` (`:3609`), `applyCheats` (`:2388`), the GameShark button and its minimum hold (`:3628-3641`) move; Hardcore gating stays `RaHardcore.on()`.

### 11. RetroAchievements, netplay, rumble, stats in game

- `RaInGame` (one shared implementation in `jvmCommonMain` over `RaBridge`, `RaPopups`, `RaCache`, `RaHardcore`, which item 12 moves to `jvmCommonMain`; it is no longer an interface with an Android actual and a Linux actual, since after item 12 nothing it wraps is platform code) gives the session `init`, `gameStarting`, `gameInfo`, `pauseWait`, the event stream for pop-ups and badges, and the Hardcore state. Gating rules stay in the session: hardcore start (`RaHardcore.startPlay` `:2675`), `hardcoreFresh`, cheats and frame advance refused, pause held (`pauseHeldBack` `:4291`).
- Netplay in game: `netWatch` (`:4336`), `netShow`, `netBlocked`, the net cards and the chip's player list move to `game/NetInGame.kt` over `NetInfo` and `NetPlayers` (shared). It runs when `CoreFeatures.netplay` is true, as with joey64-core, the core Linux bundles (plan open question 4); on the stock-core fallback build there is no room, so none of it runs.
- Rumble: the watcher thread (`:525-531`) calls `waitRumble` and posts the mask to the session, which calls `RumbleOut`.
- Stats: `game/StatsSampler.kt` takes the game figures from the host (`framesRun`, `framesDrawn`, `frameTimes`, `contentFps`) twice a second, as `StatsOverlay` does (`StatsOverlay.kt:95-97`), and the device figures from item 13's `DeviceStats`; it produces the rows `StatsText` already formats. Item 10 draws them.

### 12. Threading

- **Session thread**: every `GameSession` field. Android: the main looper. Linux: item 1's UI thread and its `Dispatchers.Main`. Timers (32 `fpsHandler.postDelayed` sites today) go through `Ticker`, which tests replace with a manual clock.
- **State thread**: one thread, `joey64-states` (`:3212`), for saves, loads, quit and recovery writes.
- **Game I/O**: one process-wide executor, `joey64-gameio` (`:5957`), for ROM unpacking, `SrmSync`, switch work.
- **Rumble watcher**, **pause hold** (`:4307`): daemon threads as today.
- **Native**: the host's run thread from `start()` and the audio callback; they talk to Kotlin only through `GameHost` calls and the host events.

### 13. Dev controls

The debug receivers (`:5775-5895`) let adb press buttons, move sticks, raise problem cards, fake RA events, toggle Hardcore and set dev env. Linux keeps them for device checks: `game/DevControl.kt` parses the same verbs and arguments (`stick x y ms stick`, `buttons press ms`, `problem what`, `dump`, `logs`, `ra-event ...`, `hardcore on|off`, `env KEY=value,...`) and calls the same session methods; Android's receivers call it, and on Linux a debug build (item 4's build info) listens on a Unix socket at `$XDG_RUNTIME_DIR/joey64-dev.sock` (mode 0600), one command per line. Release builds open nothing. See Open question 2.

### 14. Android extraction order

Each step builds and passes CI before the next (plan open question 5, decided: CI is the merge bar); the Android check list under Testing is run when a device is at hand:

1. `GameHost` over `NativeBridge` (which item 2 already moved to `jvmCommonMain`) with `HostLibrary`. No behaviour change.
2. `GameLaunch` and `GameLaunchIntents`; MainActivity reads the record, restarts and the library write it.
3. `GameEnv` and `CoreOptions`; MainActivity applies the plan with `Os.setenv`.
4. States, screenshots, cheats to `jvmCommonMain` over item 4's seams.
5. `PauseScreen` data, `PauseActions`, `InGamePopup`, `PopupQueue` to shared (`launcher/ingame/PauseModel.kt`, `InGamePopup.kt`), with the types they name (`CheatsGame` from `launcher/screens`, `NewPadCard`, `GameStates.SlotFile`); `InGameUi` interface; `GameOverlay` implements it. The composables stay in `:app` until item 10.
6. `HotkeyInput` and `TriggerKeys` logic; `dispatchKeyEvent`/`dispatchGenericMotionEvent` forward to it.
7. `PlayerRouter` over item 5's `PadRef` (Android actual over `InputDevice`).
8. `GameSession` with the hooks; MainActivity becomes `AndroidGameShell` (surface, window, intents, trial, debug receivers, lifecycle forwarding), under 1,500 lines.
9. `RaInGame`, `NetInGame`, `StatsSampler`, rumble. If item 12 has not yet moved the RA classes, `RaInGame` is written in `:app` over today's classes and moves to `jvmCommonMain` unchanged with item 12's move.

## Dependencies

- PR 1 (`refactor/shared-architecture` at `73097018`): shared stores, hotkey model, `PadKey` codes, typed resources.
- Item 3: game-mode process, re-exec state file, exit codes, suspend edges, surface handoff.
- Item 4: app dirs, image codec, build info (debug flag), key-value store for `states`, `device`, `sticks` prefs.
- Item 5: `PadRef`, pad and touch events, rumble output.
- Item 1: the UI thread and `Dispatchers.Main`, the JNI shim that gains `setenv`.
- Item 2: the host library path for `HostLibrary` on Linux.
- Items 10, 11, 12, 13 implement hooks this item defines; until they land, Linux actuals are no-ops and the rows they own are hidden.

## Risks

- **The refactor is large and Android is the product.** Mitigation: the nine steps of section 14, each device-checked; no logic is rewritten while it moves, and git history keeps line-for-line moves (`git log --follow`).
- **Env written after the driver's threads exist (Linux phase 2).** Same exposure as Android today; the host's own threads are not running. Open question 1 was decided for Android's order; the stricter order and its cost stay named there in case device checks show a crash in a driver thread's `getenv`.
- **Hidden reads of the process env.** A shared caller still using `System.getenv` would see stale values on Linux. Mitigation: a host test greps `jvmCommonMain` for `System.getenv("N64_` and fails.
- **Session-thread discipline.** MainActivity relies on the main looper for safety. Linux's UI thread must be the only mutator; a debug-build assertion in `GameSession` checks the thread.
- **One file becomes many.** Reviewers lose the single place to look. Mitigation: `game/README.md` maps each old `MainActivity` region to its new home.

## Testing

### Host

In `shared/src/jvmTest/kotlin/com/joeysretro/joey64/game/`, run by `./gradlew :shared:jvmTest`:

- `GameLaunchTest`: JSON round trip of every field; the extra-name table equals `MainActivity`'s constants; an untrusted launch drops every trusted-only field; dev switches kept only when the build is debug.
- `GameEnvTest`: fixture stores give the exact phase 1 and phase 2 plans of today's code; netplay keys cleared for a game without a room; dev env and pre-set env win; `EnvSink` refuses a write after `start()`; no `System.getenv("N64_` in `jvmCommonMain`.
- `CoreOptionsTest`: `setOption` before start, `setOptionsLive` after; the upscale cap.
- `StartOrderTest` (FakeGameHost, FakeShell, manual clock): the call order of section 4; PickStart waits; Hardcore fresh start; a room loads no state; a failed `loadGame` closes with `Refused`.
- `GameSettingsLiveTest`: pending rows, ask once per change, the Expansion Pak fresh restart, no question in a room.
- `RestartTest`: the `GameLaunch` built by `restartForSettings` (saved and fresh), `restartInHardcore` and `handOver`.
- `QuitTest`: quit save rules (room, stuck, failed start load, Save on quit off), QuitTo, quit while preparing, GPU lost, shut-down codes, `endStuckProcess` waits for writes.
- `LifecycleTest`: `hidden()` writes one recovery state and pushes the save RAM; `shown()` does not resume under the menu or the Pause hotkey.
- `HotkeyInputTest`: alone and combined hotkeys, a release whose press went to the game, GameShark minimum hold, volume repeat, trigger-axis hotkeys, hat slot steps, pause by Y, macros with and without the hotkey button.
- `PlayerRouterTest`: built-in player, claim free, a pad given as seen before stays unused, new-pad card queue, two pads gone at once, pad back.
- `DevControlTest`: every verb parses to the call the Android receiver makes.
- Moved tests: `TriggerKeysTest`, `QuitStageTest`, `RecoveryTest`, `FramePictureTest`, `CutWriteTest`, `PopupQueueTest` run in `jvmTest`.

### Device

Linux (RG ARC-D and ARC-S, thimsy-os, GLideN64 on Panfrost):

1. Library Play, Continue and a slot's Play from here start the game; Continue's held picture shows before the first frame.
2. `joey64 <rom>` with Continue on Play on Ask shows Pick where to start; Always is remembered.
3. `/proc/<pid>/environ` of the game-mode process holds the phase 1 and phase 2 values for a game with Run-ahead, Frame skip and a VRU game's model set.
4. Every hotkey with its default buttons, and each Not-set action once assigned: the pop-up and the effect match Android's.
5. Save, load, undo load, undo save, increment saves; the files in the data folder match an Android device's for the same actions.
6. Quit to library writes the auto slot and returns to the library; Quit and exit returns to the firmware frontend.
7. Game settings: a live row applies at Resume; an at-start row asks Restart now, and Restart now comes back at the same place.
8. Hardcore on mid-game in an overclocked play restarts at Normal speed with its pop-up.
9. A USB pad unplugged mid-game shows the Disconnected card; plugged back, the game goes on.
10. Suspend and resume mid-game: the recovery state is written before sleep; the game resumes paused-correctly.
11. Dev `hang` (`N64_HANG_TEST`) makes the core stuck: quit writes no quit save and the process ends to the launcher.
12. ARC-S: the game-mode process stays within item 1's measured budget over 30 minutes of play.

Android check list (Adreno device: Thor or Odin 2 Portal; Mali device: an RK3566 or similar), run when a device is at hand, ideally after each step of section 14 and in full after step 9:

1. Library Play, Continue, a slot's Play from here, and a frontend start (ES-DE or Daijisho) with Continue on Play on Ask, Always and Never.
2. Every hotkey as above; adaptive fast-forward on an analog trigger; a pad with no Back key opens the menu with hotkey button + Y.
3. Restart now, Restart fresh (Expansion Pak off), Hardcore restart; Back after each returns to the library.
4. Quit to library and Quit and exit; quit while Preparing graphics.
5. A ROM sent by a frontend while a game runs switches games; Back then goes to the library.
6. Home and back: recovery state written; Android ending the process then offers to carry on.
7. Pad unplug and replug; a new pad with Ask once.
8. Driver trial on Auto (fresh install) still steps drivers and shows its cards.
9. Netplay room with two devices: saves refused, Leave the room.
10. Each debug broadcast (`STICK`, `BUTTONS`, `PROBLEM`, `ENV`) still works.

## Acceptance criteria

- [ ] `GameSession`, `GameLaunch`, `GameEnv`, `CoreOptions`, `HotkeyInput`, `PlayerRouter`, `GameHost` exist in `shared/src/jvmCommonMain/.../game/` and `host/`, with no `android.*` import.
- [ ] `NativeBridge` (in `jvmCommonMain` since item 2) implements `GameHost`; no file in `app/src/main/cpp` changed for it.
- [ ] `MainActivity.kt` holds only Android shell code (surface, window, intents, trial, debug receivers, lifecycle forwarding) and is under 1,500 lines.
- [ ] The `GameLaunch` key table equals the Android extra constants; the restarts, switch and library build launches only through it.
- [ ] Linux writes env only through `EnvSink`, phase 1 before SDL video init and host load, phase 2 before `loadGame`, none after `start()`.
- [ ] The debug-build dev socket exists on Linux and nothing listens in a release build.
- [ ] Host tests above pass; Linux device checks 1-12 pass on both ARC models; CI passes on the PR; the Android check list's results are recorded when it has been run (plan open question 5).

## Success criteria

- A game behaves the same on Android and Linux for every start, hotkey, save, restart and quit path, and a card moved between devices keeps its states and saves.
- A change to game behaviour is made once, in shared code, and both platforms get it.
- Android users see no change.

## Open questions

1. **When Linux writes the per-game env (phase 2).** Decided by Kristopher on 2026-12-21: (a), after the window and GL or Vulkan driver are up, before `loadGame`, as Android writes it after its surface exists, since the host's own threads are not running yet; it is revisited only if device checks show a crash in a driver thread's `getenv`. The option not taken was (b), only before any window: `prepareGame` first, then all env, then the window, so the held picture, Pick where to start and the Preparing card would come later (by the ROM's unpack time) and Pick where to start would move before the re-exec.
2. **Debug controls on Linux.** Decided by Kristopher on 2026-12-21: (a), the debug-build Unix socket of section 13, same verbs as the Android broadcasts, matching Android's debug-build receivers, because the device checks of items 9 and 10 need scripted presses and problem cards. The option not taken was (b), none on Linux.
3. **Android device checks before merge** (the plan's open question 5, as it applies here). Decided by Kristopher on 2026-12-21 for the whole plan: (b), CI is enough; the PR leaves draft once CI passes, and the Android check list is run when a device is at hand. The option not taken was (a), draft until the list passes on the two named devices after each step.

## As built (Linux game session)

- **`game/GamePlay.kt`** (shared) is what a play does between the shell and the host: the start's checks and files, settings, saves, states, hotkeys and the ending, over `JoeyPlatform` and `GameHost`. `GameSession` keeps the order and calls it as `GameSession.Work`.
- **`game/GameControls.kt`** (shared) took `PlayerRouter`'s place: players, sticks, triggers, hotkeys, turbo, macros and rumble over item 5's `PadInfo`, `PadRules`, `PlayerInput` and `RumbleRouter`. `PadRef` and `RumbleOut` are not needed and are gone.
- **`game/GamePicture.kt`** (shared) is the picture's settings: shader, look, crop.
- `MainActivity` still runs its own copy of these rules, so Android plays as before; moving it over is a step of its own.
- No in-game UI on Linux yet (item 10), so: Continue on Play's Ask goes on from the state its pop-up picks first; a new controller takes the first free player; a controller that goes lets its buttons go while the game runs on; Pause menu pauses.
- An end is clean only when the core stopped by itself, the save RAM's last write is on disk and every state that had to be written was. A save that is there and can't be read refuses the start.
