# In-game UI: the pause menu, pop-ups, badges, stats, chip, held picture and touch controls over the game

> Design only. Item 10 of 15 in the Linux port stack (docs/linux/design/00-plan.md). No code in this PR.

## Problem

On Android everything drawn over a running game is a separate Android window, composited by SurfaceFlinger above the activity window the host renders into (`MainActivity` takes the window's surface, so its own views never draw). At `73097018`:

| Piece | Android source | How it is shown |
|---|---|---|
| Pause menu and every card over the paused game | `launcher/ingame/PauseScreens.kt`: `sealed interface PauseScreen` `:60-139`, `MenuRow` `:211`, `PauseActions` `:217-293`, `PausePopup` `:306` | a `ComposeView` added with `addContentView` inside a `FocusSafeFrame` (`GameOverlay.kt:112-133`, `:205-212`); each card is a `JoeyDialog`, a Compose `Dialog` window (`launcher/components/JoeyDialog.kt:170`, popup host `:190`, `:233-235`) |
| Pop-ups (toasts) | `launcher/ingame/InGamePopups.kt`: `InGamePopup` `:44-106`, `PopupQueue` `:112-152`, `InGamePopupCard` `:155` | second `ComposeView` in a `TYPE_APPLICATION_PANEL` window, not focusable or touchable (`GameOverlay.kt:135-147`, `placeWindow` `:322-342`) |
| Challenge badges and leaderboard timers | `InGamePopups.kt:219` `ChallengeBadges` | third `ComposeView`, same window kind (`GameOverlay.kt:153-166`, `setChallengeBadges` `:277`) |
| Taps on pop-ups and badges | `GameOverlay.tapAt` `:183`, `MainActivity.dispatchTouchEvent` `:3557`, `openAchievementsAt` `:3584` | the game window gets every touch and asks where it landed |
| Screen reader | `GameOverlay.announce` `:255-274` | `announceForAccessibility` on the game window (TalkBack cannot read a non-touchable window) |
| Pickers from pause pages | `GameOverlay.results` `:88-100` | `ActivityResultRegistry` over `startActivityForResult` |
| View-tree owners | `GameOverlay.OverlayOwner` `:361-378` | a home-made `LifecycleOwner`/`SavedStateRegistryOwner`/`ViewModelStoreOwner` |
| Stats overlay | `StatsOverlay.kt`: window `:62-89`, sampling every 500 ms `:94-98`, `StatsView` (Canvas) `:207-421` | panel window, not focusable or touchable; text from shared `onscreen/StatsText.kt`, `StatsLine.kt` |
| Netplay players chip | `netplay/NetChip.kt:34-62`, `ChipView` (Canvas) `:64` | panel window, top right, bottom right when the stats are top right |
| Held picture | `HeldPicture.kt:25-155` | full-screen panel window with an `ImageView` on black, placed by `NativeBridge.pictureRect` (`:97-116`), fades in `FADE_MS` 120 (`:146`, `:153`) |
| Touch controls | `touch/TouchLayer.kt` (own window `:195-217`, `FLAG_SPLIT_TOUCH`), `TouchInput.kt` (hit-testing, no Android import), `TouchDraw.kt:37` (`android.graphics.Canvas`), `TouchStore.kt:15`; model `shared/.../touch/TouchModel.kt` | full-screen panel window that takes touches |
| Touch editor | `launcher/screens/TouchScreens.kt`: `TouchControlsPage` `:103`, `TouchEditor` `:241`, `AddControlPopup` `:462` | a page, reached from Controls and from the pause menu's Game settings (`ControlsScreen.kt:894`, `inGame`) |
| On-screen policy | `onscreen/OnScreen.kt:53` (`shows` `:79`, `popupSpot` `:111`); places in `achievements/RaSettings.kt:41-43` | read by `GameOverlay.show` `:215` |

Android-only types in these files: `PauseScreen.Preparing` defaults its hotkey button to `android.view.KeyEvent.KEYCODE_BUTTON_SELECT` (`PauseScreens.kt:135`); `PauseScreens.kt:43` imports `R`; `JoeyToast.kt:5` decodes badges with `BitmapFactory`; `StatsView`, `ChipView`, `TouchDraw` and `HeldPicture` draw with `android.graphics`.

A Linux handheld has one KMS surface and no window system, so none of this can be shown. Port design D3 decided the replacement: "Compose composited over the game picture; no second window exists on the target" (`docs/linux-port-design.md` §4.5, `:643-658`), drawn into an RGBA bitmap that the host uploads as a texture in both renderers' post passes. Item 3 builds that overlay texture in the host; nothing yet draws into it.

## Goal

Over a game on a Linux handheld the user sees and uses the same pause menu, sub-pages, pop-ups, badges, stats, net chip, held picture and touch controls as on Android, from the same shared composables, drawn as one Compose scene into item 3's overlay texture at no cost while nothing is shown. Android draws from the same composables and models.

## Shared core and platform layers

Everything that is drawn over a game, and every rule about what is shown, where, and what a tap on it does, is shared Compose and Kotlin in `shared/src/jvmCommonMain`, used by both platforms. What stays per platform is only how the layers reach the screen: Android keeps one panel window per layer, because SurfaceFlinger composites them and they must not take focus or touches from the game window; Linux draws one Compose scene into item 3's overlay texture, because a KMS handheld has one surface and no window system.

| Piece | Shared core | Android layer | Linux layer | Why platform-specific |
|---|---|---|---|---|
| Pause menu and its cards | `jvmCommonMain` `launcher/ingame/PauseScreens.kt` | `GameOverlay`'s `ComposeView` in `FocusSafeFrame` | `InGameScene` through item 6's popup host | Android window focus vs a windowless scene |
| Pop-ups and challenge badges | `jvmCommonMain` `launcher/ingame/InGamePopups.kt`, `launcher/components/JoeyToast.kt` | two `TYPE_APPLICATION_PANEL` windows | layers in `InGameScene` | window kinds are Android API |
| On-screen policy | `jvmCommonMain` `onscreen/OnScreen.kt` | none | none | nothing platform-specific |
| State behind every layer | `jvmCommonMain` `launcher/ingame/InGameUiModel.kt` (implements item 9's `InGameUi`) | `GameOverlay` hosts it | `InGameScene` hosts it | nothing platform-specific in the model |
| Z-order of the layers | `jvmCommonMain` `launcher/ingame/InGameLayers.kt` | not used (each layer has its own window) | root of `InGameScene` | nothing platform-specific; Android stacks windows instead |
| Touch routing and tap-to-open | `jvmCommonMain` `launcher/ingame/InGameTouch.kt` (section 6) | `dispatchTouchEvent` converts `MotionEvent` after `LidTouch` and forwards | the scene forwards item 5's finger events | `MotionEvent` is Android API |
| Stats panel | `jvmCommonMain` `launcher/ingame/StatsPanel.kt` (Compose `Canvas`) | `StatsOverlay`'s panel window holds a `ComposeView` | layer in the scene | window placement |
| Net chip | `jvmCommonMain` `launcher/ingame/NetChipView.kt` | `NetChip`'s panel window holds a `ComposeView` | layer in the scene | window placement |
| Held picture | `jvmCommonMain` `launcher/ingame/HeldPictureLayer.kt` | `HeldPicture`'s panel window holds a `ComposeView` | layer in the scene | window placement |
| Touch controls | `jvmCommonMain` `touch/TouchPainter.kt`, `TouchControls.kt`, `TouchInput.kt`, `TouchStore.kt` | `TouchLayer`'s touchable window, vibrator | layer in the scene; haptics through item 5's rumble | touch windows and haptics are OS APIs |
| Touch editor | `jvmCommonMain` `launcher/screens/TouchScreens.kt` | none | none | nothing platform-specific |
| Screen reader | `Announcer` interface | TalkBack through `announceForAccessibility` | none (no screen reader on a KMS handheld) | Android accessibility API |
| Pickers from pause pages | page bodies (items 7, 8) | `ActivityResultRegistry` | item 6's file browser | Android activity results |
| Rendering and update policy | none | none (SurfaceFlinger composites) | `:linuxApp` `game/InGameScene.kt`: `ComposeScene`, CPU raster or GL, dirty rectangles, 30 Hz cap, memory rules | only Linux draws into a texture; Android has no use for it |

Shared-core share: an estimate from section 1's table. About 20 files (the composables of `PauseScreens.kt` and `InGamePopups.kt`, `JoeyToast`, `OnScreen`, the three former Canvas drawings, the touch files, `TouchScreens`, `InGameUiModel`, `InGameLayers`, `InGameTouch`) are shared, several thousand lines; the Android layer is the window hosting left in `GameOverlay`, `StatsOverlay`, `NetChip`, `HeldPicture` and `TouchLayer` (a few hundred lines); the Linux layer is `InGameScene` (roughly 400 lines). Roughly 85 to 90% shared.

## Scope

- Moving to `shared/src/jvmCommonMain`: the composables of `PauseScreens.kt` and `InGamePopups.kt`, `JoeyToast.kt` (toast and badge loader), `OnScreen.kt`, the stats panel, the net chip, the held picture, the touch layer's drawing and the touch editor (`TouchScreens.kt`), `TouchInput.kt`, `TouchStore.kt`.
- `InGameUiModel`: the observable state behind every layer, implementing item 9's `InGameUi`.
- The Linux scene (`:linuxApp`): one `ComposeScene` for all layers, z-order, rendering path, update policy, input routing and hit-testing, memory rules.
- Android: what keeps its windows and what moves to the shared composables, and its device check list.

## Not in scope

- What the session does when a row is picked (`PauseActions` implementation), when a pop-up is raised, and the non-UI models (`PauseScreen` data, `InGamePopup`, `PopupQueue`, `InGameUi`): item 9.
- The overlay texture in `vk_post` and `egl_context`, its upload API and the game-mode surface: item 3.
- The popup host without Android windows (`JoeyDialog`, `PopupHost`), back handling, the on-screen keyboard (sign-in, cheat codes): item 6.
- The bodies of the pages the pause menu opens, shared with the library: Game settings tabs and their Linux row table (item 8), Paks and the new-controller card (item 8), Cheats and Achievements pages and Pick where to start (item 7), RetroAchievements sign-in (item 8's RetroAchievements tab, item 12's client). Item 10 hosts them in game.
- Touch events, multi-touch, lid-press filtering and the touchscreen's presence: item 5. The Touch controls settings row: item 8.
- Stats fields measured from the system: item 13. The sampling: item 9.
- The driver trial cards `GpuTry`/`GpuNone`: Android-only (D6).

## Proposed design

### 1. Where each piece goes

| Today (`:app`) | Shared (`jvmCommonMain`) | Stays platform |
|---|---|---|
| `PausePopup`, `SlotGrid`, `SlotCell`, `DisconnectedPopup`, `NetplayPopup`, `PreparingPopup`, `GpuTrialPopup` (`PauseScreens.kt:306-794`) | `launcher/ingame/PauseScreens.kt` (Preparing's default button becomes `PadKey.BUTTON_SELECT`; `R` replaced by typed ids) | none |
| `InGamePopupCard`, `ChallengeBadges` (`InGamePopups.kt:154-248`) | `launcher/ingame/InGamePopups.kt` | none |
| `JoeyToast`, `rememberBadge` (`JoeyToast.kt:64`, `:155`) | `launcher/components/JoeyToast.kt`, badges through item 4's image codec | none |
| `OnScreen.kt` | `onscreen/OnScreen.kt` | none |
| `StatsView` drawing | `launcher/ingame/StatsPanel.kt` (Compose `Canvas`) | Android panel window placement |
| `ChipView` drawing | `launcher/ingame/NetChipView.kt` | Android panel window placement |
| `HeldPicture` image and placement | `launcher/ingame/HeldPictureLayer.kt` | Android panel window |
| `TouchDraw`, `TouchLayer` logic, `TouchInput`, `TouchStore` | `touch/TouchPainter.kt` (`DrawScope`), `touch/TouchControls.kt` (show/hide/fade, controller used, hidden-touch rule from `TouchLayer.kt:115-193`), `touch/TouchInput.kt`, `touch/TouchStore.kt` (over item 4's app dirs) | Android window, vibrator; Linux pointer events |
| `TouchScreens.kt` | `launcher/screens/TouchScreens.kt` | none |
| `GameOverlay` | `launcher/ingame/InGameUiModel.kt` (state, queue timing, tap boxes) | Android: `GameOverlay` keeps windows (section 11); Linux: `InGameScene` |
| `dispatchTouchEvent`'s tap matching, `opensAchievements`, `signsIn` (`MainActivity.kt:3557-3582`), `touchActive` (`:4761`), `TouchLayer.touchedWhileHidden` (`TouchLayer.kt:157`) | `launcher/ingame/InGameTouch.kt` (section 6) | Android: `MotionEvent` conversion after `LidTouch`; Linux: item 5's finger events |
| (none: Android stacks windows) | `launcher/ingame/InGameLayers.kt` (the z-order of section 3) | Linux: the scene's root |

The file moves keep their contents; the only rewrites are the three Canvas drawings, `TouchLayer`'s split, and the touch routing lifted out of `MainActivity.dispatchTouchEvent` into `InGameTouch`.

### 2. InGameUiModel

One object per game session, written on the session thread (item 9), read by the composables:

```kotlin
class InGameUiModel(clock: () -> Long, ticker: Ticker) : InGameUi {
    var screen: PauseScreen?            // pause layer
    var title: String; var saveSlotName: String; var onScreen: OnScreen
    val popup: State<InGamePopup?>       // PopupQueue head; tick through ticker, as GameOverlay.popupTick (:111, :289-293)
    val badges: State<Badges>            // ids, files, timers
    val stats: State<List<StatsRow>?>    // item 9's sampler; null hides
    val netPlayers: State<List<NetPlayer>>; val statsTopRight: Boolean
    val held: State<HeldPicture?>        // image, trim, rect from pictureRect, alpha
    val touch: State<TouchFrame?>        // settings, pressed set, visible
    fun show(p: InGamePopup); fun hide(key: String, waiting: Boolean = false)
    fun setChallengeBadges(ids: List<Int>, files: List<File?>, timers: List<String>)
    fun tapAt(x: Float, y: Float): Tap?  // from the boxes the layers report, as GameOverlay.tapAt (:183-195)
    val anythingShown: State<Boolean>    // drives section 5
}
```

`show` keeps `GameOverlay.show`'s rules (`:215-227`): `OnScreen.shows` filters, `RaSettings` gives Pop-up place and stay time, `OnScreen.popupSpot` moves pop-ups out of the stats corner. `announce` (`:255-274`) becomes an `Announcer` hook: Android keeps TalkBack; Linux has no screen reader on a KMS handheld, so its `Announcer` does nothing and nothing replaces it.

### 3. One scene on Linux

`:linuxApp` `game/InGameScene.kt` holds one `ComposeScene` at panel size (item 1's logical size and density) whose root is `InGameLayers(model, actions)`. `InGameLayers` itself is a plain composable with no platform type, so it lives in `jvmCommonMain` (`launcher/ingame/InGameLayers.kt`) and is tested by the shared render tests, rather than in `:linuxApp`; only the scene that draws it is Linux code:

```
z (bottom to top)   layer                       input
0  game picture     (host, not in the scene)
1  held picture     HeldPictureLayer            none
2  touch controls   TouchControlsLayer          touch (when shown and active)
3  badges, chip, stats  BadgeLayer, NetChipView, StatsPanel   none (taps through tapAt)
4  pop-ups          PopupLayer                  none (taps through tapAt)
5  pause menu and cards  PausePopup in item 6's popup host   pad and touch
```

This is Android's stacking: the held picture and touch windows are added before the pop-up windows, and the pause cards are dialogs above them. The held picture sits under everything because it stands in for the game picture. Placement reuses the composables' own alignment (`Across` in `GameOverlay.kt:305-315`, the stats corner and side bar, the chip's corner); the TV safe area and camera cutout do not exist on a handheld panel and are zero on Linux (docked display: item 13).

### 4. Rendering

Item 3 owns the texture; this item needs from it: `OverlayTarget.size`, `upload(pixels, stride, rect)` (a sub-rectangle), `visible(on)`, `alpha(a)`. Two ways to fill it, chosen by item 1's measurements:

- **CPU raster (the baseline, both renderers).** Skia draws the scene into a raster surface the size of the panel; the dirty rectangle (the union of changed layers' bounds) is uploaded. Port design §4.5 names this the mechanism because Skia cannot draw into parallel-RDP's Vulkan swapchain. At 640x480 a full frame is 1.2 MB.
- **GL (GLideN64 only, if needed).** Skia's GL backend on the game's EGL context draws the scene into an FBO texture the post pass samples, with no upload. Used only if item 1 shows CPU raster plus upload over the frame budget for an open pause page or for pop-ups during play on the ARC-S. Vulkan devices keep CPU raster.

The decision rule is recorded in `InGameScene` as a constant per renderer, with item 1's numbers in its comment. Both paths keep the same update policy.

### 5. Update policy

- **Nothing shown** (`anythingShown` false): no composition, no rendering, `visible(false)`, so the post pass skips the overlay. A game with no pop-up costs nothing.
- **Paused, a card or page up**: the game is paused under it (item 9 pauses on `openMenu`, `MainActivity.kt:3526-3546`), so the scene renders only when Compose has invalidated it (input, focus moves, state change) and uploads only when the pixels changed; Compose's frame clock runs only while an animation runs (focus scrolls use `withFrameNanos`, `JoeyDialog.kt:400`).
- **Running, layers 1-4 up**: at most 30 renders a second, and only on a change: a pop-up shown, hidden or changed (volume bar, rewind), stats rows every 500 ms (`StatsOverlay.kt:97`), the chip when its text changes (polled every 250 ms by item 9), timers when their text changes, the held picture's fade (120 ms). Each render uploads only its dirty rectangle.
- The host composites the last uploaded texture every frame it presents; the scene is never in the game's frame loop.

### 6. Input routing and hit-testing

- **Pad.** While `screen != null` every pad event goes to the scene through item 6's input translator, and the game gets none: on Android the card's window takes the keys and the activity never sees them (`PauseScreens.kt:702-704`), and `openMenu` lets go of every held button first (`MainActivity.kt:3533-3545`). The Preparing card's own hotkey-button + Start check works the same way (`PauseScreens.kt:705-709`). With no screen, pad events go to item 9's `HotkeyInput`.
- **Touch** (only when item 5 reports a touchscreen, item 4's capability): with a screen up, touches go to the scene. Otherwise each finger goes to `TouchInput` when touch controls are shown and active (`touchActive`, `MainActivity.kt:4761`); a finger on no control, or any touch with controls hidden, is an empty tap checked against `model.tapAt` (badges, timer, pop-ups), which opens Achievements or Sign-in exactly as `dispatchTouchEvent` does (`MainActivity.kt:3557-3573`, `opensAchievements` `:3575`). A touch while the controls are hidden shows them and goes no further (`TouchLayer.touchedWhileHidden` `:157`).
- **One touch router for both platforms.** The decisions in the bullet above are made once, in `InGameTouch` (`jvmCommonMain`, `launcher/ingame/InGameTouch.kt`), instead of a Linux copy of `dispatchTouchEvent`: it takes platform-neutral finger events (pointer id, down, move, up or cancel, x and y in panel pixels), reads `screen` and `touchActive` from the model, and holds the down and up matching on one tap (`MainActivity.kt:3561-3569`), `opensAchievements` and `signsIn` (`:3575-3582`), the hidden-controls rule and the hand-off to `TouchInput`; it calls item 9's session to open Achievements or Sign-in (`openAchievementsAt`, `:3584`). Android's `dispatchTouchEvent` keeps only the `LidTouch` filter (`:3558`) and the `MotionEvent` conversion, and passes on what `InGameTouch` does not take; Android's touch window still receives its own fingers (`FLAG_SPLIT_TOUCH`) and gives them to the shared `TouchInput`, so `InGameTouch`'s hand-off to `TouchInput` is used where one scene receives every finger (Linux). `GameOverlay.Tap` becomes `InGameUiModel.Tap`. This changes the design from Linux-only routing in `InGameScene` to shared routing that Android calls too.
- Layers 1, 3 and 4 have no pointer input in the scene, as their Android windows are `FLAG_NOT_TOUCHABLE`; their bounds are reported by `onGloballyPositioned` as today (`GameOverlay.kt:144`, `:163`).
- Multi-touch: `TouchInput` already holds any number of fingers by pointer id (`TouchInput.kt:6-10`); item 5 gives SDL finger ids.

### 7. Memory on the 1 GB ARC-S

- The scene, its raster surface and the texture are made on first show, not at game start (Android makes its views in `GameOverlay`'s constructor; Linux does not need to).
- When nothing has been shown for 5 s, the raster surface is freed and the texture released (`visible(false)` and item 3's free); when the pause menu closes and nothing else is shown, the scene is disposed. This is the rule thimsy-os #142 set for its ImGui screens (create on first show, free on close); its document is not in the linux-next clone read for this item.
- Slot pictures are decoded at half size as today (`decodePicture(it, 2)`, `MainActivity.kt:3664`) and dropped when the picker closes; badge pictures go through one bounded cache shared with the Achievements page.
- Large pages (Game settings, Achievements, Cheats) compose only while open.
- The game-mode process stays within item 1's measured game-mode budget (port design §4.5 provisional target: JVM resident at most 250 MB beside host and core) with the pause menu open; device check 10 measures it.

### 8. Pause menu and its pages on Linux

Menu rows, in Android's order (`PauseScreens.kt:400-455`):

| Row | Linux |
|---|---|
| Resume | same |
| Save state (slot) / Load state | same; locked in Hardcore; greyed in a room |
| Game settings | same page; rows with no Linux backend hidden by item 8's table |
| Paks | same |
| Cheats | same; locked in Hardcore; greyed in a room |
| Hardcore | when RetroAchievements offers it (item 12) |
| Achievements | when the game has a set (`RaBridge.gameInfo`, `PauseScreens.kt:446`; through item 9's `RaInGame`) |
| Reset | same; greyed in a room |
| Quit to library / Quit and exit, or Leave the room | same labels (`QuitTo`); rooms follow `CoreFeatures.netplay`: Leave the room shows with joey64-core (plan open question 4), never on the stock-core fallback build |

Cards and pages (`PauseScreen` subtypes): Picker and SlotGrid (`:71`, `:492`), Restart now/later, Hardcore and fresh variants (`:88`, `:461-485`), HardcoreOn (`:138`, `:339-350`), GameSettings (`:86`, `InGameGameSettings` `GameSettingsScreen.kt:79`), Paks (`:78`, `PaksPopup.kt:73`), Cheats (`:84`, `CheatsScreen.kt:112`), Achievements (`:83`, `AchievementsScreen.kt:145`), SignIn (`:92`, `RaTab.kt:342`, text through item 6's keyboard), Disconnected (`:97`, `:607`), NewPad (`:101`, `NewControllerPopup.kt:45`), NoSpace (`:103`, `:357-365`), PickStart (`:109`, `LibraryScreen.kt:747`), NetPaused, NetOutOfStep, NetLeft (`:115-119`, `:759`), Preparing (`:135`, `:700`): all shown on Linux as on Android. GpuTry and GpuNone (`:125-128`) stay in the shared file because they are pure UI, and Linux never shows them (D6); a host test holds that.

Pickers opened from pause pages (Your own image, Choose a file for a Transfer Pak) use item 6's folder and file browser on Linux instead of `GameOverlay.results`.

### 9. Pop-ups and badges

`PopupLayer` shows `model.popup` with `InGamePopupCard` at Pop-up place; `BadgeLayer` shows `ChallengeBadges` at Badge place. Themes: pop-ups and badges follow Settings › Appearance › Pop-ups, the pause menu follows Theme (`GameOverlay.popupTheme` `:198-199`); on Linux Match system is Dark (port design §3.2). Queue timing is `PopupQueue`'s, ticked by item 9's `Ticker`.

### 10. Stats, chip, held picture, touch controls

- **StatsPanel** draws item 9's rows with the corner and side-bar layouts, text size, panel, line graph and THIS GAME section of `StatsView` (`StatsOverlay.kt:207-421`), from `StatsText`. A field item 13 cannot measure on a device is left out, not shown as zero (port design §3.2: "omitted when unmeasurable").
- **NetChipView**: "P<n> <ms> ms" parts as `ChipView.parts` (`NetChip.kt:74`), top right, bottom right when the stats are top right.
- **HeldPictureLayer**: black, the picture cut by the trim and placed at `pictureRect`'s rectangle (`HeldPicture.kt:97-116`), placed again when display settings change, hidden after two drawn frames (`hideAfterFrames`, `:122-131`) with the 120 ms fade, at most `MAX_MS` 10 s (`:152`). Linux reports "drawn" to item 9 after the first upload that holds it.
- **TouchControlsLayer**: `TouchPainter` draws `TouchModel`'s placed controls (shapes, labels, opacity, pressed state) as `TouchDraw` does; show rules (Always, When no controller, Never), hide after, controller used, haptics through item 5's rumble on player 1's device where one exists, else none. Only where a touchscreen exists: the RG ARC-D has one (thimsy-os `linux/board/rk3566/devices/anbernic-rg-arc-d.json:23-24`, `"present": true`), the ARC-S does not (`anbernic-rg-arc-s.json:23-24`), so on the ARC-S the layer, the Touch controls row (item 8) and the editor never appear.
- **Touch editor**: `TouchEditor` and `AddControlPopup` run unchanged in shared code; in game they open from Game settings › Controls as on Android; drag and pinch come from item 5's multi-touch.

### 11. Android

Android keeps its windows and moves to the shared composables and model:

- `GameOverlay` becomes the Android host of `InGameUiModel`: the same three `ComposeView`s and panel windows (`TYPE_APPLICATION_PANEL`, not focusable or touchable), the same `OverlayOwner`, results registry and TalkBack `Announcer`, each window composing one shared layer. Reason: the windows are what make pop-ups untouchable and unfocusable and let SurfaceFlinger composite them at no cost; a single full-screen `ComposeView` would take focus and touches from the game window.
- `StatsOverlay`, `NetChip` and `HeldPicture` keep their panel windows; their content becomes `ComposeView`s with `StatsPanel`, `NetChipView` and `HeldPictureLayer`, and `TouchLayer` hosts `TouchControlsLayer` in its touchable window. This replaces three Canvas views with Compose on Android (open question 1, decided by Kristopher on 2026-12-21: one drawing for both platforms).
- Moves are done in this order, each device-checked: (1) `OnScreen`, `JoeyToast`, `InGamePopups`, `PauseScreens` composables to shared; (2) `InGameUiModel` behind `GameOverlay`, and `InGameTouch` behind `dispatchTouchEvent`; (3) `TouchInput`, `TouchStore`, `TouchScreens` to shared; (4) the Canvas views to shared Compose.

## Dependencies

- Item 9: `InGameUi`, `PauseActions`, `PauseScreen` data, `InGamePopup`, `PopupQueue`, `Ticker`, the stats sampler and net watcher.
- Item 3: the overlay texture (upload of a rectangle, visible, alpha, free) in both renderers.
- Item 1: the scene runtime on the game-mode thread, density and logical size, and the CPU-raster vs GL measurements.
- Item 6: popup host without windows, input translator, on-screen keyboard, folder and file browser.
- Item 5: pad and touch events, touchscreen presence, rumble for haptics.
- Item 4: image codec (badges, slot pictures, held picture), app dirs (touch store).
- Items 7, 8, 12: the page bodies the pause menu hosts and the RetroAchievements availability.
- Item 13: stats fields.

## Risks

- **Upload cost on the ARC-S.** A full-panel upload per change while a page scrolls may cost frames of a paused game only, but pop-ups during play upload while the game runs. Mitigation: dirty rectangles, the 30 Hz cap, item 1's measurement choosing GL for GLideN64.
- **Focus and key behaviour in a scene with no windows.** Android's cards rely on window focus; item 6's popup host must reproduce it. Device checks walk every card with the pad.
- **Compose instead of Canvas on Android for stats, chip and touch.** Different text rendering may shift the stats panel by a pixel or change its width. Mitigation: `StatsPanel`, `NetChipView` and `TouchPainter` keep `StatsView`'s, `ChipView`'s and `TouchDraw`'s sizes, colours and layout rules, and Android checks 4 and 6 compare each with a screenshot from the build before.
- **Pages from other items.** If item 7 or 8 has not moved a page the menu opens, item 10 cannot show it on Linux; its row is hidden until then and listed in item 14's checklist.

## Testing

### Host

In `shared/src/jvmTest/kotlin/com/joeysretro/joey64/launcher/ingame/` and `touch/`, run by `./gradlew :shared:jvmTest`, using Compose's desktop test rule for rendering tests:

- `InGameUiModelTest`: show/hide/queue rules with a manual clock (stats corner moves pop-ups, same key replaces, until-hidden lets newer show), `tapAt` hits from reported boxes, `anythingShown` false with nothing up.
- `PopupQueueTest` (moved from `app/src/test/.../launcher/ingame/`).
- `PauseMenuRowsTest`: the menu's rows for Casual, Hardcore, a room, no RA set, QuitTo Exit, in Android's order.
- `PauseScreensRenderTest`: each `PauseScreen` subtype composes at 640x480 and 1920x1080 without clipping its last row (the reason for the scroll at `PauseScreens.kt:414-416`).
- `InGameSceneUpdateTest` (in `:linuxApp`'s tests, with a fake `OverlayTarget`): no render or upload with nothing shown; one upload per change while paused; at most 30 renders a second with a volume pop-up repeating; uploads cover only the dirty rectangle; the scene is disposed after close.
- `InputRoutingTest`: pad events to the scene while a screen is up and to the session otherwise; empty taps hit pop-ups and badges; a touch on hidden controls shows them.
- `InGameTouchTest` (shared): a down and an up on the same badge or pop-up opens Achievements, on different ones does nothing; Sign-in expired opens Sign-in; cancel clears the tap; nothing is taken while a screen is up, as `dispatchTouchEvent` does today.
- `TouchInputTest`, `TouchPresetTest` (moved), `TouchPainterTest`: placed controls draw where `Placed` says.
- `NoGpuTrialOnLinuxTest`: Linux session code never constructs `GpuTry` or `GpuNone`.

### Device

Linux (RG ARC-D and ARC-S, thimsy-os):

1. Back (the pause menu button) opens the menu over the paused game; every row works with the pad; B resumes.
2. Save state and Load state pickers show slot pictures and dates; Undo rows work.
3. Game settings opens over the game; a live change applies on Resume; an at-start change shows Restart now/Later.
4. Cheats, Paks, Achievements (with a signed-in account), Sign-in with the on-screen keyboard.
5. Pop-ups: Slot saved, volume, fast-forward chip, Paused; Pop-up place and stay time from Settings; out of the stats corner.
6. Stats Simple, Full, Custom in each corner and the side bar; frame rate of a running game with the stats on stays within 1% of off.
7. Continue: the held picture shows, then the game takes over with no jump.
8. ARC-D: touch controls show, play, hide after the set time, come back on touch; a tap on an achievement pop-up opens Achievements; the editor moves and resizes a control.
9. ARC-S: no touch layer, no Touch controls row.
10. Overlay cost: with nothing shown, the game's frame time equals a build with the overlay off; game-mode process memory with the pause menu open stays within item 1's budget.

Android check list (an Adreno device, Thor or Odin 2 Portal, and a Mali device), run when a device is at hand, ideally after each step of section 11 (CI is what gates the merge, plan open question 5):

1. Pause menu, every card and page, with pad and with touch; Back and B behave as before.
2. Pop-ups and badges at each place; they cannot be touched or focused; a tap on one opens Achievements.
3. TalkBack on: each pop-up is read once.
4. Stats overlay in each corner and the side bar; net chip in a room; each matches a screenshot from the build before the change (now drawn by `StatsPanel` and `NetChipView`), with no text cut off and the side bar's width unchanged.
5. Continue: the held picture still fades into the game.
6. Touch controls on a phone: multi-touch, slide between buttons, hide after, editor from Controls and from the pause menu; the controls (now drawn by `TouchPainter`) match a screenshot from the build before in shape, label, opacity and pressed state.
7. Picking Your own image from the pause menu's Picture panel still returns to the page.

## Acceptance criteria

- [ ] The composables of `PauseScreens.kt` and `InGamePopups.kt`, `JoeyToast`, `OnScreen`, `TouchInput`, `TouchStore`, `TouchScreens` and the stats, chip, held picture and touch drawings are in `jvmCommonMain` with no `android.*` import.
- [ ] `InGameUiModel` implements item 9's `InGameUi`; Android's `GameOverlay` and Linux's `InGameScene` both host it.
- [ ] `InGameLayers` and `InGameTouch` are in `jvmCommonMain`; Android's `dispatchTouchEvent` keeps only the lid filter and the event conversion.
- [ ] Linux shows every layer through item 3's overlay texture in the z-order of section 3, with no render and no upload while nothing is shown.
- [ ] Pad input goes to the scene only while a screen is up; touch reaches the touch controls only on a device with a touchscreen.
- [ ] Host tests above pass; Linux device checks 1-10 pass (8 on the ARC-D, 9 on the ARC-S); CI passes on the PR; the Android check list's results are recorded when it has been run (plan open question 5).

## Success criteria

- A user moving between an Android device and a Linux handheld finds the same menu, pages, pop-ups and stats over the game, driven by the same pad buttons.
- Pop-ups and stats during play do not change the game's frame rate measurably on the ARC-S.
- A change to an in-game screen is made once and shows on both platforms.

## Open questions

1. **Android's Canvas-drawn views.** Decided by Kristopher on 2026-12-21: (a), the stats panel, net chip and touch controls are drawn by the shared Compose code on both platforms, one drawing for both, checked by Android checks 4 and 6 (Kristopher's rule of 2026-12-21: keep reusable code in a shared core). The option not taken was (b), Android keeping `StatsView`, `ChipView` and `TouchDraw` and Linux getting Compose versions written to match.
2. **Android device checks before merge** (the plan's open question 5, as it applies here). Decided by Kristopher on 2026-12-21 for the whole plan: (b), CI is enough; the PR leaves draft once CI passes, and the Android check list is run when a device is at hand. The option not taken was (a), draft until the list passes on the two named devices after each step.
