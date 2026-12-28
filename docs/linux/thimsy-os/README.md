# thimsy-os

thimsy-os packages Joey64 itself: `linux/package/joey64` and
`mods/emulators/joey64.json` in
[KristopherTadlock/thimsy-os#143](https://github.com/KristopherTadlock/thimsy-os/pull/143)
are the only packaging source (recipe, hashes, definitions, hotkey
profile, launch wrapper, seed). Nothing here is copied into the image.

What thimsy-os takes from this fork is a release
(`docs/linux/building.md`, Releasing): `joey64-<version>-linux-aarch64.tar.gz`
from the tag `v<version>`, where `<version>` is `<versionName>-linux<n>`,
plus the `joey64-core-<commit>-source.tar.gz` beside it.

What it relies on, and the tests that hold it:

- the command line and exit codes (`joey64_run_test.sh`, `CliTest`):
  closing is SIGTERM, up to 12 s to save (4 s in the library, which has
  only settings), then exit 0, or 137 when it had to be cut short;
- the app root, `$JOEY64_HOME` or `$HOME/.local/share/joey64`, with the
  cache in `$JOEY64_HOME/cache` when that is set;
- a read-only install that any user may run, whatever its files' times;
- the formats a first-run seed writes. `first-run/` and `fixtures/` are
  test data for that: `ThimsyOsKitTest` and
  `devtools/test_thimsy_os_kit.py` run that seed and read it back with
  Joey64's own code. If a format changes here, thimsy-os's
  `mods/joey64/seed.sh` changes with the next pinned release.

`linuxApp/src/test/e2e/thimsy_test.py` holds all of it at once: the
tarball workflow starts the release through #143's own launcher, seed and
definition. The changes #143 still needs for that are listed in
`linuxApp/src/test/e2e/thimsy/README.md`.
