What thimsy-os starts Joey64 with, for `../thimsy_test.py`. Test data, not a
second source: `joey64-run`, `first-run.sh`, `seed.sh` and `joey64.json` are
the files of KristopherTadlock/thimsy-os#143 at
`adde5d88` (`linux/package/joey64/`, `mods/joey64/`, `mods/emulators/`), with
the changes that pull request still needs:

- `first-run.sh`: `rom_folders`, `data_folder` and `tree` in place of
  `rom_folders_linux`, `data_folder_linux` and `tree_linux`, which Joey64
  does not read;
- `joey64.json`: the exit codes in its notes.

`image.sh` makes an Ubuntu runner look like a Thimsy image to them. When
thimsy-os changes one of the four, take it over here.
