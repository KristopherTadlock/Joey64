#!/usr/bin/env python3
"""Makes the N64 game the end-to-end play test runs: ours, from this file alone.

It has no code or data of anyone else's. The boot code at 0x40 is four
instructions' worth of "copy the program, jump to it"; the program below is
assembled here, instruction by instruction. What it does, each frame:

- draws moving colour bars into a 320x240 picture,
- plays a square wave,
- reads the four controllers,
- keeps its save (SRAM, 32 bytes) up to date when something in it changed.

The save, big-endian words: "JY64", times player 1 pressed A, times the game
was started with this save, player 1's last stick position that wasn't the
middle (x and y, a byte each), then for each player every button ever seen.

A file whose name begins with "rdp" is the same game with its picture drawn by
the RDP: rectangles, none of them with any blue in it, one of which moves. What
is on the screen with blue in it is then not the game's.

    make_rom.py OUT.z64 [OUT.n64 OUT.v64 OUT.zip]
"""
import os
import struct
import sys
import zipfile

ZERO, V0, T0, T1, T2, T3, T4, T5, T6, T7 = 0, 2, 8, 9, 10, 11, 12, 13, 14, 15
S0, S1, S2, S3, S4, S5, S6, S7, T8, T9 = 16, 17, 18, 19, 20, 21, 22, 23, 24, 25

PICTURE, SOUND, SAVE, JOY = 0x100000, 0x180000, 0x200000, 0x210000
LISTS, LIST_SIZE = 0x8000, 0x400  # in the program's 64 KiB, which start at 0x1000
MAGIC = 0x4A593634
ROM_SIZE = 0x200000


class Asm:
    def __init__(self, base):
        self.base, self.words, self.labels, self.fix = base, [], {}, []

    def label(self, name): self.labels[name] = len(self.words)
    def w(self, word): self.words.append(word & 0xFFFFFFFF)
    def i(self, op, rs, rt, imm): self.w(op << 26 | rs << 21 | rt << 16 | imm & 0xFFFF)
    def r(self, fn, rs, rt, rd, sa=0): self.w(rs << 21 | rt << 16 | rd << 11 | sa << 6 | fn)
    def nop(self): self.w(0)
    def li(self, r, v): self.i(15, 0, r, v >> 16); self.i(13, r, r, v)
    def addiu(self, rt, rs, imm): self.i(9, rs, rt, imm)
    def andi(self, rt, rs, imm): self.i(12, rs, rt, imm)
    def lw(self, rt, off, rs): self.i(35, rs, rt, off)
    def sw(self, rt, off, rs): self.i(43, rs, rt, off)
    def addu(self, rd, rs, rt): self.r(33, rs, rt, rd)
    def or_(self, rd, rs, rt): self.r(37, rs, rt, rd)
    def srl(self, rd, rt, sa): self.r(2, 0, rt, rd, sa)
    def sll(self, rd, rt, sa): self.r(0, 0, rt, rd, sa)
    def beq(self, rs, rt, to): self.fix.append((len(self.words), to)); self.i(4, rs, rt, 0); self.nop()
    def bne(self, rs, rt, to): self.fix.append((len(self.words), to)); self.i(5, rs, rt, 0); self.nop()
    def jr(self, rs): self.r(8, rs, 0, 0); self.nop()

    def bytes(self):
        for at, to in self.fix:
            self.words[at] |= (self.labels[to] - at - 1) & 0xFFFF
        return b''.join(struct.pack('>I', w) for w in self.words)

    def wait_clear(self, name, reg_base, off, mask):
        """Until none of [mask] is set in a device's status."""
        self.label(name)
        self.lw(T0, off, reg_base); self.andi(T0, T0, mask); self.bne(T0, ZERO, name)

    def pi_dma(self, name, cart, ram, length, to_cart):
        self.li(T0, ram); self.sw(T0, 0x00, S3)
        self.li(T0, cart); self.sw(T0, 0x04, S3)
        self.li(T0, length - 1); self.sw(T0, 0x08 if to_cart else 0x0C, S3)
        self.wait_clear(name, S3, 0x10, 3)


def boot():
    """Runs from the RSP's memory: the program to 0x1000, then into it."""
    a = Asm(0xA4000040)
    a.li(S3, 0xA4600000)
    a.wait_clear('idle', S3, 0x10, 3)
    a.pi_dma('copy', 0x10001000, 0x1000, 0x10000, False)
    a.li(T0, 0x80001000)
    a.jr(T0)
    return a.bytes()


def colour(red, green):
    """5 bits each, no blue; two pixels of it."""
    return (red << 11 | green << 6 | 1) * 0x10001


def display_list(step):
    """RDP commands: eight stripes over the whole picture, and a square that is somewhere else at each [step]."""
    w = [0xEF300000, 0,                                # fill mode
         0xED000000, 320 * 4 << 12 | 240 * 4,          # scissor
         0xFF000000 | 2 << 19 | 319, PICTURE]          # 16-bit colour image

    def fill(x0, y0, x1, y1, c):
        w.extend((0xF7000000, c, 0xF6000000 | (x1 - 1) * 4 << 12 | (y1 - 1) * 4, x0 * 4 << 12 | y0 * 4, 0xE7000000, 0))
    for i in range(8):
        fill(40 * i, 0, 40 * i + 40, 240, colour(4 * i, 31 - 4 * i))
    fill(40 + 60 * step, 40, 80 + 60 * step, 80, colour(31, 31))  # above the middle: which way is up shows
    w += (0xE9000000, 0)                               # sync full
    out = struct.pack('>%dI' % len(w), *w)
    assert len(out) <= LIST_SIZE
    return out


def program(rdp=False):
    a = Asm(0x80001000)
    a.li(S0, 0xA4400000)  # VI
    a.li(S1, 0xA4500000)  # AI
    a.li(S2, 0xA4800000)  # SI
    a.li(S3, 0xA4600000)  # PI
    a.li(S6, 0xA0000000 | SAVE)
    a.li(T8, 0xA0000000 | JOY)
    a.addiu(S4, ZERO, 0)  # frames
    a.addiu(S5, ZERO, 0)  # A held last frame

    # The save's bus, then the save.
    for off, v in ((0x24, 5), (0x28, 12), (0x2C, 13), (0x30, 2)):
        a.addiu(T0, ZERO, v); a.sw(T0, off, S3)
    a.pi_dma('load', 0x08000000, SAVE, 32, False)
    a.li(T1, MAGIC)
    a.lw(T0, 0, S6)
    a.beq(T0, T1, 'saved')
    a.sw(T1, 0, S6)
    for off in range(4, 32, 4):
        a.sw(ZERO, off, S6)
    a.label('saved')
    a.lw(T0, 8, S6); a.addiu(T0, T0, 1); a.sw(T0, 8, S6)
    a.addiu(S7, ZERO, 1)  # to be written

    # A square wave: 1472 bytes of stereo 16-bit samples, 32 up and 32 down.
    a.li(T0, 0xA0000000 | SOUND); a.addiu(T1, T0, 1472)
    a.li(T2, 0x20002000); a.li(T3, 0xE000E000)
    a.label('wave')
    a.srl(T4, T0, 7); a.andi(T4, T4, 1)
    a.beq(T4, ZERO, 'up')
    a.sw(T3, 0, T0)
    a.beq(ZERO, ZERO, 'next')
    a.label('up')
    a.sw(T2, 0, T0)
    a.label('next')
    a.addiu(T0, T0, 4)
    a.bne(T0, T1, 'wave')
    a.addiu(T0, ZERO, 1); a.sw(T0, 0x08, S1)
    a.li(T0, 2207); a.sw(T0, 0x10, S1)  # 22050 Hz
    a.addiu(T0, ZERO, 15); a.sw(T0, 0x14, S1)

    # 320x240, 16 bits, NTSC.
    for off, v in ((0x00, 0x202), (0x04, PICTURE), (0x08, 320), (0x0C, 0x200), (0x14, 0x3E52239), (0x18, 0x20D),
                   (0x1C, 0xC15), (0x20, 0xC150C15), (0x24, 0x6C02EC), (0x28, 0x2501FF), (0x2C, 0xE0204),
                   (0x30, 0x200), (0x34, 0x400)):
        a.li(T0, v); a.sw(T0, off, S0)
    a.li(T9, 0xA4300000)  # MI

    a.label('frame')
    a.lw(T0, 0x08, T9); a.andi(T0, T0, 8); a.beq(T0, ZERO, 'frame')
    a.sw(ZERO, 0x10, S0)  # seen
    a.addiu(S4, S4, 1)

    a.lw(T0, 0x0C, S1); a.srl(T0, T0, 31); a.bne(T0, ZERO, 'full')
    a.li(T0, SOUND); a.sw(T0, 0, S1)
    a.addiu(T0, ZERO, 1472); a.sw(T0, 4, S1)
    a.label('full')

    # Four "read the buttons", then the end mark.
    a.li(T0, 0xFF010401); a.addiu(T1, ZERO, -1)
    for p in range(4):
        a.sw(T0, 8 * p, T8); a.sw(T1, 8 * p + 4, T8)
    a.li(T0, 0xFE000000); a.sw(T0, 32, T8)
    for off in range(36, 60, 4):
        a.sw(ZERO, off, T8)
    a.addiu(T0, ZERO, 1); a.sw(T0, 60, T8)
    a.li(T0, JOY); a.sw(T0, 0, S2)
    a.li(T0, 0x1FC007C0); a.sw(T0, 0x10, S2)
    a.wait_clear('asked', S2, 0x18, 3)
    a.li(T0, JOY + 64); a.sw(T0, 0, S2)
    a.li(T0, 0x1FC007C0); a.sw(T0, 0x04, S2)
    a.wait_clear('told', S2, 0x18, 3)

    for p in range(4):
        end = 'player%d' % p
        a.lw(T2, 64 + 8 * p, T8); a.andi(T2, T2, 0xC000); a.bne(T2, ZERO, end)  # no controller there
        a.lw(T1, 68 + 8 * p, T8)
        a.srl(T3, T1, 16)
        a.lw(T4, 16 + 4 * p, S6); a.or_(T5, T4, T3)
        a.beq(T5, T4, 'seen%d' % p)
        a.sw(T5, 16 + 4 * p, S6); a.addiu(S7, ZERO, 1)
        a.label('seen%d' % p)
        if p == 0:
            a.andi(T4, T1, 0xFFFF)
            a.beq(T4, ZERO, 'middle')
            a.lw(T5, 12, S6); a.beq(T4, T5, 'middle')
            a.sw(T4, 12, S6); a.addiu(S7, ZERO, 1)
            a.label('middle')
            a.srl(T3, T1, 31)
            a.beq(T3, S5, 'held')
            a.addu(S5, T3, ZERO)
            a.beq(T3, ZERO, 'held')
            a.lw(T4, 4, S6); a.addiu(T4, T4, 1); a.sw(T4, 4, S6); a.addiu(S7, ZERO, 1)
            a.label('held')
        a.label(end)

    a.beq(S7, ZERO, 'kept')
    a.pi_dma('save', 0x08000000, SAVE, 32, True)
    a.addiu(S7, ZERO, 0)
    a.label('kept')

    if rdp:
        # The list for this quarter of a second.
        a.li(T1, 0xA4100000)
        a.srl(T2, S4, 4); a.andi(T2, T2, 3); a.sll(T2, T2, 10)
        a.li(T0, 0x1000 + LISTS); a.addu(T2, T2, T0)
        a.addiu(T0, ZERO, 0x15); a.sw(T0, 0x0C, T1)  # from RDRAM; not frozen, not flushing
        a.sw(T2, 0x00, T1)
        a.addiu(T2, T2, len(display_list(0))); a.sw(T2, 0x04, T1)
        a.beq(ZERO, ZERO, 'frame')
        code = a.bytes()
        assert len(code) <= LISTS
        return code.ljust(LISTS, b'\0') + b''.join(display_list(i).ljust(LIST_SIZE, b'\0') for i in range(4))

    # Bars, moving with the frame and changing with every press of A.
    a.li(T0, 0xA0000000 | PICTURE); a.li(T1, 0xA0000000 | PICTURE + 320 * 240 * 2)
    a.li(T3, 0x00420842)
    a.sll(T2, S4, 6)
    a.lw(T4, 4, S6); a.sll(T4, T4, 12); a.addu(T2, T2, T4)
    a.label('draw')
    a.sw(T2, 0, T0); a.addiu(T0, T0, 4); a.addu(T2, T2, T3)
    a.bne(T0, T1, 'draw')
    a.beq(ZERO, ZERO, 'frame')
    return a.bytes()


def rom(rdp=False):
    head = struct.pack('>IIIIIII', 0x80371240, 0xF, 0x80001000, 0x1444, 0x4A6F6579, 0x36342045, 0) + b'\0' * 4
    head += b'JOEY64 PLAY TEST    ' + b'\0' * 7 + b'X' + b'ED' + b'E' + b'\x30'  # homebrew header: SRAM
    assert len(head) == 0x40
    b = boot()
    assert len(b) <= 0xFC0
    p = program(rdp)
    assert len(p) <= 0x10000
    out = (head + b).ljust(0x1000, b'\0') + p
    return out.ljust(ROM_SIZE, b'\0')


def swapped(data, n):
    """[data] with the bytes of every [n] reversed."""
    out = bytearray(len(data))
    for i in range(n):
        out[i::n] = data[n - 1 - i::n]
    return bytes(out)


def main(paths):
    for path in paths:
        z64 = rom(os.path.basename(path).startswith('rdp'))
        if path.endswith('.zip'):
            with zipfile.ZipFile(path, 'w', zipfile.ZIP_DEFLATED) as z:
                z.writestr('readme.txt', 'Not a game.')
                z.writestr('play test.z64', z64)
            continue
        data = swapped(z64, 4) if path.endswith('.n64') else swapped(z64, 2) if path.endswith('.v64') else z64
        with open(path, 'wb') as f:
            f.write(data)


if __name__ == '__main__':
    main(sys.argv[1:])
