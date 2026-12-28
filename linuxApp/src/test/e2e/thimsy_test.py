#!/usr/bin/env python3
"""Starts the installed Joey64 as thimsy-os's Nano does, on a machine thimsy/image.sh set up.

    thimsy_test.py /usr/share/thimsy/joey64/joey64-run      (as the user nano, with an empty environment)

The launcher, the first-run seed and the emulator definition are thimsy-os's own files (thimsy/README.md). The screen is
the machine's own through SDL's KMSDRM driver, as on a device, with Mesa's software GL (GitHub's aarch64 runners have a
virtual one; without any it is SDL's offscreen driver, and the run says so). The sound goes to a file, and the devices
are thimsy-padd's three kinds, made with /dev/uinput. The home is /storage and the games drive a FAT partition, so
what is checked is where things really go. The whole run is expected inside a memory limit (systemd-run).
"""
import glob
import json
import os
import re
import subprocess
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import make_rom  # noqa: E402
import pad as P  # noqa: E402
import play_test as T  # noqa: E402

DRIVE = '/storage/1A2B-3C4D'
DATA = DRIVE + '/emulator_config/joey64'
ROMS = DRIVE + '/ROMs/n64'
with open(HERE + '/thimsy/joey64.json') as f:
    LAUNCH = json.load(f)['launch']['linux'][0]
HOME = LAUNCH['env']['JOEY64_HOME']


def lit(status):
    with open(status) as f:
        return f.read().strip() == 'connected'


KMS = any(map(lit, glob.glob('/sys/class/drm/card*-*/status')))
SCREEN = {'SDL_VIDEODRIVER': 'kmsdrm'} if KMS else {
    'SDL_VIDEODRIVER': 'offscreen', 'JOEY64_ALLOW_DESKTOP': '1', 'JOEY64_WINDOW': '640x480'}


class Nano(T.Play):
    """The one home the device has. [play] is argv and environment from the definition."""
    def env(self, **more):
        # What Nano's stage gives a game (its Launcher and Emulators), but for the screen and the sound.
        return {'PATH': '/usr/bin:/usr/sbin:/bin:/sbin', 'LANG': 'en_US.UTF-8', 'LANGUAGE': 'en_US', 'USER': 'nano',
                'SDL_JOYSTICK_HIDAPI': '0', 'SDL_GAMECONTROLLER_USE_BUTTON_LABELS': '0',
                **SCREEN, 'LIBGL_ALWAYS_SOFTWARE': '1', 'SDL_AUDIODRIVER': 'disk', 'SDL_DISKAUDIOFILE': self.sound,
                'JOEY64_MEMINFO': '/run/thimsy/meminfo', **LAUNCH['env'], **more}

    def play(self, rom, **more):
        argv = [a.replace('{file.path}', rom) for a in LAUNCH['argv']]
        assert argv[0] == T.PROGRAM, argv
        return self.start(*argv[1:], **more)

    def srm(self, name='play test.srm'):
        """The copy the core writes; the card's follows it (SrmSync)."""
        return HOME + '/files/saves/' + name

    def files(self, name):
        return glob.glob(DATA + '/' + name)

    def on_card(self):
        return self.save(path=DATA + '/saves/play test.srm')


def built_in():
    return P.Pad('Thimsy Gamepad', P.BUS_VIRTUAL, 0x5448, 0x0001, 1, 'thimsy-padd/p1')


def keys():
    return P.FunctionKeys('Thimsy Keys', P.BUS_VIRTUAL, 0x5448, 0x0002, 1, 'thimsy-padd/keys')


def mirror():
    return P.Pad('Xbox 360 Controller', P.BUS_USB, 0x045E, 0x028E, 0x110, 'thimsy-padd/p2')


@T.test
def nano_starts_a_game_the_first_time():
    """The seed answers the first run; controls by position; F2, F4 and F8 from Thimsy Keys; files on the card."""
    os.makedirs(ROMS, exist_ok=True)
    rom = ROMS + '/play test.z64'
    make_rom.main([rom])
    with built_in() as pad, keys() as fn, Nano() as nano:
        nano.play(rom)
        out = nano.output()
        assert "joey64-run: answering Joey64's first-run questions" in out
        assert out.count('joey64-run: ') == 1, 'the seed had more to say'
        assert 'tier constrained' in out
        assert 'driver=%s ' % ('KMSDRM' if KMS else 'offscreen') in out
        T.wait('the first save', nano.save)
        pad.press(P.A)
        T.wait('A in the game', lambda: nano.save().presses == 1)
        # F2 saves a state; two presses later F4 takes the game back to it, which its next press shows.
        fn.press(P.F2)
        T.wait('the state on the card', lambda: os.path.exists(DATA + '/states/play test.state'))
        for n in (2, 3):
            pad.press(P.A)
            T.wait('press %d' % n, lambda: nano.save().presses == n)
        fn.press(P.F4)
        time.sleep(1.5)
        pad.press(P.A)
        T.wait('one press more than the state had', lambda: nano.save().presses == 2)
        # Another controller is player 2 and never player 1.
        with mirror() as two:
            # Joey64 asks which player a new controller is, as on Android. Down, A: Player 2.
            T.wait('the card', lambda: 'asking which player' in nano.output())
            T.stopped(nano)
            two.push(P.HAT_Y, 1)
            two.press(P.A)
            T.wait('the answer', lambda: 'is player 2' in nano.output(), 10)
            two.press(P.A)
            T.wait('its press', lambda: nano.save().seen[1] != 0)
            two.send(P.KEY, P.A, 0)
        # It went while it was a player: the game waits, and goes on without it. Down, A.
        T.wait('it leaving', lambda: 'disconnected, the game waits for it' in nano.output())
        T.stopped(nano)
        pad.push(P.HAT_Y, 1)
        pad.press(P.A)
        T.moving(nano)
        assert nano.save().presses == 2
        pic = T.picture_of(nano, 'states/play test.state*.png')
        fn.press(P.F8)
        assert nano.ends() == 0, 'exit %s for Quit' % nano.proc.returncode
        assert nano.on_card().presses == 2, 'the card does not have the save'
        took = re.search(r'first picture (\d+) ms', nano.output()).group(1)
        T.measured('screen: %s, state picture %s' % ('KMSDRM' if KMS else 'none on this runner, SDL offscreen', pic))
        T.measured('first start ever, seed included, to the first picture: %.1f s' % (int(took) / 1000))


@T.test
def nano_starts_it_again_and_closes_it():
    """The save is found, the seed says nothing, and Close Game (the definition's signal and time) loses nothing."""
    with built_in() as pad, keys(), Nano() as nano:
        before = nano.on_card().presses
        # Quit left a quit save, and Continue on Play is at Ask, as on Android: A, its first answer.
        nano.play(ROMS + '/play test.z64', running=False)
        T.wait('the question', lambda: 'first frame presented' in nano.output())
        time.sleep(1)
        pad.press(P.A)
        T.wait('running game', lambda: 'game: running' in nano.output())
        assert 'first-run questions' not in nano.output()
        # Player 2's controller, of the last play, isn't there, and the game says so before it starts. Down, A: without it.
        T.wait('the card', lambda: "isn't connected at the start" in nano.output())
        time.sleep(1.5)
        pad.push(P.HAT_Y, 1)
        pad.press(P.A)
        T.wait('100 pictures', lambda: nano.drawn() >= 100)
        pad.press(P.A)
        T.wait('one more press on the old save', lambda: nano.save().presses == before + 1)
        pad.press(P.A)
        assert LAUNCH['close']['step'] == 'sigterm'
        code, took = nano.close()
        assert code == 0 and took * 1000 < LAUNCH['close']['grace_ms'], 'exit %d after %.1f s' % (code, took)
        assert nano.on_card().presses == before + 2, 'the card does not have the last press'
        assert '[cds' not in nano.output(), "the JVM refused the release's class archive"


@T.test
def nano_opens_the_library():
    """No file: Joey64's own library, which lists the ROMs folder the seed named."""
    with built_in(), keys(), Nano() as nano:
        report = nano.home + '/report.txt'
        # It draws only when something changes: Down is held, and it leaves by itself after so many pictures.
        nano.start(running=False, JOEY64_PROOF_FRAMES='120', JOEY64_PROOF_SCROLL='1', JOEY64_PROOF_TIMEOUT_MS='30000',
                   JOEY64_REPORT=report, JOEY64_PROOF_PNG=nano.home + '/library.png')
        used = T.Memory(nano)
        assert nano.ends(90) == 0, 'exit %s' % nano.proc.returncode
        assert '[cds' not in nano.output(), "the JVM refused the release's class archive"
        use = used.end()
        with open(report) as f:
            text = f.read()
        print(text)
        assert re.findall(r'FRAMECHECK nonEmpty=(\w+)', text) == ['true'], text
        T.sketch(nano.home + '/library.png')
        w, h, n = T.png_colours(nano.home + '/library.png')
        assert n > 16, 'the picture is blank: %dx%d, %d colours' % (w, h, n)
        for db in glob.glob(HOME + '/files/library.db*'):
            with open(db, 'rb') as f:
                if b'play test.z64' in f.read():
                    break
        else:
            raise AssertionError('the library does not list ' + ROMS)
        T.measured('memory in the library: ' + use)


@T.test
def nano_goes_home_from_the_library():
    """The signal comes while the library is on screen: it ends by itself, before the supervisor's 4 s are over."""
    with built_in(), keys(), Nano() as nano:
        nano.start(running=False)
        T.wait('the library', lambda: 'first frame presented' in nano.output(), 90)
        time.sleep(1)
        code, took = nano.close()
        assert code == 0 and took < 4, 'exit %d after %.1f s' % (code, took)
        assert 'did not exit' not in nano.output()
        T.measured('from the library home: %.1f s' % took)


@T.test
def it_wrote_where_it_may():
    """Joey64's home, its folder on the card and Mesa's shader cache, and nothing else of the device's."""
    mine = [p for p in subprocess.run(['find', '/storage', '-type', 'f'], capture_output=True, text=True).stdout.splitlines()
            if not p.startswith((HOME + '/', DATA + '/', '/storage/.cache/mesa_shader_cache/'))]
    assert mine == [ROMS + '/play test.z64'], mine
    assert not glob.glob(HOME + '/**/*.jsa', recursive=True), 'a class archive of its own beside the release\'s'
    assert os.path.isfile(HOME + '/files/logs/exits.json') and os.path.isdir(HOME + '/cache/run')
    with open(HOME + '/files/logs/exits.json') as f:
        exits = json.load(f)
    assert len(exits) >= 3 and all(e.get('logName') for e in exits), exits
    size = sum(os.path.getsize(p) for p in glob.glob(HOME + '/**', recursive=True) if os.path.isfile(p))
    T.measured('Joey64\'s home after four starts: %.1f MiB' % (size / 2**20))


@T.test
def all_of_it_fits_in_the_limit():
    """Every start above ran inside the memory limit this script was given, and nothing was killed for it."""
    with open('/proc/self/cgroup') as f:
        group = '/sys/fs/cgroup' + f.read().strip().split('::', 1)[1]

    def read(name):
        with open(group + '/memory.' + name) as f:
            return f.read()
    assert read('max').strip() != 'max', 'no memory limit on ' + group
    assert re.search(r'^oom_kill 0$', read('events'), re.M), read('events')
    T.measured('memory limit for all of the above, page cache included: %d MiB, most used %d MiB, nothing killed' % (
        int(read('max')) >> 20, int(read('peak')) >> 20))


if __name__ == '__main__':
    T.TESTS[:] = [t for t in T.TESTS if t.__module__ == '__main__']
    T.main()
