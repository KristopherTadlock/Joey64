"""A controller made with /dev/uinput: the kernel shows it to Joey64 as any other."""
import fcntl
import os
import struct
import time

SYN, KEY, ABS = 0, 1, 3
A, B, X, Y, L1, R1, SELECT, START, GUIDE, L3, R3 = 304, 305, 307, 308, 310, 311, 314, 315, 316, 317, 318
LX, LY, LT, RX, RY, RT, HAT_X, HAT_Y = 0, 1, 2, 3, 4, 5, 16, 17
UI_SET_EVBIT, UI_SET_KEYBIT, UI_SET_ABSBIT = 0x40045564, 0x40045565, 0x40045567
UI_DEV_CREATE, UI_DEV_DESTROY = 0x5501, 0x5502
BUS_USB, BUS_HOST = 3, 0x19  # a pad plugged in; a handheld's own controls


class Pad:
    def __init__(self, name, bus, vendor, product):
        self.fd = os.open('/dev/uinput', os.O_WRONLY | os.O_NONBLOCK)
        for kind in (KEY, ABS):
            fcntl.ioctl(self.fd, UI_SET_EVBIT, kind)
        for code in (A, B, X, Y, L1, R1, SELECT, START, GUIDE, L3, R3):
            fcntl.ioctl(self.fd, UI_SET_KEYBIT, code)
        lo, hi = [0] * 64, [0] * 64
        for axis in (LX, LY, RX, RY):
            lo[axis], hi[axis] = -32768, 32767
        for axis in (LT, RT):
            hi[axis] = 255
        for axis in (HAT_X, HAT_Y):
            lo[axis], hi[axis] = -1, 1
        for axis in (LX, LY, LT, RX, RY, RT, HAT_X, HAT_Y):
            fcntl.ioctl(self.fd, UI_SET_ABSBIT, axis)
        none = [0] * 64
        os.write(self.fd, struct.pack('80sHHHHI', name.encode(), bus, vendor, product, 0x110, 0)
                 + struct.pack('256i', *hi, *lo, *none, *none))
        fcntl.ioctl(self.fd, UI_DEV_CREATE)

    def send(self, kind, code, value):
        os.write(self.fd, struct.pack('qqHHi', 0, 0, kind, code, value) + struct.pack('qqHHi', 0, 0, SYN, 0, 0))

    def press(self, *codes, hold=0.12):
        """Down in order, held, up in the other order; then the same time of nothing."""
        for c in codes:
            self.send(KEY, c, 1)
            time.sleep(0.05)
        time.sleep(hold)
        for c in reversed(codes):
            self.send(KEY, c, 0)
        time.sleep(hold)

    def close(self):
        if self.fd >= 0:
            fcntl.ioctl(self.fd, UI_DEV_DESTROY)
            os.close(self.fd)
            self.fd = -1

    __enter__ = lambda self: self
    __exit__ = lambda self, *a: self.close()
