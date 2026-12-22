#!/usr/bin/env python3
"""Plays a game with the real program: bin/joey64, its host, the real core.

    play_test.py DIST_DIR|PROGRAM [TEST...]

DIST_DIR is a dist with bin/joey64, the host library in lib/native and the
core in lib/core; PROGRAM is the bin/joey64 of an installed one. Nothing is stood in for but the devices: SDL's offscreen
video driver with Mesa's software GL (or an Xvfb screen, where the test looks
at the picture), SDL's disk audio driver (the sound goes to a file), and
controllers made with /dev/uinput. Vulkan is Mesa's lavapipe, and only there
for the tests that ask for it. The game is
make_rom.py's; its save says what it saw, so a press that reached the game,
a save that was kept and a save that was lost all show in the file.
"""
import array
import glob
import itertools
import json
import os
import re
import shutil
import signal
import struct
import subprocess
import sys
import tempfile
import threading
import time
import traceback
import zipfile
import zlib

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import make_rom  # noqa: E402
import pad as P  # noqa: E402

PROGRAM = os.path.abspath(sys.argv[1])
if os.path.isdir(PROGRAM):
    PROGRAM = os.path.join(PROGRAM, 'bin/joey64')
CLOSE_S = 5  # what a supervisor gave at the least
NO_VULKAN = {'VK_DRIVER_FILES': '/nonexistent.json', 'VK_ICD_FILENAMES': '/nonexistent.json'}
LAVAPIPE = {k: ':'.join(glob.glob('/usr/share/vulkan/icd.d/lvp_icd*.json')) for k in NO_VULKAN}
LAVAPIPE['JOEY64_CPU_VULKAN'] = '1'


def wait(what, get, seconds=40.0):
    end = time.time() + seconds
    while time.time() < end:
        got = get()
        if got:
            return got
        time.sleep(0.05)
    raise AssertionError('no %s in %g s' % (what, seconds))


def presses(play, n, name='play test.srm'):
    try:
        wait('press %d' % n, lambda: play.save(name).presses == n)
    except AssertionError as e:
        raise AssertionError('%s: %r' % (e, play.save(name))) from None


class Save:
    """The game's save as it stands in Joey64's folder."""
    def __init__(self, raw):
        words = struct.unpack('>8I', raw)
        self.presses, self.boots, stick, self.seen = words[1], words[2], words[3], words[4:]
        self.raw = raw
        self.stick = struct.unpack('>bb', struct.pack('>H', stick & 0xFFFF))

    def __repr__(self):
        return self.raw.hex(' ', 4)


class Play:
    """One home folder; [start] runs one game in it."""
    def __init__(self):
        self.home = tempfile.mkdtemp(prefix='joey64-play-')
        self.roms = os.path.join(self.home, 'roms')
        os.mkdir(self.roms)
        self.sound = os.path.join(self.home, 'sound.raw')
        self.proc = None

    def rom(self, name):
        path = os.path.join(self.roms, name)
        if not os.path.exists(path):
            make_rom.main([path])
        return path

    def env(self, **more):
        return {**os.environ, 'SDL_VIDEODRIVER': 'offscreen', 'LIBGL_ALWAYS_SOFTWARE': '1', 'JOEY64_ALLOW_DESKTOP': '1',
                'JOEY64_WINDOW': '640x480', 'SDL_AUDIODRIVER': 'disk', 'SDL_DISKAUDIOFILE': self.sound,
                'JOEY64_HOME': os.path.join(self.home, 'joey64'), **NO_VULKAN, **more}

    def start(self, *args, running=True, program=PROGRAM, **more):
        self.logfile = os.path.join(self.home, 'log-%d.txt' % len(glob.glob(self.home + '/log-*')))
        with open(self.logfile, 'wb') as out:
            self.proc = subprocess.Popen([program, *args], env=self.env(**more), stdout=out, stderr=subprocess.STDOUT)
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

    def save(self, name='play test.srm', path=None):
        """The save, from the file the core's save RAM is kept in (or [path]); None before the first write."""
        try:
            with open(path or self.srm(name), 'rb') as f:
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
            with open(self.env()['JOEY64_HOME'] + '/cache/run/progress') as f:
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
        subprocess.run(['pkill', '-KILL', '-f', re.escape(self.roms + '/')])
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


SHOTS = itertools.count(1)


class Screen:
    """An X screen of 640x480 whose picture can be read; [env] is for a game shown on it."""
    def __enter__(self):
        self.dir = tempfile.mkdtemp(prefix='joey64-screen-')
        self.x = subprocess.Popen(['Xvfb', '-displayfd', '1', '-screen', '0', '640x480x24', '-fbdir', self.dir, '-nolisten', 'tcp'],
                                  stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        self.env = {'SDL_VIDEODRIVER': 'x11', 'SDL_VIDEO_X11_FORCE_EGL': '1', 'DISPLAY': ':' + self.x.stdout.readline().decode().strip()}
        return self

    def __exit__(self, kind, value, tb):
        if kind:
            try:
                print('----- the screen')
                self.sketch()
            except Exception as e:
                print(e)
        self.x.terminate()
        self.x.wait()
        shutil.rmtree(self.dir, ignore_errors=True)

    def shot(self):
        """Blue, green, red and a spare byte for each pixel, line by line."""
        with open(self.dir + '/Xvfb_screen0', 'rb') as f:  # an xwd file
            raw = f.read()
        head = struct.unpack('>25I', raw[:100])
        size, w, h, bits, line, colours = head[0], head[4], head[5], head[11], head[12], head[19]
        assert (w, h, bits, line) == (640, 480, 32, 2560), head
        at = size + 12 * colours
        return raw[at:at + line * h]

    def blue(self):
        """How many pixels have blue in them: not the RDP game's, but what is drawn over it."""
        return sum(1 for b in self.shot()[0::4] if b > 120)

    def bright(self):
        """How many pixels are the RDP game's at full strength, not dimmed under a menu."""
        s = self.shot()
        return sum(1 for b, g, r in zip(s[0::4], s[1::4], s[2::4]) if b < 40 and g + r > 230)

    def middle(self, colour, inside=lambda x, y: True):
        """Where on the screen, from its middle, the pixels are that [colour] (blue, green, red) says yes to."""
        s = self.shot()
        at = [(i % 640, i // 640) for i, (b, g, r) in enumerate(zip(s[0::4], s[1::4], s[2::4])) if colour(b, g, r) and inside(i % 640, i // 640)]
        assert len(at) > 50, 'only %d of them' % len(at)
        return sum(x for x, _ in at) / len(at) - 320, sum(y for _, y in at) / len(at) - 240

    def colours(self):
        s = self.shot()
        return len({s[i:i + 3] for i in range(0, len(s), 4 * 7)})

    def sketch(self):
        """The screen in the log, and as a picture in the folder JOEY64_SHOTS names."""
        s = self.shot()
        if os.environ.get('JOEY64_SHOTS'):
            os.makedirs(os.environ['JOEY64_SHOTS'], exist_ok=True)
            rgb = bytearray(640 * 480 * 3)
            for c in range(3):
                rgb[c::3] = s[2 - c::4]
            lines = b''.join(b'\0' + rgb[at:at + 1920] for at in range(0, len(rgb), 1920))
            with open('%s/%02d-%s.png' % (os.environ['JOEY64_SHOTS'], next(SHOTS), sys._getframe(1).f_code.co_name), 'wb') as f:
                f.write(b'\x89PNG\r\n\x1a\n')
                for kind, body in ((b'IHDR', struct.pack('>IIBBBBB', 640, 480, 8, 2, 0, 0, 0)), (b'IDAT', zlib.compress(lines)), (b'IEND', b'')):
                    f.write(struct.pack('>I', len(body)) + kind + body + struct.pack('>I', zlib.crc32(kind + body)))
        for y in range(30):
            row = [s[2560 * y0:2560 * (y0 + 1)] for y0 in range(16 * y, 16 * y + 16, 4)]
            out = ''
            for x in range(96):
                a, b = 4 * (x * 640 // 96), 4 * ((x + 1) * 640 // 96)
                p = b''.join(r[a:b] for r in row)
                n = len(p) // 4
                blue, light = sum(p[0::4]) // n, (sum(p[1::4]) + sum(p[2::4])) // (2 * n)
                out += ' .:-=+*#%@'[light * 9 // 255] if blue < 60 else 'abcdefgh'[blue * 7 // 255]
            print('|' + out + '|')


def png(path):
    """A PNG's width, height, bytes a pixel and lines (8 bits a channel, no interlace)."""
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
    data, stride, prev, lines = zlib.decompress(idat), w * bpp, bytearray(w * bpp), []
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
        lines.append(line)
        prev = line
    return w, h, bpp, lines


def png_colours(path):
    w, h, bpp, lines = png(path)
    return w, h, len({bytes(line[i:i + 3]) for line in lines for i in range(0, w * bpp, bpp)})


def sketch(path, across=96, down=30):
    """The picture in letters, for the log: how bright each part is."""
    w, h, bpp, lines = png(path)
    for y in range(down):
        green = [r[1::bpp] for r in lines[y * h // down:(y + 1) * h // down]]
        parts = [b''.join(g[x * w // across:(x + 1) * w // across] for g in green) for x in range(across)]
        print('|' + ''.join(' .:-=+*#%@'[sum(p) // len(p) * 9 // 255] for p in parts) + '|')


def picture_of(play, pattern):
    paths = [p for p in play.files(pattern)]
    assert paths, 'no picture %s' % pattern
    w, h, n = png_colours(max(paths, key=os.path.getmtime))
    assert w >= 160 and h >= 120 and n > 16, 'the picture is blank: %dx%d, %d colours' % (w, h, n)
    return '%dx%d, %d colours' % (w, h, n)


def processes(top):
    """[top] and every process below it."""
    parents = {}
    for stat in glob.glob('/proc/[0-9]*/stat'):
        try:
            with open(stat) as f:
                pid, rest = f.read().split(' ', 1)
            parents[int(pid)] = int(rest.rsplit(')', 1)[1].split()[1])
        except (OSError, IndexError):
            pass
    found = [top]
    for pid in found:
        found += [p for p, parent in parents.items() if parent == pid]
    return found


def memory(top):
    """MiB the processes use: their share of shared pages counted once (PSS), and the part no other process shares or
    the kernel could drop and read back (their own written pages)."""
    pss = own = 0
    for pid in processes(top):
        try:
            with open('/proc/%d/smaps_rollup' % pid) as f:
                kb = {k: int(v) for k, v in re.findall(r'^(\w+): +(\d+) kB', f.read(), re.M)}
        except OSError:
            continue
        pss, own = pss + kb['Pss'], own + kb['Private_Dirty'] + kb.get('Swap', 0)
    return pss / 1024, own / 1024


class Memory:
    """The most the running program used, from one look every 0.1 s."""
    def __init__(self, play):
        self.play, self.most, self.on = play, (0.0, 0.0), True
        self.thread = threading.Thread(target=self.watch, daemon=True)
        self.thread.start()

    def watch(self):
        while self.on and self.play.proc.poll() is None:
            self.most = tuple(map(max, self.most, memory(self.play.proc.pid)))
            time.sleep(0.1)

    def end(self):
        self.on = False
        self.thread.join()
        assert self.most[0] > 50, 'the memory was not read: %s' % (self.most,)
        return 'at most %.0f MiB, %.0f of them its own written pages' % self.most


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
        presses(play, 1)
        assert play.close()[0] == 0
        play.start(play.rom('play test.z64'))
        assert 'going on from its recovery state' in play.output()
        wait('its state', lambda: 'load recovery state: done' in play.output())
        pad.press(P.A)
        presses(play, 2)
        # Select + Start: quit. The quit save is a state with a picture, and the recovery state goes.
        pad.press(P.SELECT, P.START)
        assert play.ends() == 0
        # In Joey64's own storage; the next start (or the library) puts it with the other states.
        assert play.files('quitsave/**/mem') or play.files('states/*.state.auto'), 'no quit save'
        assert not play.files('recovery/**/state'), 'the recovery state is still there after a quit'
        # Continue on Play asks, as it does on Android until it is told otherwise. B: nothing starts.
        play.start(play.rom('play test.z64'), running=False)
        wait('the question', lambda: 'first frame presented' in play.output())
        time.sleep(1)
        assert 'game: running' not in play.output()
        pad.press(P.B)
        assert play.ends() == 0
        assert 'closed without an answer' in play.output()
        assert play.save().presses == 2
        # A: the first answer, the quit save.
        play.start(play.rom('play test.z64'), running=False)
        wait('the question', lambda: 'first frame presented' in play.output())
        time.sleep(1)
        pad.press(P.A)
        wait('running game', lambda: 'game: running' in play.output())
        assert 'picked auto' in play.output()
        wait('100 pictures', lambda: play.drawn() >= 100)
        pad.press(P.A)
        presses(play, 3)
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
    with built_in() as pad, Screen() as screen, Play() as play:
        play.start(play.rom('play test.z64'), **screen.env)
        wait('first save', play.save)
        with second() as two:
            # A card asks which player it is, over the paused game. Down, A: Player 2.
            wait('the card', lambda: 'asking which player' in play.output())
            stopped(play)
            time.sleep(0.5)
            screen.sketch()
            two.push(P.HAT_Y, 1)
            time.sleep(0.3)
            screen.sketch()
            two.press(P.A)
            wait('the answer', lambda: 'Test second controller is player 2' in play.output(), 10)
            moving(play)
            two.press(P.X)
            wait('its press as player 2', lambda: play.save().seen[1] != 0)
            assert play.save().presses == 0, 'its press reached player 1'
            two.send(P.KEY, P.X, 1)
        # Gone in the middle of a press: the game waits, and asks. Down, A: on without them.
        wait('it leaving', lambda: 'disconnected, the game waits for it' in play.output())
        stopped(play)
        time.sleep(0.5)
        screen.sketch()
        pad.push(P.HAT_Y, 1)
        pad.press(P.A)
        moving(play)
        assert play.save().presses == 0, 'the answer reached the game'
        pad.press(P.A)
        wait("player 1's press after it", lambda: play.save().presses == 1)
        assert play.close()[0] == 0


@test
def the_menu_is_over_the_game():
    """Hotkey + Y: the game stops and the menu is on the screen; nothing pressed in it is the game's; A goes on."""
    with built_in() as pad, Screen() as screen, Play() as play:
        play.start(play.rom('rdp test.z64'), **screen.env)
        wait('first save', lambda: play.save('rdp test.srm'))
        the_menu(pad, screen, play)
        assert play.close()[0] == 0


@test
def fast_forward_and_the_stats():
    """Hotkey + R2: faster than the console, and back; hotkey + X: the stats over the running game, and gone again."""
    with built_in() as pad, Screen() as screen, Play() as play:
        play.start(play.rom('rdp test.z64'), **screen.env)
        wait('the game on the screen', lambda: screen.colours() >= 6)
        time.sleep(5)

        def speeds():
            return [float(n) for n in re.findall(r'stats: ([\d.]+) emu fps', play.output())]

        def toggle():
            pad.send(P.KEY, P.SELECT, 1)
            time.sleep(0.1)
            pad.push(P.RT, 255)
            pad.send(P.KEY, P.SELECT, 0)
        toggle()
        wait('fast-forward', lambda: speeds() and speeds()[-1] > 90, 20)
        fast = speeds()[-1]
        screen.sketch()
        toggle()
        wait('the speed of the console', lambda: speeds()[-1] < 70, 20)
        wait('nothing over the game', lambda: screen.blue() < 100, 10)
        pad.press(P.SELECT, P.X)
        wait('the stats', lambda: screen.blue() > 100, 10)
        time.sleep(1)
        screen.sketch()
        assert is_moving(play), 'the stats stopped the game'
        assert play.close()[0] == 0
        return '%d frames a second in fast-forward' % fast


def the_menu(pad, screen, play):
    wait('the game on the screen', lambda: screen.colours() >= 6)
    time.sleep(5)  # the pop-ups of a start
    was = screen.blue()
    assert was < 300, 'something is over the game: %d' % was
    screen.sketch()
    pad.press(P.SELECT, P.Y)
    wait('the menu on the screen', lambda: screen.blue() > 1000)
    stopped(play)
    time.sleep(0.5)
    screen.sketch()
    before = play.save('rdp test.srm').presses
    # Down to Save state, in, B back out: another page, and the menu again.
    menu = screen.shot()
    pad.push(P.HAT_Y, 1)
    pad.press(P.A)
    wait('the slots', lambda: differs(menu, screen.shot()) > 5000)
    time.sleep(0.5)
    screen.sketch()
    pad.press(P.A)  # into the first of them; the game goes on by itself, or waits for B
    wait('the state', lambda: play.files('states/rdp test.state*'))
    for _ in range(3):
        if not is_moving(play):
            pad.press(P.B)
    moving(play)
    wait('the picture without the menu', lambda: screen.blue() < 300)
    # The slots again: the first has the game's picture, the one thing there as bright as the game was.
    pad.press(P.SELECT, P.Y)
    wait('the menu again', lambda: screen.blue() > 1000)
    stopped(play)
    pad.push(P.HAT_Y, 1)
    pad.press(P.A)
    time.sleep(1)
    screen.sketch()
    assert screen.bright() > 500, "no picture of the state: %d" % screen.bright()
    for _ in range(3):
        if not is_moving(play):
            pad.press(P.B)
    moving(play)
    wait('the picture without the menu', lambda: screen.blue() < 300)
    time.sleep(1)
    assert play.save('rdp test.srm').presses == before, 'a press in the menu reached the game'
    pad.press(P.A)
    wait('a press in the game', lambda: play.save('rdp test.srm').presses == before + 1)
    # A pop-up comes over the running game, and goes.
    pad.press(P.SELECT, P.R1)
    wait('the pop-up', lambda: screen.blue() > 300)
    assert is_moving(play), 'a pop-up stopped the game'
    screen.sketch()
    wait('the pop-up gone', lambda: screen.blue() < 300)


def settings(**values):
    """Joey64's settings file (an Android DataStore): True, or a list of one string."""
    def field(kind, body):
        assert len(body) < 128
        return bytes([kind, len(body)]) + body
    return b''.join(field(10, field(10, k.encode()) + field(18, b'\x08\x01' if v is True else field(50, field(10, v[0].encode()))))
                    for k, v in values.items())


def library_there(play):
    """The first run is over, and its games folder is the test's."""
    data = os.path.join(play.env()['JOEY64_HOME'], 'files/datastore')
    os.makedirs(data)
    with open(data + '/launcher_settings.preferences_pb', 'wb') as f:
        f.write(settings(rom_folders=[play.roms], import_asked=True, data_asked=True, setup_done=True))


@test
def everything_is_the_right_way_up():
    """The game, the menu's hints and the library's tabs, with GL and Vulkan, as the panel is turned."""
    def yellow(b, g, r):
        return b < 60 and g > 150 and r > 200

    def light(b, g, r):
        return b > 150 and g > 150 and r > 150

    def edge(x, y):
        return x < 32 or x >= 608 or y < 32 or y >= 448

    # Where the picture's top is on the panel: across or down, and to which side. 90 is DRM's "Left Side Up".
    for turn, axis, sign in ((0, 1, -1), (180, 1, 1), (90, 0, -1), (270, 0, 1)):
        found = {}
        for name, env in (('gl', {}), ('vulkan', LAVAPIPE)):
            with built_in() as pad, Screen() as screen, Play() as play:
                play.start(play.rom('rdp test.z64'), **screen.env, **env, JOEY64_ROTATION=str(turn))
                assert ('renderer: parallel' in play.output()) == (name == 'vulkan')
                wait('the game on the screen', lambda: screen.colours() >= 6)
                time.sleep(5)
                screen.sketch()
                found[name + ' game'] = screen.middle(yellow)[axis]
                pad.press(P.SELECT, P.Y)
                wait('the menu on the screen', lambda: screen.blue() > 1000)
                time.sleep(1)
                screen.sketch()
                found[name + ' menu'] = -screen.middle(light, edge)[axis]  # the hints are at the bottom
                pad.press(P.B)
                assert play.close()[0] == 0
        with built_in() as pad, Screen() as screen, Play() as play:
            play.rom('rdp test.z64')
            library_there(play)
            play.start(running=False, **screen.env, JOEY64_ROTATION=str(turn))
            wait('the library', lambda: 'first frame presented' in play.output())
            time.sleep(4)
            pad.press(P.B)  # "Help make Joey64 better?": no
            time.sleep(1)
            screen.sketch()
            found['library'] = screen.middle(yellow, edge)[axis]
            assert play.close()[0] == 0
        print(turn, found)
        assert {v > 0 for v in found.values()} == {sign > 0}, '%d: %s' % (turn, found)


@test
def the_library_starts_a_game_and_is_there_after_it():
    """Its own library lists the ROMs folder; A plays; the quit hotkey is back in the library, which goes on from there."""
    with built_in() as pad, Screen() as screen, Play() as play:
        play.rom('rdp test.z64')
        library_there(play)
        play.start(running=False, **screen.env)

        def frames(n):
            wait('library %d' % n, lambda: play.output().count('first frame presented') >= n)

        def listed():
            return any(b'rdp test.z64' in open(f, 'rb').read() for f in glob.glob(play.env()['JOEY64_HOME'] + '/files/library.db*'))

        def games(n):
            wait('game %d' % n, lambda: play.output().count('game: running') >= n, 20)
        frames(1)
        wait('the game in the library', listed)
        time.sleep(3)
        screen.sketch()
        pad.press(P.B)  # "Help make Joey64 better?": no
        time.sleep(1)
        # Up to the tabs and down again, on the game: the D-pad moves in the library.
        game = screen.shot()
        pad.push(P.HAT_Y, -1)
        time.sleep(0.5)
        screen.sketch()
        assert differs(game, screen.shot()) > 1000, 'the D-pad moves nothing'
        for _ in range(3):
            pad.push(P.HAT_Y, 1)
        time.sleep(0.5)
        screen.sketch()
        pad.press(P.A)
        try:
            games(1)
        except AssertionError:
            screen.sketch()
            raise
        assert 'from the library' in play.output()
        wait('the game on the screen', lambda: screen.blue() < 300 and screen.colours() >= 6)
        wait('first save', lambda: play.save('rdp test.srm'))
        wait('100 pictures', lambda: play.drawn() >= 100)
        pad.press(P.A)
        wait('the press', lambda: play.save('rdp test.srm').presses == 1)
        pad.press(P.SELECT, P.START)
        frames(2)
        assert play.proc.poll() is None
        assert play.files('quitsave/**/mem') or play.files('states/*.state.auto*'), 'no quit save'
        time.sleep(3)
        screen.sketch()
        # The library has the same question as a frontend's start; its first answer is the quit save.
        pad.press(P.A)
        time.sleep(1.5)
        screen.sketch()
        print('files:', play.files('states/*'), play.files('quitsave/**/*'))
        assert screen.bright() > 300, "no picture of the quit save: %d" % screen.bright()
        if play.output().count('game start: ') < 2:
            pad.press(P.A)
        games(2)
        wait('100 pictures', lambda: play.drawn() >= 100)
        pad.press(P.A)
        wait('one press more', lambda: play.save('rdp test.srm').presses == 2)
        code, _ = play.close()
        assert code == 0, 'exit %d' % code


def differs(a, b):
    return sum(1 for i in range(0, len(a), 4) if a[i:i + 3] != b[i:i + 3])


def is_moving(play):
    at = play.drawn()
    time.sleep(2.5)  # the count is written once a second
    return play.drawn() > at


def stopped(play):
    wait('the game to stop', lambda: not is_moving(play))


def moving(play):
    wait('the game to go on', lambda: is_moving(play))


@test
def vulkan_plays_when_there_is_a_device():
    """parallel-RDP on lavapipe: the RDP's picture on the screen, the menu over it, and a state picture."""
    with built_in() as pad, Screen() as screen, Play() as play:
        play.start(play.rom('rdp test.z64'), **screen.env, **LAVAPIPE)
        assert 'renderer: parallel' in play.output()
        wait('first save', lambda: play.save('rdp test.srm'))
        the_menu(pad, screen, play)
        assert play.close()[0] == 0
        assert 'GLideN64' not in play.output().split('renderer: parallel')[1], 'it did not stay on Vulkan'


@test
def vulkan_that_fails_is_gliden64():
    """No window for it, no device, no swapchain, and a driver that takes the process with it: the game plays."""
    with Play() as play:
        def with_gliden64(says, **more):
            def fails():
                play.start(play.rom('rdp test.z64'), running=False, **{**LAVAPIPE, **more})
                wait(says, lambda: says in play.output())
                if crash:
                    assert play.ends() != 0
                    plays()
                else:
                    pictures()

            def pictures():
                wait('pictures with GLideN64', lambda: re.search('renderer: gliden64|GLideN64 instead', play.output())
                     and play.drawn() >= 100)
                assert play.close()[0] == 0

            def plays():
                play.start(play.rom('rdp test.z64'), **{**LAVAPIPE, **more})
                assert 'renderer: parallel' not in play.output(), 'the driver that failed was tried again'
                assert 'showed no picture: GLideN64' in play.output()
                pictures()

            crash = more.get('J64_BAD_VULKAN') == 'crash'
            home = play.env()['JOEY64_HOME']
            shutil.rmtree(home, ignore_errors=True)
            fails()
            if crash:
                fails()  # what ends a process once need not be the driver
            plays()
            plays()
            # Picked in Settings: once more, and not again for the same pick.
            os.makedirs(home + '/files/video', exist_ok=True)
            with open(home + '/files/video/all.json', 'w') as f:
                f.write('{"renderer": "parallel"}')
            fails()
            plays()

        with_gliden64('GLideN64 instead')  # SDL's offscreen driver has no Vulkan
        with Screen() as screen:
            layer = os.path.join(play.home, 'layer')
            os.mkdir(layer)
            here = os.path.dirname(os.path.abspath(__file__))
            subprocess.run(['cc', '-shared', '-fPIC', '-o', layer + '/libbad_vulkan.so', here + '/bad_vulkan.c'], check=True)
            with open(layer + '/bad.json', 'w') as f:
                json.dump({'file_format_version': '1.2.0', 'layer': {
                    'name': 'VK_LAYER_J64_bad', 'type': 'GLOBAL', 'library_path': layer + '/libbad_vulkan.so',
                    'api_version': '1.3.0', 'implementation_version': '1', 'description': 'a driver that fails'}}, f)
            broken = {**screen.env, 'VK_LAYER_PATH': layer, 'VK_INSTANCE_LAYERS': 'VK_LAYER_J64_bad'}
            with_gliden64('Vulkan has no device for the game', J64_BAD_VULKAN='device', **broken)
            with_gliden64('Vulkan can show nothing on this display', J64_BAD_VULKAN='swapchain', **broken)
            with_gliden64('bad_vulkan: down it goes', J64_BAD_VULKAN='crash', **broken)


@test
def the_exit_code_says_why_nothing_started():
    """2 for a file that can't be a game, before anything starts; 3 for one that isn't; 4 beside another; 5 with no screen."""
    with Play() as play:
        for name in ('empty.z64', 'notes.txt', 'folder.z64/x'):
            path = os.path.join(play.roms, name)
            os.makedirs(os.path.dirname(path), exist_ok=True)
            open(path, 'wb').close()
        with zipfile.ZipFile(os.path.join(play.roms, 'no game.zip'), 'w') as z:
            z.writestr('readme.txt', 'nothing to play here')
        for name, code, says in (('gone.z64', 2, 'no such game file'), ('notes.txt', 2, 'is not a game file'),
                                 ('folder.z64', 2, 'is a folder'), ('empty.z64', 3, 'empty.z64 did not start'),
                                 ('no game.zip', 3, 'no game.zip did not start')):
            play.start(os.path.join(play.roms, name), running=False)
            assert play.ends(60) == code, '%s: exit %s, not %d' % (name, play.proc.returncode, code)
            assert says in play.output(), '%s: it did not say "%s"' % (name, says)
        game = play.rom('play test.z64')
        play.start(game, running=False, SDL_VIDEODRIVER='x11', DISPLAY='')
        assert play.ends(60) == 5, 'exit %s with no screen' % play.proc.returncode
        play.start(game)
        first, log = play.proc, play.logfile
        play.start(game, running=False)
        assert play.ends(60) == 4, 'exit %s beside another' % play.proc.returncode
        assert 'already running (pid %d)' % first.pid in play.output()
        play.proc, play.logfile = first, log
        wait('the first one playing on', lambda: play.drawn() >= 100)
        assert play.close()[0] == 0


@test
def how_long_a_start_takes_and_what_it_uses():
    """Figures for the run's page; it fails only when they can't be had."""
    with Play() as play:
        took, closing = [], []
        for _ in range(4):
            play.start(play.rom('play test.z64'))
            used = Memory(play)
            took.append(int(wait('first picture', lambda: re.search(r'first picture (\d+) ms', play.output())).group(1)))
            wait('600 pictures', lambda: play.drawn() >= 600)
            use = used.end()
            code, closed = play.close()
            assert code == 0, 'exit %d' % code
            closing.append(closed)
        measured('start to first picture: %.1f s the first time, then %s s' % (
            took[0] / 1000, ', '.join('%.1f' % (t / 1000) for t in took[1:])))
        measured('memory in a game: ' + use)
        measured('closing, SIGTERM to exit: %s s' % ', '.join('%.1f' % t for t in closing))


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


def measured(line):
    print('MEASURED ' + line, flush=True)


@test
def a_crash_keeps_the_save():
    """The process gets a crash's signal right after a press: the host writes the save on the way out."""
    with built_in() as pad, Play() as play:
        play.start(play.rom('play test.z64'))
        wait('first save', play.save)
        pad.press(P.A)
        wait('the press', lambda: play.save().presses == 1)
        pad.press(P.A)
        jvm = [p for p in processes(play.proc.pid) if p != play.proc.pid]
        assert len(jvm) == 1, jvm
        os.kill(jvm[0], signal.SIGSEGV)
        code = play.ends()
        assert code in (128 + signal.SIGSEGV, 128 + signal.SIGABRT), 'exit %d' % code
        assert 'crash flush: signal' in play.output(), 'the host did not see the crash'
        assert play.save().presses == 2, 'the last press is lost'
        assert play.files('logs/*-crash.txt'), 'no record of the crash for the next start'


def main():
    failed = []
    only = sys.argv[2:]
    assert set(only) <= {t.__name__ for t in TESTS}, 'no such test: %s' % only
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
