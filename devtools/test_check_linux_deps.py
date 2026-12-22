#!/usr/bin/env python3
"""Tests for check-linux-deps.py (item 14 Testing/Host): readelf-output
fixtures through a fake readelf, no build needed."""
import importlib.util
import os
import stat
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location(
    "check_linux_deps", os.path.join(HERE, "check-linux-deps.py"))
deps = importlib.util.module_from_spec(spec)
spec.loader.exec_module(deps)

REQUIREMENTS = """Joey64 for Linux needs:
sonames: libc.so.6, libSDL2-2.0.so.0, libEGL.so.1
"""


class CheckLinuxDepsTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = self.tmp.name
        # A fake readelf that answers from a sidecar file per ELF.
        self.fake = os.path.join(self.root, "fake-readelf")
        with open(self.fake, "w") as f:
            f.write("#!/bin/sh\ncat \"$2.needed\"\n")
        os.chmod(self.fake, os.stat(self.fake).st_mode | stat.S_IEXEC)

    def tearDown(self):
        self.tmp.cleanup()

    def elf(self, relpath, needed):
        path = os.path.join(self.root, relpath)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "wb") as f:
            f.write(b"\x7fELF" + b"\0" * 60)
        with open(path + ".needed", "w") as f:
            for soname in needed:
                f.write(f" 0x0000000000000001 (NEEDED)  Shared library: [{soname}]\n")
        return path

    def test_bundled_and_system_libraries_pass(self):
        self.elf("lib/native/libjoey64host.so", ["libc.so.6", "libSDL2-2.0.so.0",
                                                 "libvosk.so"])
        self.elf("lib/native/libvosk.so", ["libc.so.6"])
        with open(os.path.join(self.root, "README"), "w") as f:
            f.write("not an ELF")
        self.assertEqual([], deps.check_tree(self.root, REQUIREMENTS, self.fake))

    def test_unlisted_needed_fails(self):
        path = self.elf("lib/core/core.so", ["libc.so.6", "libstdc++.so.6"])
        problems = deps.check_tree(self.root, REQUIREMENTS, self.fake)
        self.assertEqual([(path, "libstdc++.so.6")], problems)

    def test_allowed_sonames_come_from_requirements(self):
        self.assertEqual({"libc.so.6", "libSDL2-2.0.so.0", "libEGL.so.1"},
                         deps.allowed_sonames(REQUIREMENTS))
        self.assertEqual(set(), deps.allowed_sonames("no sonames line\n"))


if __name__ == "__main__":
    unittest.main()
