# Contributing to Joey64

Thanks for helping. Bug reports and ideas go in [GitHub issues](https://github.com/JoeysRetroHandhelds/joey64/issues). A report with a picture or a short video of the problem, the game, and your device gets looked at first. Settings › About › Share logs makes a zip you can attach.

## Translating Joey64

Every word Joey64 shows is in one file: [`app/src/main/res/values/strings.xml`](app/src/main/res/values/strings.xml). Joey64 doesn't translate anything itself. A new language comes in as a pull request.

### Adding a language

1. Make a folder named for your language next to `values`, using Android's names: `values-ru` (Russian), `values-zh-rCN` (Chinese, Simplified), `values-zh-rTW` (Chinese, Traditional), `values-pt-rBR` (Portuguese, Brazil), `values-ja` (Japanese).
2. Copy `values/strings.xml` into it and translate the text between the tags. Keep each `name="..."` as it is.
3. In the same folder, add `lang.xml`. Without it Joey64 stays in English on that language:

   ```xml
   <?xml version="1.0" encoding="utf-8"?>
   <resources>
       <bool name="lang_translated">true</bool>
   </resources>
   ```

4. Build and run the tests (see Building in the README): `./gradlew :app:testDebugUnitTest`. They check your file against the English one.
5. Open a pull request with the two files and a few screenshots.

Your language then appears in Android's own per-app language setting (Android 13 and newer: Settings › Apps › Joey64 › Language). Older Android versions follow the device's language.

### What to keep as it is

- **Values.** `%1$s`, `%2$d` and the like are filled in by the app: a game's name, a count, a size. Keep every one. You can move them within the sentence.
- **Apostrophes.** Write `\'`, not `'`. Quotes are `\"`.
- **Quoted strings.** Some strings are written in quotes, like `"%1$s  ›"` or `" · "`. Keep the quotes: without them Android turns two spaces into one and drops spaces at the ends.
- **Plurals.** Fill in every form your language has under `<plurals>`. Russian needs `one`, `few`, `many` and `other`, for example. A form you leave out falls back to `other`.
- **Untranslated names.** Button letters (A, B, L1, Start, Select), and the names of games, GPU drivers, shaders and other projects.
- **Partial translations.** A string you don't translate can be left out. Joey64 then shows the English one, so a partial translation still works.

### Long words

Some languages run much longer than English. Most rows and popups wrap or shrink to fit. Check the screens you changed on a real device or in the emulator, and say in the pull request if something gets cut off.

### When English changes

New features add English strings. A translation that is missing them still builds and shows English there. Later pull requests can fill in what's new: compare your file with `values/strings.xml`.

## Code

Joey64 is GPL-3.0-or-later. Code contributions are licensed the same way. For anything bigger than a fix, open an issue first so we can agree on the approach. Screens and settings follow a shared design, and new ones are drawn and agreed before they're built.

### Where code lives

Joey64 is being prepared for a second platform (see `docs/linux-port-design.md`), so code is split by what it may use:

- `shared/src/commonMain` — platform-agnostic Kotlin: seam interfaces and pure models. No `java.*`, no Android.
- `shared/src/jvmCommonMain` — shared UI and feature logic as it moves across. JVM APIs (`java.io.File`, `org.json`) are fine; Android APIs are not. Resource names are `Str`/`Plurals`/`Drawables` ids from `:shared`, never `R` directly; resolve them through `Words`/`resString`/`resPlural`/`resPainter` (on Android those reach the exact R id through the generated `ResTable`).
- `shared/src/androidMain` and `app/` — the Android shell: activities, services, SAF, Keystore, the native host glue.
- Adding or renaming an English string, drawable, font or raw file: edit/add the resource, then rerun all three generators: `python3 devtools/gen-res.py app/src/main shared > shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/Res.kt`, `python3 devtools/gen-res.py app/src/main app > app/src/main/java/com/joeysretro/joey64/Res.kt`, `python3 devtools/gen-res.py app/src/main jvm > shared/src/jvmMain/kotlin/com/joeysretro/joey64/ResJvm.kt` (the tests fail if they drift). The JVM target's generated Compose resources need Python 3 on PATH (`python3`/`python`, or the `py` launcher on Windows); Android builds do not run Python; the test command below does (it runs the shared JVM tests), so running tests needs Python 3. On Windows use `py -3` in place of `python3` in the generator commands. Adding a resource nothing references fails the tests (dead resources are deleted, not kept), and a string with a literal `%` needs `formatted="false"` and takes no format arguments.
- `shared/src/jvmMain` — JVM/Linux actuals only (the Linux platform seams); no Android, and no Linux-only feature code behind platform checks in `commonMain`/`jvmCommonMain`.
- `linuxApp/` — the Linux shell: SDL/KMS window, CLI (`joey64 <rom>`, `--probe`, `--version`), capability probe and tiers, and packaging (`:linuxApp:linuxTarball`). Linux-only code lives here, never behind a platform check in shared code.
- `buildSrc/` — shared build logic used by more than one module (the bundled-file release check Android and Linux both configure). Plain Java so it builds offline without extra plugins.
- `app/src/main/res/values/strings.xml` stays the one file translators edit. The shared module's Compose resources are generated from it at build time; never edit the generated copy.

`./gradlew :app:testDebugUnitTest` runs the app tests and the shared module's tests. New shared code goes in `commonMain` when it needs no platform API, `jvmCommonMain` when it needs JVM APIs (`java.io`, `org.json`), and stays in `app/` when it needs Android; its tests move with it.
