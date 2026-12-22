# Game session (item 9): where MainActivity's regions live

| MainActivity region | Shared home | Still in the Android shell |
|---|---|---|
| Launch extras, trust filter, carried extras | `GameLaunch` (table, JSON, trust rule) | `GameLaunchIntents` (Intent codec), `handedRom` cache check |
| Netplay/settings/dev env, per-game env | `GameEnv` phase 1/2 plans, `EnvSink`, `view` | `AndroidEnvSink` over `Os`; GPU-switch env points |
| Core options, upscale cap, dev opts | `CoreOptions` | GPU family/cap inputs |
| Start order, surface, outside start, warm gate | `GameSession.begin/surfaceReady` + `Work` | prepare/launch file work, held picture, trial |
| Live/at-start settings, ask restart | `GameSettingsLive`, `RestartRules` | store reads, row labels, restart intents |
| Quit, endings, GPU lost, stuck process | `QuitRules`, `GameSession.quit/end/coreShutDown` | state thread writes, finish/finishAffinity |
| Lifecycle edges | `GameSession.hidden/shown` | audio focus, Wi-Fi lock, GameManager (`SystemHooks`) |
| Hotkey dispatch, macros, trigger keys | `HotkeyInput` over `TriggerKeys` | KeyEvent/MotionEvent forwarding, handlers |
| Player routing, paks, turbo, macros, hotkey handlers, rumble | `GameControls` over `ConnectedPads`, `PlayerInput`, `RumbleRouter` | still its own copy, cards |
| Prepare, launch, states, saves, volume, quit save | `GamePlay` over `JoeyPlatform` and `GameHost` | still its own copy |
| Shader, look, crop | `GamePicture` | still its own copy |
| States, screenshots, cheats | already shared (`states/`, `saves/`, `cheats/`) | — |
| Pause/pop-up models | `InGameUi` interface (item 10 implements) | `GameOverlay`, `PauseScreens` composables |
| RA/netplay/stats in game, rumble | hooks (`DeviceStats`, `MicAccess`) | RA bridge (item 12), vibrators, stats sources |
| Debug receivers | `DevControl` verbs | broadcast receivers; Linux dev socket in `:linuxApp` |
| Host interface, library loading | `host/GameHost`, `HostLibrary`, `NativeBridge : GameHost` | `setSurface(Surface)`; Linux `setSurfaceHandle` |

Linux runs every game through `GameSession`, `GamePlay`, `GameControls` and
`GamePicture` (`linuxApp` `game/GameMode.kt` is its shell). MainActivity
still runs its own copy of the same rules: a rule changed in one of them is
changed in the other, until the Android shell moves onto these too.
