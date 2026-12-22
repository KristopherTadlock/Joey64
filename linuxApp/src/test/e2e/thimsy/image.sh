#!/bin/bash
# image.sh TARBALL: installs a Joey64 release on this machine the way thimsy-os's
# package and image do, with the parts of a Thimsy device joey64-run looks at. For
# a throwaway aarch64 runner only, as root: it writes to /usr, /storage and /run.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
tarball=$1

# linux/package/joey64: the tarball's own folder in /usr/lib/joey64, a link in /usr/bin.
# The image gives every file one time (mkfs.erofs -T) and is mounted read-only.
install -d /usr/lib/joey64
tar -xzf "$tarball" -C /usr/lib/joey64 --strip-components=1 --no-same-owner
find /usr/lib/joey64 -exec touch -h -d @1700000000 {} +
mount --bind /usr/lib/joey64 /usr/lib/joey64
mount -o remount,bind,ro /usr/lib/joey64
if touch /usr/lib/joey64/written 2>/dev/null; then echo "::error::the install can be written to"; exit 1; fi
ln -s ../lib/joey64/bin/joey64 /usr/bin/joey64
install -d /usr/share/thimsy/joey64
install -m 0755 "$here/joey64-run" /usr/share/thimsy/joey64/
install -m 0644 "$here/first-run.sh" "$here/seed.sh" /usr/share/thimsy/joey64/

# Games run as nano, whose home folder in the passwd file is no use to it.
useradd --no-create-home --home-dir / --groups input,video,render,audio nano

# The data partition: these folders are nano's, the rest is root's (S00base).
install -d /storage /storage/.config
install -d -o nano -g nano /storage/.local /storage/.local/share /storage/.cache

# The card's games drive: a FAT partition of the boot disk.
truncate -s 256M /var/tmp/card.img
echo 'type=c' | sfdisk --quiet /var/tmp/card.img
disk=$(losetup --find --show --partscan /var/tmp/card.img)
udevadm settle
mkfs.vfat "${disk}p1" > /dev/null
install -d /storage/1A2B-3C4D
mount -t vfat -o "uid=$(id -u nano),gid=$(id -g nano),umask=007,utf8" "${disk}p1" /storage/1A2B-3C4D
install -d /run/thimsy
echo "BOOT_DISK=${disk#/dev/}" > /run/thimsy/bootdisk
echo rk3566 > /run/thimsy/family

# What the 1 GB device reports, for the supervisor's choice of heap.
printf 'MemTotal:         1003520 kB\nMemAvailable:      700000 kB\n' > /run/thimsy/meminfo
