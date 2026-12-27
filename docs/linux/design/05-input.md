# Input: pads, keyboard and touch on Linux

> Design only. Item 5 of 15 in the Linux port stack (docs/linux/design/00-plan.md). No code in this PR.

## Problem

Every input path in Joey64 is Android's: `InputDevice` for identity and capabilities, `KeyEvent` and `MotionEvent` for events, Android's framework for key repeat, stick-to-D-pad and touch mode. PR 1 fixed the codes shared code speaks: Android's `KeyEvent`/`MotionEvent` numbers, "each shell translates its own events into these codes" (`shared/src/commonMain/kotlin/com/joeysretro/joey64/platform/PadKeys.kt:3-7`). The controls files persist those numbers, so they are the same files on both platforms; what differs is identity.

What exists on Android (`app/src/main/java/com/joeysretro/joey64/` unless a path says otherwise):

| Piece | Where | Android coupling |
|---|---|---|
| Pad identity and the stored bindings | `InputDevice.getDescriptor()` names a pad; the bindings kept with it are a player's `DeviceChoice.Pad(descriptor, name)` (`shared/.../controls/ControlsModel.kt:104-111`, written as `{"kind":"pad","descriptor","name"}` `:213-215`, read `:249-253`), `controls/seen.txt`, one descriptor a line (`shared/.../controls/ControlsStore.kt:37-68`), and stick calibration keyed by descriptor in `shared_prefs/sticks.xml` (`Controllers.kt:177-205`, `MainActivity.kt:5231-5238`). These bindings are not designed here (§5) | `InputDevice.getDescriptor()` |
| Which devices are pads, built in, stickless; Auto map setup | `controls/PadDevices.kt:16-163` (`isPad` `:35-37`, `isBuiltIn` `:41-42`, built-in IDs `:18-30`, `noSticks` `:50-51`, `autoSetup` `:143-151`) | `InputDevice` |
| Face-code profiles and Xbox/Nintendo toggles | `Controllers.kt:38-56` (by vendor/product), `toggleXbox` reads `Settings.System` (`:66-75`, the read at `:71`), `faceKey` (`:84-94`) | `Settings.System`, `KeyEvent` |
| New controller card rules | `controls/NewPads.kt:10-46` (settle 400 ms, `:17`) | `InputDevice` |
| Player assignment in game | `MainActivity.kt`: `playerFor` `:4841`, `claimFreePlayer` `:4868`, `padGone` `:4972`, `ownerOf` `:5002`, `padBack` `:5014`, `padConnected` `:5061`, `connectAtStart` `:5082`; hotplug listener `:4962-4970` | `InputManager`, `InputDevice` |
| Analog triggers as L2/R2 | `controls/TriggerKeys.kt:15-61` (pure core), `:69-88` (window callback) | `KeyEvent` constants, `Window.Callback` |
| Remap capture | `controls/AxisPicker.kt:21-78`, `AxisRest` `:87-105`; `launcher/controls/PadCapture.kt:25-78`, `StickWatch` `:85-106`, `CaptureInput` `:115-153` | `KeyEvent`, `MotionEvent`, dialog windows |
| Lid touch filter | `controls/LidTouch.kt:29-40` (pure rule), `:43-79` (MotionEvent glue) | `MotionEvent` |
| Launcher key layer | `launcher/controls/Controls.kt`: intents `:43-53`, A/Select to DPAD centre on release and B to Back `:62-67`, `ControlBus` `:75-145`, `KeyNormaliser` `:163-235` (L2/R2 hold repeat 400 ms then every 160 ms, `:228-229`, on an Android `Handler`, `:169`) | `KeyEvent`, `Handler` |
| Wiring | `LauncherActivity.kt:95-98` (normaliser with leave-touch-mode), `:106-110` (lid filter), `:230` (trigger callback); `JoeyDialog.kt:263-266` (popups); `MainActivity.kt:5328`, `:5417`, `:3557` (game key, motion and touch) | Activity and window callbacks |
| Rumble | `MainActivity.kt:457-519`: per player, own pad's vibrator, else the device's for the built-in player, 10 s one-shots cancelled when the motor stops, amplitude from Rumble strength | `Vibrator`, `VibratorManager` |
| Key names | `InputNames.platformName` (`shared/.../controls/InputNames.kt:16`) set to `KeyEvent::keyCodeToString` (`JLog.kt:25`) | `KeyEvent` |

Android's framework also does work Joey64 relies on and never sees: key repeat for a held key, focus moves from a stick or hat (the remap popup notes that "stick moves ... no longer move focus; a hat D-pad still does" once it takes them, `PadCapture.kt:80-83`), and leaving touch mode. On Linux there is no framework: nothing reads a pad, nothing repeats, nothing knows which pad is which, and the JVM stubs `rememberKeySender` and `rememberLeaveTouchMode` do nothing (`shared/src/jvmMain/.../launcher/components/PlatformUiJvm.kt:23, 26`).

The first Linux devices (thimsy-os on the RG ARC-D and ARC-S) present input this way, read from thimsy-os linux-next `6355ac2`: the built-in pad and any merged pad is one virtual device, "Thimsy Gamepad" (bus virtual, vendor 0x5448, product 0x0001; `linux/src/thimsy-padd/README.md:3-4`), with gamepad.rst codes, sticks on `ABS_X/Y` and `ABS_RX/RY`, triggers on `ABS_Z/ABS_RZ` (`src/core/Mappings.cpp:85-90`), ABXY Swap already applied (`README.md:12-14`) and force feedback routed to the vibrator (`:61-62`); each external pad is a mirror that keeps its own name, bus, vendor, product and version (`src/io/UinputSink.cpp:104-110`); hotkey presses arrive as keys on a virtual keyboard, "Thimsy Keys" (`src/core/PadSpec.h:29`).

## Goal

On a Linux handheld the built-in pad works with no setup; external pads, keyboards and the touchscreen work as on Android; every code that reaches shared code is the number Android would have produced for the same kernel event, so a mapping in the controls files means the same buttons on both platforms (D10); each device is reported with the facts a controller binding needs (identity, name, IDs, class, connect and disconnect); and the launcher's input behaviour (repeat, stick navigation, A on release, B as Back, L2/R2 paging) is one shared implementation, tested with synthetic events, used by both platforms.

## Shared core and platform layers

Everything that decides what an input means is shared: the event types, the pad rules and profiles, player assignment, rumble routing, the trigger and lid rules, remap capture and the launcher's input stages. Controller binding (which pad each player uses, and what is kept about pads for that) is not designed here (§5). What stays in a platform layer is only what reads an operating-system input API: on Android the framework's `InputDevice`, `KeyEvent`, `MotionEvent`, `Vibrator` and window callbacks, wrapped by thin adapters; on Linux the kernel's `/dev/input` nodes, which also means Linux must reproduce the work Android's input framework does before an app sees an event (classifying and merging devices, key layout translation, touch decoding). Choosing the kernel and Android's key layout tables over SDL2's GameController (open question 1) is what lets the Auto-map tables and face-button profiles stay shared as written.

| Piece | Shared core | Android layer | Linux layer | Why platform-specific |
|---|---|---|---|---|
| Event types (`PadKeyEvent`, `PadMotionEvent`, `PointerEvent`) | `shared/src/commonMain/.../platform/InputEvents.kt` | adapter from `KeyEvent`/`MotionEvent` | built by the evdev reader | Android's events are framework objects; Linux has raw kernel events |
| Event source, hotplug | none | Android's input framework (window callbacks, `InputManager`) | `linuxApp/src/main/native/evdev_input.c` (epoll, inotify), `linuxApp/.../input/EvdevDevices.kt` | reading device nodes or framework callbacks is an OS API |
| Classification, merging, device ids | none | the framework (`InputDevice.getSources`, `getId`) | `EvdevDevices.kt` | Android's input reader does it before Joey64 sees a device; Linux has no framework |
| Device identity string | none (reported to callers; how it is stored is the controller binding work's, §5) | `InputDevice.getDescriptor()` | `sdl:` identity in `EvdevDevices.kt` | the value comes from each OS |
| Kernel code to Android code | none | the framework's key layout files | `linuxApp/.../input/KeyLayouts.kt`, generated from AOSP's `.kl` files | Android translates in its input reader; Linux must reproduce it |
| Connected pads list | `jvmCommonMain/.../controls/ConnectedPads.kt` | one `InputDeviceListener` adapter | fed by the registry | device-change listeners are an OS API |
| Pad rules, face profiles, new-pad card rules, Auto map | `controls/PadRules.kt`, `PadProfiles.kt`, `NewPads.kt` (moved), `AutoMap.kt` (already shared) | `InputDevice` to `PadInfo` adapter | registry to `PadInfo` | only where the device description comes from |
| Xbox/Nintendo toggle | `LayoutToggle` seam, used by `PadProfiles` | `Settings.System` read | answers false | an Android system setting; a Linux firmware swaps before Joey64 |
| Player assignment | `controls/PadRoster.kt` | none (item 9 wires `MainActivity`) | none | nothing platform-specific |
| Rumble routing | `controls/RumbleRouter.kt` | `Vibrators` over `Vibrator`/`VibratorManager` | `Vibrators` over `EVIOCSFF` | motor APIs |
| Trigger keys, lid touch, axis picker, capture logic | `TriggerKeys` core, `LidTouch` rule, `AxisPicker`/`AxisRest`, `PadCaptureLogic.kt` | window-callback glue (`TriggerKeys.kt:69-88`, `LidTouch.kt:43-79`) | none (run as `UiInput` stages) | Android window callbacks |
| Launcher input stages | `launcher/controls/UiInput.kt`, `Controls.kt`, `KeyNormaliser` over a `Scheduler` | adapter that drops the framework's repeated keys and consumes stick and hat motion, so the shared stages do both (open question 2, decided); timing hook from `ViewConfiguration` | shell clock as `Scheduler`, pinned timing | where the events and the timing come from; Android's framework repeats keys and moves focus from sticks unless the adapter stops it |
| Touch | `PointerEvent`, `LidTouch` rule | `MotionEvent` adapter | `linuxApp/.../input/TouchDecoder.kt` | protocol B decoding is a kernel format |
| Key names | `InputNames` | `KeyEvent::keyCodeToString` | generated `KEYCODE_*` name table | Android's names are a framework call |

Shared-core share (an estimate from this design's file list): about 2,000 lines in about 16 shared files (about 1,400 moved from `:app`: `PadDevices` 163, `Controllers` 206, `NewPads` 46, `TriggerKeys` 89, `LidTouch` 90, `AxisPicker` 105, `PadCapture` 153, `Controls.kt` 235, and about 320 of `MainActivity`'s assignment and rumble code; plus about 600 new), against about 300 lines of Android adapters and about 1,800 lines of Linux reader, classifier, identity, translation, touch and rumble code, not counting the generated layout table. Roughly half shared, a tenth Android, two fifths Linux; the Linux share is large because Linux has no input framework to lean on.

## Scope

- The Linux input source: device discovery, classification, hotplug, merging nodes of one physical device, events, rumble, touch, keyboard, in `:linuxApp`.
- Translation of Linux events into Android key and axis codes.
- The Linux device identity string and the other device facts (name, IDs, classification, connect and disconnect events) that the separate controller binding work can use (§5).
- Shared logic moved out of Android types: pad rules (`PadDevices`, `NewPads`, `Controllers`' profiles and the stick calibration rule, not its store), player assignment (`PadRoster`, from `MainActivity`), rumble routing, `TriggerKeys`, `LidTouch`, `AxisPicker`/`AxisRest`, the capture logic of `PadCapture`.
- The shared UI input translator: key repeat, trigger-axis presses, stick and hat to D-pad, `KeyNormaliser` and `ControlBus`, focus-loss release, touch mode.
- The JVM actuals of `rememberKeySender` and `rememberLeaveTouchMode`, and `InputNames.platformName` on Linux.
- The Android changes these moves need, with an Android device check list.

## Not in scope

- Hotkey dispatch, the game screen's key and motion handling, the new-controller and disconnected cards' screens, and wiring `MainActivity`'s game logic onto `PadRoster`: item 9.
- Touch controls' drawing, their input model (`touch/TouchInput.kt`) and the editor: item 10. This item delivers pointer events to it.
- The Controls screens, including the Compose wrappers `CaptureInput` and `StickWatch` around the shared capture logic: item 8. The popup host they hook into: item 6.
- Volume, power and lid switches as system actions: item 13 (this item delivers them as events).
- The window token and back handling: item 6. Text entry and the on-screen keyboard: item 6.
- thimsy-os's emulator definition, hotkey profile and Button Map reader: item 15. No Thimsy name or id appears in Joey64 code.
- Controller binding: which pad each player uses and what is kept about pads for that (each player's `device` in `controls/all.json` and `games/*.json`, `controls/seen.txt`, `shared_prefs/sticks.xml` and the like), on either platform. Kristopher decided on 2026-12-21 that it is a platform-local system setting, not shared between Linux and Android and not on the SD card; separate controller binding work, on its own branch, designs it (§5).

## Proposed design

### 1. Event source: kernel input devices, read directly

Pads, keyboards and touchscreens are read from `/dev/input/event*` by one native reader in `:linuxApp`'s JNI shim (`linuxApp/src/main/native/evdev_input.c`): `epoll` over every open node and an `inotify` watch on `/dev/input`, batching events up to each `SYN_REPORT` and handing batches to the shell thread through a lock-free queue. Capabilities come from `EVIOCGBIT`, `EVIOCGABS`, `EVIOCGID`, `EVIOCGNAME`, `EVIOCGUNIQ`, `EVIOCGPROP`; rumble from `EVIOCSFF`. Joey64 never grabs a device (`EVIOCGRAB`), as an Android app cannot. SDL2 stays the video layer (items 1 and 3); its own input events are drained and ignored, so every key is seen once and from one source.

Why not SDL2's GameController layer, which the port design names (§7.4). Android does not remap pads: it turns kernel codes into key codes through key layout files, and Joey64's tables are written against that. `PadTable` rows keep "Linux button numbers as Android numbers them (Generic.kl)" (`shared/.../controls/AutoMap.kt:171-172`), the face-code profiles describe which kernel code each printed letter sends (`Controllers.kt:25-37`), and `layoutsFor` asks the pad which keys it has (`AutoMap.kt:63-73`). SDL's GameController relabels buttons from its mapping database, and a pad it has no mapping for is not a game controller at all. Reading the kernel and applying Android's rules gives Linux the codes Android gives for the same pad, so Auto map, the profiles and every saved setup mean the same buttons. Rumble through `EVIOCSFF` is what SDL does on Linux underneath. Open question 1 asks Kristopher to confirm this change from the port design.

### 2. Devices: classification, merging, identity

`linuxApp/src/main/kotlin/com/joeysretro/joey64/linux/input/EvdevDevices.kt` keeps the registry. Each node is classified:

| Class | Test (inferred to match Android's `EventHub` sources) | Becomes |
|---|---|---|
| Pad | any key in `BTN_JOYSTICK..BTN_THUMBR` (0x120-0x13e) or `BTN_DPAD_*`, or `ABS_X`+`ABS_Y` without `INPUT_PROP_DIRECT`, `BTN_TOUCH` or relative axes | a pad (`SOURCE_GAMEPAD`/`SOURCE_JOYSTICK`) |
| Keyboard | letter keys `KEY_A..KEY_Z` | a keyboard: plays as player 1, as `playerFor` does for non-pads (`MainActivity.kt:4843-4844`) |
| System keys | only `KEY_POWER`, `KEY_VOLUMEUP/DOWN`, `KEY_SLEEP`, `KEY_HOME`, or `EV_SW` | events for item 13, never a player's |
| Touchscreen | `INPUT_PROP_DIRECT` with `ABS_MT_POSITION_X/Y` | pointer events (§8) |
| Mouse | relative axes | not read on the handheld target (§10) |

**Merging.** Nodes with the same physical parent in sysfs (`/sys/class/input/eventN/device/device`, resolved) and the same bus, vendor, product, version and unique id are one device, with the union of their capabilities; a keyboard node that belongs to a pad sends the pad's keys and plays as the pad's player. This is how a built-in pad that presents as a keyboard plus a gamepad is seen once. Android shows one `InputDevice` for such a pad (inferred: its input reader groups nodes that share a descriptor; not in this repository).

**Device ids** are process-unique integers, never reused, like Android's `InputDevice.getId()`.

**Identity**, the string that plays the part of Android's descriptor: `sdl:` followed by the 32-hex-digit GUID laid out as SDL 2.26 lays it out for Linux devices (bus, CRC-16 of the name, vendor, product, version, little-endian, driver bytes zero), then `/` and the kernel's unique id (`EVIOCGUNIQ`, a Bluetooth address or USB serial, reduced to `[0-9A-Za-z:._-]`, at most 64 characters) when the device has one, then `#2`, `#3` for a second identical device without a unique id, in connection order. Examples: `sdl:06000000485400000100000000000000` (a pad with no unique id) and `sdl:05000000c82d00001930000001000000/e4:17:d8:01:02:03`. The name is reported beside it, as Android's `InputDevice.getName()`. Properties: stable across reconnects and reboots (no port path in it), the same for a pad seen raw or through a mirror that keeps its ids (`UinputSink.cpp:104-110`), and never equal to an Android descriptor (40 hex digits, no prefix). Two identical pads without serial numbers swap if they are plugged in the other order; Android's descriptor has the same limit for such pads (its nonce).

### 3. Translation into Android codes

`linuxApp/.../input/KeyLayouts.kt` is generated by `devtools/gen-keylayouts.py` from AOSP's key layout files, vendored under `devtools/keylayouts/` (Apache-2.0, with its NOTICE): `Generic.kl` and the `Vendor_*_Product_*.kl` files for game controllers. Lookup follows Android's order: vendor, product and version; vendor and product; then `Generic.kl`. That gives every pad button and keyboard key the key code Android would give, and every axis Android's axis.

One addition, for pads Android would only handle through a maker's own layout file: a pad with gamepad buttons and both `ABS_RX` and `ABS_RY` and no vendor file (the kernel's gamepad.rst layout, which Thimsy Gamepad follows, `Mappings.cpp:85-90`) has `ABS_RX/RY` read as `AXIS_Z/RZ` and `ABS_Z/RZ` as `AXIS_LTRIGGER/RTRIGGER`, as AOSP's Xbox layout files do. Without it the right stick would arrive as `AXIS_RX/RY`, which Joey64 never reads for C buttons (`PlayerInput.kt:100-101` reads X, Y, Z, RZ). A generic HID pad whose buttons are in the joystick range keeps `Generic.kl`'s axes, so `PadTable`'s rows that test `AXIS_RX` (Switch Online N64, `AutoMap.kt:63-73`) still see it.

Axis values follow Android's joystick mapping (inferred from Android's `JoystickInputMapper`): sticks scaled to -1..1 around the range's centre, triggers 0..1, values inside the device's `flat` read 0, hats -1, 0 or 1. Events reach shared code as:

```kotlin
// shared/src/commonMain/.../platform/InputEvents.kt
class PadKeyEvent(val device: Int, val code: Int, val down: Boolean, val repeatCount: Int,
                  val downTime: Long, val time: Long, val scanCode: Int, val canceled: Boolean = false,
                  val fromPad: Boolean = false /* a gamepad or joystick device, as SOURCE_GAMEPAD */)
class PadMotionEvent(val device: Int, val axes: AxisValues /* by PadAxis id */, val time: Long)
class PointerEvent(val action: PointerAction, val actionIndex: Int, val pointers: List<Pointer>, val time: Long)
```

`PadKeyEvent` is the one key event type in shared code on both platforms: item 6's popup and list code reads it through `padEvent()` rather than defining a second one (`fromPad` is the field it needs), and the Android adapter builds it from `KeyEvent`.

`InputNames.platformName` on Linux is a table of AOSP's `KEYCODE_*` names generated with the layouts, so a key Joey64 has no word for reads as it does on Android (`InputNames.kt:77`). Characters from a physical keyboard use AOSP's US layout (`Generic.kcm`); other layouts are not mapped (item 6 owns text entry).

### 4. Pad rules in shared code

The device-independent rules move into `shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/controls/`, over a plain description of a device:

```kotlin
class PadInfo(val id: Int, val identity: String, val name: String, val vendor: Int, val product: Int,
              val external: Boolean, val virtual: Boolean, val pad: Boolean,
              val hasKeys: (IntArray) -> BooleanArray, val axes: Set<Int>, val vibrator: Boolean)
```

- `PadRules.kt` from `PadDevices.kt`: `BUILT_IN_IDS` (`:18-30`) unchanged, `isPad`, `isBuiltIn` (`!external || builtInId && !passedOn`, `:41-42`), `noSticks`, `fixStickless`, `fixToggleFace(Once)`, `face`, `choiceFor`, `matches`, `layouts`, `autoSetup`, `firstSet`. Android builds `PadInfo` from `InputDevice` (`external = isExternal`, `identity = descriptor`, `hasKeys`, `getMotionRange`); Linux from the registry, with `external` true for USB and Bluetooth buses only. So Thimsy Gamepad (bus virtual) and a handheld's platform-bus pad are built in by the same formula; a USB-bus built-in pad is built in through the same ID table as on Android.
- `PadProfiles.kt` from `Controllers.kt`: `Profile`, `KNOWN` (`:38-52`), `profile`, `faceRetroId`, `faceKey`, `faceSeenLine`, and `StickCal`'s rule (`Controllers.kt:177-205`; it already takes its store and key from the caller). Which store and key a calibration is kept under is controller binding work (§5): on Android the caller keeps passing `sticks.xml` and the descriptor as today (`MainActivity.kt:5238`); this item gives Linux no calibration store. The toggle read goes behind a seam, `LayoutToggle.isXbox(settingKey, xboxValue)`: Android reads `Settings.System` as today; Linux answers false, since a Linux firmware applies its own swap before Joey64 sees a code (thimsy-padd's ABXY Swap, `README.md:12-14`). Profiles marked `xboxPosition` by product id still apply on Linux.
- `NewPads.kt` (`cardFor`, `answer`) and `AxisPicker`/`AxisRest` over `PadInfo` and `PadKey` constants; `TriggerKeys` core and `LidTouch`'s rule as they are (both already pure apart from constants).
- `PadCaptureLogic.kt` from `PadCapture.kt:25-78`: `swallowRelease`, `keyInput` (with `faceKey`), `hatInput`, `feed`, `note`, `picker` over the shared events.
- `PadRoster.kt`, the player assignment from `MainActivity`, as decisions without side effects. State: device-to-player map, names, Not now this play, on built-in, left out, on touch, the disconnect queue, unplugged ports, the waiting player, the built-in-for player. Calls: `playerFor(info)` (`:4841`), `claimFreePlayer(info, context)` answering `Player(p)`, `AskCard` or `NoPlayer` (`:4868`), `gone(id)` answering `Nothing`, `Queued` or `Pause(p, name)` (`:4972`), `back(info)` (`:5014`), `connected(info)` (`:5061`), `atStart(pads)` (`:5082`). The context carries what `MainActivity` reads (game loaded, quitting, overlay up, netplay room, cards off at start, ask setting). Whether a pad was seen before and which pad a player's saved choice names are inputs it is given, not values it stores: where they are kept is the controller binding work's (§5). Item 9 makes the game controller call it and shows the cards.
- `ConnectedPads.kt`, the connected-device list as a `StateFlow<List<PadInfo>>` with added and removed events. Android registers one `InputDeviceListener` in its adapter; Linux feeds it from the registry. Today four places register their own listener (`TvPopups.kt:40-49`, `NewControllerPopup.kt:100-114`, `LauncherActivity.kt:140-145, 245` for the input trace, `MainActivity.kt:3137`); the needs-a-controller and new-controller popups read `ConnectedPads` when items 7 and 8 move them, and the game's listener when item 9 moves it, so one shared list serves both platforms in place of a Linux-only device list.
- `RumbleRouter.kt` from `vibratorFor`/`setRumbling` (`MainActivity.kt:480-519`): Off shakes nothing, This device the device's motor, otherwise the player's pads (last used first), then a connected pad matching the player's choice, then the device's motor for the built-in player (or player 1 when none has the built-in controls). Over a `Vibrators` seam: `pad(deviceId)`, `device()`, each with `hasAmplitudeControl`, `vibrate(ms, amplitude)` and `cancel()`.

The Android adapters (`InputDevice` to `PadInfo`, `Settings.System` toggle, `Vibrator`) stay in `app`; `PadDevices`, `Controllers` and `NewPads` keep their names as thin wrappers until their callers move.

### 5. Controller binding (not in this design)

Kristopher decided on 2026-12-21: "The controller binding should not be shared between Linux and Android. Some of the system settings don't live on the SD card, and that should be one of them. So let's not account for it in the design." and "The work going on in the controller binding branch, leave it alone."

Controller binding is which pad each player uses and what is kept about pads for that: on Android each player's `device` in `controls/all.json` and `controls/games/*.json` (`ControlsModel.kt:104-111`, `:213-215`), `controls/seen.txt` (`ControlsStore.kt:37-68`), the stick calibration in `shared_prefs/sticks.xml` (`MainActivity.kt:5238`) and the like. It is a platform-local system setting: each platform keeps its own in its own app storage, off the SD card and the data folder, and neither platform reads the other's. Separate controller binding work, on its own branch, designs it, including which files and keys count as bindings and how they are kept out of what travels on the card. This design does not design it: no per-platform values for bindings, no reading of Android's bindings on Linux, and no Linux storage for them.

What this item provides is the device facts that work can use, without deciding how they are stored: each device's identity string (§2), name, vendor, product and version, bus, built-in or external and pad, keyboard or touchscreen class (§2, §4's `PadInfo`), and connect and disconnect events (§7, `ConnectedPads`). The mappings in the controls files (buttons, D-pad and C, stick, dead zone, feel, Tap to hold, macros, turbo, rumble settings, the hold for C) stay shared keys and mean the same buttons on both platforms, because both platforms hand shared code Android's codes (§3).

### 6. The shared UI input translator

`shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/launcher/controls/`: `Controls.kt` (`Control`, `Controls`, `ControlBus`) moves as it is; `KeyNormaliser` moves over `PadKeyEvent` with an injected `Scheduler` (shell clock) in place of `Handler`; a new `UiInput.kt` puts the stages Android's framework runs in front of it. In order, each stage as on Android:

1. **Capture hooks.** A popup capturing input (remap, stick feel) sees key and motion events first and may consume them, as a dialog window's callback does (`PadCapture.kt:115-153`). Item 8's composables register through `InputHooks`.
2. **Triggers as keys.** `TriggerKeys` turns analog-only triggers into L2/R2 presses and drops the key that follows its axis (`TriggerKeys.kt:69-88`).
3. **Key repeat.** A held key repeats with `repeatCount` 1, 2, ...; only the most recent key held repeats, as Android's input dispatcher does. Timing: Android's key repeat starts after the long-press timeout and repeats every 50 ms (inferred from `ViewConfiguration`; 400 ms is the current default). The stage takes both from a timing hook, `RepeatTiming { val firstMs: Long; val everyMs: Long }`: on Android `ViewConfiguration.getKeyRepeatTimeout()` and `getKeyRepeatDelay()` (API 28, under `minSdk` 29), so a user's accessibility touch-and-hold setting still counts; on Linux the pinned values. The first implementation step measures the framework's own repeat on two Android devices with `InputTrace` (`launcher/InputTrace.kt`), checks that the hook's values match it, and pins the Linux values in a test.
4. **Stick and hat to D-pad.** Motion no stage consumed becomes D-pad key presses: a stick past half its reach or a hat in a direction presses that D-pad key, which repeats at the same timing while held and releases on return (inferred from Android's synthetic joystick handling in `ViewRootImpl`; behaviour named in `PadCapture.kt:80-83`).
5. **`KeyNormaliser`** as today (`Controls.kt:163-235`): a capture's swallowed release first; a gamepad press leaves touch mode before A's release acts; A and Select become DPAD centre on a release whose press was seen; B becomes Back; Start, X, Y, L1, R1, L2, R2 become `Control`s on the bus with the L2/R2 hold repeat; unknown pad buttons logged once. Escape from a keyboard is Back, Android's fallback for it (inferred from AOSP's `Generic.kcm`). The TV remote branch stays Android's; Linux passes `tv = false`.
6. **Out to the scene**: Compose key events into item 1's scene; `rememberKeySender` injects a press here, and `rememberLeaveTouchMode` switches the scene's input mode to keyboard.

**Focus loss.** When the shell loses input (DRM master lost, suspend, the re-exec into game mode of item 3), every held key gets an up with `canceled = true` and every axis returns to 0, as Android cancels held keys when a window loses focus (inferred). A key already down when a node is opened sends no down (only its later up, which `KeyNormaliser` ignores, `Controls.kt:150-152`). Focus placement and restore are already shared (`Focus.kt`: `landFocus` `:126`, `initialFocus` `:157`, `PressedFocus` `:193`) and need only these events.

On Android the same translator replaces `KeyNormaliser`'s Android form and the trigger callback in `LauncherActivity` and `JoeyDialog`, and runs every stage, 3 and 4 included (open question 2, decided by Kristopher on 2026-12-21), so one tested implementation drives both platforms. The Android adapter drops the framework's repeated key events (`repeatCount > 0`) before they reach stage 1, and consumes joystick and hat motion in `dispatchGenericMotionEvent` (returning true) before the framework turns it into focus moves; stage 4 then makes the D-pad presses from that motion. The repeat timing comes from the `RepeatTiming` hook above, so Android's delays are the ones the framework used.

### 7. Hotplug

`inotify` on `/dev/input` (create, attribute change, delete). A new node is opened when readable (retrying up to 1 s while the device manager sets permissions), classified, merged, and announced after the same 400 ms settle Android uses for AYN's short-lived copies (`NewPads.kt:17`, `MainActivity.kt:4963-4967`). The nodes there at the start are no hotplug: the reader hands them over in its first look and says so (`InputAction.Listed`), and they are announced at once, so a game asks which controllers are missing only when it knows which are here. A read error `ENODEV` or a delete closes the node at once and announces removal immediately, as `onInputDeviceRemoved` does. Each announcement is logged with the device's identity, name, bus, vendor, product, version and class, as Android's pad line names a pad (`Controllers.kt:103-138`). A device announced while a game runs reaches `PadRoster.connected` (item 9 shows the card); one removed reaches `PadRoster.gone`.

### 8. Touch

Touchscreens use the multi-touch protocol B (`ABS_MT_SLOT`, `ABS_MT_TRACKING_ID`, positions). `TouchDecoder.kt` turns slots into Android's action sequence (`DOWN`, `POINTER_DOWN`, `MOVE`, `POINTER_UP`, `UP`, `CANCEL`) with stable pointer ids, scales positions from the axis ranges to panel pixels, then applies the display transform item 1 exposes (panel rotation 0, 90, 180 or 270 and the scale into the scene), so a touch lands where the picture is drawn in any rotation. The lid rule (`LidTouch.kt:29-40`) runs first, as on Android (`LauncherActivity.kt:106-110`): three pointers on one spot within 20 ms cancel the gesture. Pointer events go to the scene (taps, scrolling, the touch-mode switch) and to item 10's touch controls. Touch pressure and size are not used by Joey64 and are not read.

### 9. Rumble

Linux `Vibrators`: `pad(deviceId)` is the device's own `FF_RUMBLE` (upload one rumble effect with `EVIOCSFF`, strong and weak magnitude from the strength, length 10 s as Android's one-shot, play and stop with `EV_FF` writes, erase on cancel); `device()` is the built-in pad's `FF_RUMBLE` when it has one, else none, and rumble is then silently absent (port design §7.4). `hasAmplitudeControl` is true for `FF_RUMBLE`, which always takes a magnitude. Thimsy Gamepad's force feedback reaches the device's motor (`README.md:61-62`), so "This device" works on the ARC without Joey64 knowing why.

### 10. Keyboard and mouse

A keyboard is a device like any other: its keys arrive translated by `Generic.kl` (arrows are D-pad keys, Enter is Enter, function keys F1-F12 are `KEYCODE_F1`-`F12`), play as player 1 when no pad owns the node, navigate the launcher, and reach hotkeys (item 9), which is how thimsy-os's hotkey keys (Thimsy Keys) reach Joey64. Mice are not read on the handheld target: Joey64 draws no pointer, and the N64 Mouse is the core's stick mode, started with `N64_MOUSE=1` and moved by the stick (`MainActivity.kt:3051-3056`: "the stick moves it"), so no pointer capture is needed. The parity checklist (item 14) lists mice as "Linux way".

### 11. Android changes in this item

Moves and adapters, and one change of who does the work, with the behaviour kept:

1. `PadDevices`, `Controllers` (minus the `Settings.System` read), `NewPads`, `TriggerKeys` core, `LidTouch` rule, `AxisPicker`/`AxisRest`, `PadCapture`'s logic, `Controls.kt` and `KeyNormaliser` to shared code; Android adapters for `InputDevice`, `KeyEvent`, `MotionEvent`, `Handler`, `Vibrator`.
2. `LauncherActivity`, `JoeyDialog` and `MainActivity` call the shared code through the adapters. `MainActivity`'s assignment code moves onto `PadRoster` in item 9, not here.
3. Key repeat and stick and hat navigation in the launcher and popups move from Android's framework to the shared stages 3 and 4 (§6): the adapter drops repeated key events and consumes stick and hat motion, and `RepeatTiming` reads `ViewConfiguration`. A1 compares `InputTrace` logs before and after on each Android device.

## Dependencies

- PR 1: `PadKey`/`PadAxis`, the controls model and store, `InputNames`.
- Item 1: `:linuxApp`, its JNI shim, the shell thread and clock, the scene's key, pointer and input-mode entry points, and the display transform.
- Item 4: `Platform.install`, which sets `InputNames.platformName` (04 §1).
- Items that use this: 6 (popup hooks, text entry, `PadKeyEvent`), 7 (`ConnectedPads` for the needs-a-controller popup), 8 (Controls screens and capture composables), 9 (game input and `PadRoster`), 10 (touch controls), 13 (system keys, lid switch), 14 (`/dev/input` access in the capability probe).
- thimsy-os facts for the device checks: Thimsy Gamepad and its mirrors (`thimsy-padd/README.md:3-4, 12-14, 61-62`; `UinputSink.cpp:104-110`; `Mappings.cpp:85-90`), Thimsy Keys (`PadSpec.h:29`).

## Risks

- **Permissions.** Reading `/dev/input` needs root or the `input` group. A firmware that runs games as an unprivileged user without it gets no pads. Mitigation: item 14's probe names the missing access; the start screen says so instead of showing a launcher nothing can move.
- **Vendor layout gaps.** A pad whose Android behaviour comes from a maker's own layout file (not in AOSP) may differ on Linux. Mitigation: the existing "Pad face:" first-press log line and pad details (`Controllers.kt:103-138`) name the pad and its kernel codes, so a profile or layout entry can be added from one log, as on Android.
- **A virtual pad that declares sticks the device lacks** (Thimsy Gamepad always declares both, `README.md`, "Merge Controllers") is not seen as stickless, so a stickless device gets the stick setup. The stickless setup stays one choice away in Controls. Item 15 can ask the firmware for the true capabilities.
- **Input latency.** Events cross a native thread and a queue to the shell thread. Mitigation: the shell wakes on input, not only on the frame clock; item 9's latency check (`inputLat`) is run on the ARC against Android on comparable hardware.
- **Repeat timing differs from Android's** on a given device. Mitigation: measured values pinned in a test (§6, stage 3).
- **Android's navigation feel changes** now that the shared stages repeat keys and move focus from sticks there too (open question 2, decided). Mitigation: Android's timing comes from `ViewConfiguration` through `RepeatTiming`, and A1's `InputTrace` comparison before and after on each Android device shows any difference in delay, rate or which key repeats.
- **Touch panels mounted at another rotation than the display** report swapped axes. The kernel's touchscreen properties normally correct this; a device that needs more gets an entry in a small transform table keyed by the touch device's name, added from a log.

## Testing

### Host

Shared tests (`shared/src/jvmTest/kotlin/com/joeysretro/joey64/...`), dev-machine runnable with `./gradlew :shared:jvmTest`:

- `controls/PadRulesTest`: `PadDevicesTest`'s cases over `PadInfo`; the built-in formula for bus virtual, platform bus, USB with a listed ID, USB with a passed-on name; `autoSetup` and `firstSet` equal today's results for each fake device.
- `controls/PadRosterTest`, with whether a pad was seen before given as input: a pad not seen before takes the first player with None; a pad seen before stays unused; the built-in pad plays only as the built-in player; Not now holds for this play; two disconnects queue; a pad's return resumes its player; a phone without a built-in pad gives the first pad the built-in player; the netplay room never asks.
- `controls/ConnectedPadsTest`: added and removed events update the list once each; a device that changes is replaced, not doubled; a listener added late sees the current list.
- `controls/RumbleRouterTest`: each `RumbleOn` value, last-used pad first, fallback to the device for the built-in player and for player 1.
- `launcher/controls/UiInputTest`, synthetic events in, key events and `Control`s out: A acts on release only after its press; B is Back; Start is Options; L2/R2 page and repeat at 400 then 160 ms; a held D-pad repeats, only the last key; a stick past half reach moves once then repeats, a hat the same; a trigger axis presses L2 once and its key does not press again; focus loss cancels held keys and A's later release does nothing; a gamepad press leaves touch mode before the release; a capture hook takes a stick push only after rest, through `AxisPicker`.
- `launcher/controls/UiInputTest` also runs stages 3 and 4 with a `RepeatTiming` other than the pinned one (a 600 ms first repeat, as a long accessibility touch-and-hold gives) and checks that the first repeat waits for it.
- `controls/TriggerKeysTest`, `LidTouchTest`, `AxisPickerTest`: moved from `app/src/test/.../controls/` unchanged.

Android unit test (`app/src/test/java/com/joeysretro/joey64/launcher/controls/UiInputAdapterTest.kt`, run by `./gradlew :app:testDebugUnitTest` in CI): a `KeyEvent` with `repeatCount > 0` is dropped and one with 0 passes; joystick and hat motion is reported consumed; `RepeatTiming` returns `ViewConfiguration`'s values.

`:linuxApp` tests (`linuxApp/src/test/kotlin/com/joeysretro/joey64/linux/input/`), with recorded capability dumps and event traces under `src/test/resources/input/`:

- `KeyLayoutsTest`: `Generic.kl` codes for every gamepad button; vendor-file precedence; the gamepad.rst axis rule for a Thimsy Gamepad capability dump (right stick Z/RZ, triggers LTRIGGER/RTRIGGER); a joystick-range HID pad keeps `AXIS_RX`; `PadTable`'s `PAD` and `JOY` numberings equal the generated table.
- `EvdevClassifyTest`: Thimsy Gamepad (pad, built in), Thimsy Keys (keyboard), an xpad mirror (pad, external), an 8BitDo 64 (pad), a volume-key node (system keys), a touchscreen, a keyboard plus gamepad pair from one parent (merged into one pad).
- `IdentityTest`: GUID bytes against SDL's published layout; the unique-id suffix and its character filter; `#2` for a second identical pad; a mirror's identity equals its raw pad's.
- `AxisScaleTest`: centre, flat zone, asymmetric ranges, triggers, hats.
- `TouchDecoderTest`: protocol B traces to Android action sequences with stable ids; rotations 0, 90, 180, 270; the lid burst becomes `CANCEL` and the rest is dropped.
- `HotplugTest`: with a fake inotify and clock, a new node is announced after 400 ms, a removed one at once, a node that is not readable yet is retried.
- `EvdevReplayTest`: recorded ARC traces (navigation, a trigger hold, a stick sweep) give golden `PadKeyEvent`/`PadMotionEvent` sequences.

### Device

On the RG ARC-D and ARC-S with thimsy-os:

1. First start: the built-in pad moves through the launcher with no setup; A acts on release; B goes back; Start opens options; L1/R1 change tabs.
2. Holding the D-pad repeats; the left stick moves focus and repeats; L2/R2 page and repeat while held.
3. Controls shows player 1 as Built-in controls, Auto mapped by position (bottom button is N64 A); with ABXY Swap on in the firmware, the same physical buttons stay N64 A and B in game (item 9 for the game half).
4. A USB pad plugged in: announced once after settling; unplugged and plugged into another port: the same identity in the line `EvdevDevices` logs when it announces a device; through a firmware mirror (padd restarted): still the same identity.
5. A Bluetooth pad pairs and is announced; its identity carries its address.
6. Rumble: a Rumble Pak game shakes the external pad for its player and the device for the built-in player (ARC motor), stopping when the game stops it.
7. ARC-D: taps, scrolling and long presses in the launcher land where the finger is, in each panel rotation the shell supports.
8. A USB keyboard navigates; Escape goes back; F-keys reach the hotkey layer (with the firmware's hotkey keys too).
9. Volume keys change the volume (item 13) and never press anything in the launcher.
10. Suspend with a button held, resume: nothing stays pressed.

### Android device checks

On the Thor, the Odin 2 Portal, a Retroid Pocket 5 and the RG477M (the devices the current rules were checked on):

- A1. Launcher and popups: A on release, B back, Start options, X and Y, L1/R1 tabs, L2/R2 page and hold repeat, D-pad and stick navigation, exactly as before (`InputTrace` logs before and after the change compared), including the first-repeat delay and the rate of a held D-pad, a held stick and a held hat, which now come from the shared stages; with the system's touch-and-hold delay set to long, the first repeat waits longer, as it did before.
- A2. Analog-only triggers page lists and press hotkeys (Retroid Pocket 5 on Analog).
- A3. Remap capture: a button, a stick direction (diagonal picks the larger), a trigger, a hat; the release does not land behind the popup.
- A4. New controller card in the launcher and in game; Not now; a disconnect pauses the game and the pad's return resumes it.
- A5. Rumble per player, Rumble on This device and Off, Rumble strength on a motor with amplitude control.
- A6. Xbox/Nintendo toggle flipped mid-game on the RG477M and the AYN pad: the same physical button stays N64 A.
- A7. The Thor's lid closing over the library does not start a game.
- A8. Stick calibration saved before the update still applies after it (Android's own `sticks.xml`, read by the caller as today).

## Acceptance criteria

- [ ] `:linuxApp` reads pads, keyboards and touchscreens from `/dev/input` with no SDL input events used, and never grabs a device.
- [ ] Every key and axis code reaching shared code on Linux comes from AOSP's layout files by Android's lookup order, plus the documented gamepad.rst axis rule; the generated table has a test.
- [ ] Linux device identities have the documented `sdl:` form and are reported with each device's name, IDs, bus and class and its connect and disconnect events; this item adds no reader or writer of controller bindings (a player's `device`, `seen.txt`, `sticks.xml`) on Linux, and nothing on Linux reads Android's.
- [ ] `PadRules`, `PadProfiles`, `NewPads`, `ConnectedPads`, `PadRoster`, `RumbleRouter`, `TriggerKeys`, `LidTouch`, `AxisPicker`, `PadCaptureLogic`, `Controls`/`ControlBus` and `KeyNormaliser` are shared code with no Android import; the Android app uses them through adapters.
- [ ] `rememberKeySender`, `rememberLeaveTouchMode` and `InputNames.platformName` have Linux actuals.
- [ ] On Android the adapter drops repeated key events and consumes stick and hat motion, and stages 3 and 4 run from shared code with `RepeatTiming` read from `ViewConfiguration`; `UiInputAdapterTest` passes.
- [ ] Host tests pass; device checks 1-10 pass on both ARC models (7 on the ARC-D only); CI passes; Android checks A1-A8 are recorded when run (plan open question 5: CI is the merge bar).

## Success criteria

- A player picks up a Linux handheld and moves through Joey64 with its own buttons, with the feel of the Android build: same repeat, same paging, same A and B.
- Any pad that Auto maps on Android Auto maps the same way on Linux, and a setup made on one platform plays the same buttons on the other.
- The device facts item 5 reports are enough for the separate controller binding work to name a pad across reconnects and reboots, with no change to item 5.

## Open questions

1. **Where pad events come from.** Decided by Kristopher on 2026-12-21: (b), every pad read from the kernel and translated with Android's key layout rules, with SDL2 used for video only. `PadTable`'s rows, the face-code profiles, `PadRules` and every saved setup are written against Android's codes for kernel events (`AutoMap.kt:171-172`, `Controllers.kt:25-37`), so they run unchanged on both platforms, and the Linux-only code is the reader, the classifier and merger, and a generated layout table. This amends the port design's choice of SDL2's GameController (§4.4 item 5, §7.4). The option not taken was (a), SDL2 GameController with SDL's mapping database, which would have given Linux its own button tables and left pads SDL has no mapping for without input.
2. **Key repeat and stick navigation on Android.** §6's stages 3 (key repeat) and 4 (stick and hat to D-pad) are shared code; Android's framework already does both before Joey64 sees an event. Decided by Kristopher on 2026-12-21: (b), Android runs the shared stages too: its adapter drops the framework's repeated key events (`repeatCount > 0`) and consumes stick and hat motion before the framework turns it into focus moves, and the repeat timing comes in through the `RepeatTiming` hook (Android: `ViewConfiguration`, so a user's accessibility setting still counts; Linux: the pinned values), because one tested implementation then gives the same feel on both platforms, checked by A1's `InputTrace` comparison before and after on each Android device (Kristopher's rule of 2026-12-21: keep reusable code in a shared core). The option not taken was (a), Android keeping the framework's repeat and stick navigation with the shared stages run on Linux only.
