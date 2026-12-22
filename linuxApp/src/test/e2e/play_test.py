#!/usr/bin/env python3
"""Plays a game with the real program: bin/joey64, its host, the real core.

    play_test.py DIST_DIR

DIST_DIR is a dist with bin/joey64, the host library in lib/native and the
core in lib/core. Nothing is stood in for but the devices: SDL's offscreen
video driver with Mesa's software GL, SDL's disk audio driver (the sound
goes to a file), and controllers made with /dev/uinput. The game is
make_rom.py's; its save says what it saw, so a press that reached the game,
a save that was kept and a save that was lost all show in the file.
"""
import array
import glob
import os
import re
import shutil
import signal
import struct
import subprocess
import sys
import tempfile
import time
import traceback
import zlib

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import make_rom  # noqa: E402
import pad as P  # noqa: E402

DIST = os.path.abspath(sys.argv[1])
CLOSE_S = 5  # what a supervisor gave at the least


def wait(what, get, seconds=40.0):
    end = time.time() + seconds
    while time.time() < end:
        got = get()
        if got:
            return got
        time.sleep(0.05)
    raise AssertionError('no %s in %g s' % (what, seconds))


class Save:
    """The game's save as it stands in Joey64's folder."""
    def __init__(self, raw):
        words = struct.unpack('>8I', raw)
        self.presses, self.boots, stick, self.seen = words[1], words[2], words[3], words[4:]
        self.stick = struct.unpack('>bb', struct.pack('>H', stick & 0xFFFF))


class Play:
    """One home folder; [start] runs one game in it."""
    def __init__(self):
        self.home = tempfile.mkdtemp(prefix='joey64-play-')
        self.roms = os.path.join(self.home, 'roms')
        os.mkdir(self.roms)
        self.sound = os.path.join(self.home, 'sound.raw')
        self.proc = None
        self.log = ''

    def rom(self, name):
        path = os.path.join(self.roms, name)
        if not os.path.exists(path):
            make_rom.main([path])
        return path

    def start(self, rom, running=True):
        env = dict(os.environ, SDL_VIDEODRIVER='offscreen', LIBGL_ALWAYS_SOFTWARE='1', JOEY64_ALLOW_DESKTOP='1',
                   JOEY64_WINDOW='640x480', SDL_AUDIODRIVER='disk', SDL_DISKAUDIOFILE=self.sound,
                   JOEY64_HOME=os.path.join(self.home, 'joey64'), XDG_CACHE_HOME=os.path.join(self.home, 'cache'))
        self.logfile = os.path.join(self.home, 'log-%d.txt' % len(glob.glob(self.home + '/log-*')))
        with open(self.logfile, 'wb') as out:
            self.proc = subprocess.Popen([os.path.join(DIST, 'bin/joey64'), rom], env=env, stdout=out, stderr=subprocess.STDOUT)
        if running:
            wait('running game', lambda: 'game: running' in self.output() or self.proc.poll() is not None)
            assert self.proc.poll() is None, 'it closed with %s' % self.proc.returncode
        return self

    def output(self):
        with open(self.logfile, encoding='utf-8', errors='replace') as f:
            return f.read()

    def files(self, name):
        return glob.glob(self.home + '/joey64/**/' + name, recursive=True)

    def srm(self, name='play test.srm'):
        return os.path.join(self.home, 'joey64/files/saves', name)

    def save(self, name='play test.srm'):
        """The save, from the file the core's save RAM is kept in; None before the first write."""
        try:
            with open(self.srm(name), 'rb') as f:
                raw = f.read()
        except FileNotFoundError:
            return None
        # libretro's save RAM is every save type in one: the SRAM sits somewhere in it, words as the core keeps them.
        for magic, order in ((b'JY64', 1), (b'46YJ', 4)):
            at = raw.find(magic)
            if at >= 0:
                part = raw[at:at + 32]
                return Save(part if order == 1 else make_rom.swapped(part, 4))
        return None

    def drawn(self):
        try:
            with open(self.home + '/cache/joey64/run/progress') as f:
                return int(f.read().strip() or 0)
        except (FileNotFoundError, ValueError):
            return 0

    def close(self, sig=signal.SIGTERM):
        """Asks it to end; its exit code, and how long it took."""
        t = time.time()
        self.proc.send_signal(sig)
        code = self.proc.wait(30)
        return code, time.time() - t

    def ends(self, seconds=30):
        return self.proc.wait(seconds)

    def __enter__(self):
        return self

    def __exit__(self, kind, value, tb):
        if self.proc and self.proc.poll() is None:
            self.proc.kill()
            self.proc.wait()
            subprocess.run(['pkill', '-KILL', '-f', self.home + '/roms/'])
        subprocess.run(['chmod', '-R', 'u+rwX', self.home])
        if kind:
            for f in sorted(glob.glob(self.home + '/log-*')):
                print('----- %s' % f)
                with open(f, encoding='utf-8', errors='replace') as t:
                    print(t.read()[-20000:])
            print('----- files')
            subprocess.run(['find', self.home, '-type', 'f', '-size', '+0', '-printf', '%s %P\n'])
        else:
            shutil.rmtree(self.home, ignore_errors=True)


def png_colours(path):
    """The different colours in a PNG (8 bits a channel, no interlace)."""
    with open(path, 'rb') as f:
        raw = f.read()
    at, idat, head = 8, b'', None
    while at < len(raw):
        n, kind = struct.unpack('>I4s', raw[at:at + 8])
        body = raw[at + 8:at + 8 + n]
        if kind == b'IHDR':
            head = struct.unpack('>IIBBBBB', body)
        elif kind == b'IDAT':
            idat += body
        at += 12 + n
    w, h, bits, colour, _, _, lace = head
    assert bits == 8 and lace == 0 and colour in (2, 6), head
    bpp = 3 if colour == 2 else 4
    data, stride, prev, seen = zlib.decompress(idat), w * bpp, bytearray(w * bpp), set()
    for y in range(h):
        kind, line = data[y * (stride + 1)], bytearray(data[y * (stride + 1) + 1:(y + 1) * (stride + 1)])
        for i in range(stride):
            a = line[i - bpp] if i >= bpp else 0
            b = prev[i]
            c = prev[i - bpp] if i >= bpp else 0
            if kind == 1: line[i] = line[i] + a & 255
            elif kind == 2: line[i] = line[i] + b & 255
            elif kind == 3: line[i] = line[i] + (a + b) // 2 & 255
            elif kind == 4:
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                line[i] = line[i] + (a if pa <= pb and pa <= pc else b if pb <= pc else c) & 255
        seen.update(bytes(line[i:i + 3]) for i in range(0, stride, bpp))
        prev = line
    return w, h, len(seen)


def picture_of(play, pattern):
    paths = [p for p in play.files(pattern)]
    assert paths, 'no picture %s' % pattern
    w, h, n = png_colours(max(paths, key=os.path.getmtime))
    assert w >= 160 and h >= 120 and n > 16, 'the picture is blank: %dx%d, %d colours' % (w, h, n)
    return '%dx%d, %d colours' % (w, h, n)


# ---- the tests -------------------------------------------------------------------------------------------------------

TESTS = []


def test(f):
    TESTS.append(f)
    return f


def built_in():
    return P.Pad('Test handheld controls', P.BUS_HOST, 0x2020, 0x0111)


def second():
    return P.Pad('Test second controller', P.BUS_USB, 0x045E, 0x028E)


@test
def a_game_plays_and_a_stop_saves_it():
    """Pictures drawn, sound made, buttons and stick in the game, its save written; SIGTERM: exit 0, all of it on disk."""
    with built_in() as pad, Play() as play:
        play.start(play.rom('play test.z64'))
        wait('first save', play.save)
        assert play.save().boots == 1
        wait('100 pictures', lambda: play.drawn() >= 100)
        for _ in range(3):
            pad.press(P.A)
        wait('three presses in the save', lambda: play.save().presses == 3)
        pad.send(P.ABS, P.LX, 32767)
        wait('the stick to the right', lambda: play.save().stick[0] >= 70)
        pad.send(P.ABS, P.LX, 0)
        # The last thing before the end: only a stop that writes the save has this press.
        pad.press(P.A)
        code, took = play.close()
        assert code == 0, 'exit %d' % code
        assert took < CLOSE_S, 'it took %.1f s to close' % took
        s = play.save()
        assert s.presses == 4, 'the save has %d presses of 4' % s.presses
        with open(play.sound, 'rb') as f:
            heard = array.array('f', f.read()[:4 * 48000 * 2 * 30])
        loud = sum(1 for v in heard if abs(v) > 0.05)
        assert loud > 48000, 'only %d samples of sound' % loud
        pic = picture_of(play, 'recovery/**/picture.png')
        assert 'STUCK' not in play.output()
        return '%d pictures, %d samples of sound, state picture %s, closed in %.1f s' % (play.drawn(), loud, pic, took)


@test
def the_save_is_there_the_next_time():
    """A second start finds the save; the third goes on from the state the quit hotkey saved."""
    with built_in() as pad, Play() as play:
        play.start(play.rom('play test.z64'))
        wait('first save', play.save)
        pad.press(P.A)
        wait('the press', lambda: play.save().presses == 1)
        assert play.close()[0] == 0
        play.start(play.rom('play test.z64'))
        assert 'going on from its recovery state' in play.output()
        pad.press(P.A)
        wait('the second press', lambda: play.save().presses == 2)
        # Select + Start: quit. The quit save is a state with a picture, and the recovery state goes.
        pad.press(P.SELECT, P.START)
        assert play.ends() == 0
        # In Joey64's own storage; the next start (or the library) puts it with the other states.
        assert play.files('quitsave/**/mem') or play.files('states/*.state.auto'), 'no quit save'
        assert not play.files('recovery/**/state'), 'the recovery state is still there after a quit'
        play.start(play.rom('play test.z64'))
        out = wait('Continue on Play', lambda: re.search(r'Continue on Play: .*', play.output()))
        assert 'slot 0' in out.group(0), out.group(0)
        pad.press(P.A)
        wait('the third press', lambda: play.save().presses == 3)
        wait('the quit save among the states', lambda: play.files('states/*.state.auto'))
        pic = picture_of(play, 'states/*.state.auto.png')
        assert play.close()[0] == 0
        return 'quit save picture %s' % pic


@test
def every_kind_of_file_plays():
    """.v64, .n64 and .zip are the same game: each boots and saves under its own name."""
    with Play() as play:
        for name in ('bytes.v64', 'words.n64', 'archive.zip'):
            play.start(play.rom(name))
            srm = name.rsplit('.', 1)[0] + '.srm'
            wait('save of ' + name, lambda: play.save(srm))
            code, _ = play.close()
            assert code == 0, '%s: exit %d' % (name, code)
            assert play.save(srm).boots == 1


@test
def a_second_controller_joins_and_leaves():
    with built_in() as pad, Play() as play:
        play.start(play.rom('play test.z64'))
        wait('first save', play.save)
        with second() as two:
            wait('the new controller', lambda: 'input added' in play.output() and 'given to player 2' in play.output()
                 or two.press(P.B))
            two.press(P.A)
            wait('its press as player 2', lambda: play.save().seen[1] != 0)
            assert play.save().presses == 0, 'its press reached player 1'
            two.send(P.KEY, P.B, 1)
        wait('it leaving', lambda: "player 2's controller went" in play.output())
        pad.press(P.A)
        wait("player 1's press after it", lambda: play.save().presses == 1)
        assert play.close()[0] == 0


@test
def what_cannot_start_says_so_and_harms_nothing():
    with Play() as play:
        bad = os.path.join(play.roms, 'bad.z64')
        with open(bad, 'wb') as f:
            f.write(b'not a game' * 1000)
        play.start(bad, running=False)
        assert play.ends(60) == 3, 'exit %s' % play.proc.returncode
        assert 'bad.z64 did not start' in play.output()

        # A save that is there and can't be read is never written over by a fresh one.
        play.start(play.rom('play test.z64'))
        wait('first save', play.save)
        assert play.close()[0] == 0
        with open(play.srm(), 'rb') as f:
            before = f.read()
        os.chmod(play.srm(), 0)
        play.start(play.rom('play test.z64'), running=False)
        assert play.ends(60) == 3, 'exit %s' % play.proc.returncode
        os.chmod(play.srm(), 0o600)
        with open(play.srm(), 'rb') as f:
            assert f.read() == before, 'the save changed'


@test
def a_save_that_cannot_be_written_is_no_clean_end():
    """The saves folder turned read-only in the middle: the exit code says the save may be missing; the old one stays."""
    with built_in() as pad, Play() as play:
        play.start(play.rom('play test.z64'))
        wait('first save', play.save)
        pad.press(P.A)
        wait('the press', lambda: play.save().presses == 1)
        os.chmod(os.path.dirname(play.srm()), 0o500)
        pad.press(P.A)
        wait('the failed write', lambda: "can't be written" in play.output())
        code, _ = play.close()
        assert code == 70, 'exit %d for a save that was lost' % code
        assert play.save().presses == 1, 'the last good save is gone'


def main():
    failed = []
    only = sys.argv[2:]
    for t in TESTS:
        if only and t.__name__ not in only:
            continue
        print('::group::%s' % t.__name__, flush=True)
        try:
            note = t()
            print('ok%s' % (': ' + note if note else ''))
        except Exception:
            traceback.print_exc()
            failed.append(t.__name__)
        print('::endgroup::', flush=True)
        print('%s %s' % ('FAILED' if t.__name__ in failed else 'ok    ', t.__name__), flush=True)
    if failed:
        sys.exit('%d of the play tests failed: %s' % (len(failed), ', '.join(failed)))


if __name__ == '__main__':
    main()
