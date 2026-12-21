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
| Player routing | `PlayerRouter` over `PadRef`/`PadIdentity` | `InputDevice` identity, saved choices |
| States, screenshots, cheats | already shared (`states/`, `saves/`, `cheats/`) | — |
| Pause/pop-up models | `InGameUi` interface (item 10 implements) | `GameOverlay`, `PauseScreens` composables |
| RA/netplay/stats in game, rumble | hooks (`DeviceStats`, `RumbleOut`, `MicAccess`) | RA bridge (item 12), vibrators, stats sources |
| Debug receivers | `DevControl` verbs | broadcast receivers; Linux dev socket in `:linuxApp` |
| Host interface, library loading | `host/GameHost`, `HostLibrary`, `NativeBridge : GameHost` | `setSurface(Surface)`; Linux `setSurfaceHandle` |

Not yet extracted: the bulk of MainActivity's handler bodies (hotkey
handlers, pause actions, prepare/launch internals, GPU trial) still run
in the Android shell behind `GameSession.Work`; moving them line-for-line
is design section 14 steps 5-9, gated on item 10's `InGameUi` and item
12's RA move. MainActivity is therefore not yet under 1,500 lines.
