"""Checks that what dittoCODE ships for Linux loads on every Linux it means to run on: glibc-check.py <file or directory>...

An x86-64 Linux program or library names the glibc each symbol it takes was made for, that of the machine it was linked on, and
does not load where glibc is older: the library of 0.12.0, linked on GitHub's Ubuntu 26.04, asked for 2.43 (CODE-30).
This reads every one at the paths given, in the jars and other archives there too, and fails where one asks for a newer
glibc than OLDEST, or where it finds none to check.
"""
import io
import os
import re
import struct
import sys
import zipfile

# RHEL 8, Debian 10 and Ubuntu 20.04 have it or a newer one. Nothing older would do: the rust-analyzer that ships needs it.
OLDEST = (2, 28)

VERSIONS_NEEDED = 0x6FFFFFFE


def glibc(data):
    """The newest glibc the 64-bit ELF file [data] asks for; None where it asks for none."""
    sections, = struct.unpack_from("<Q", data, 0x28)
    size, count = struct.unpack_from("<HH", data, 0x3A)
    headers = [struct.unpack_from("<IIQQQQIIQQ", data, sections + i * size) for i in range(count)]
    newest = None
    for _, kind, _, _, at, _, link, entries, _, _ in headers:
        if kind != VERSIONS_NEEDED:
            continue
        names = headers[link][4]
        for _ in range(entries):
            _, versions, _, first, following = struct.unpack_from("<HHIII", data, at)
            version = at + first
            for _ in range(versions):
                _, _, _, name, after = struct.unpack_from("<IHHII", data, version)
                text = data[names + name:data.index(b"\0", names + name)].decode()
                found = re.fullmatch(r"GLIBC_(\d+)\.(\d+)(\.\d+)?", text)
                if found:
                    newest = max(newest or (0, 0), (int(found[1]), int(found[2])))
                version += after
            at += following
    return newest


def programs(name, data):
    """Every x86-64 ELF file in the file [name], as (where it is, its bytes); a library may bring other processors' along."""
    if data[:6] == b"\x7fELF\x02\x01" and data[18:20] == b"\x3e\x00":
        yield name, data
    elif data[:4] == b"PK\x03\x04":
        with zipfile.ZipFile(io.BytesIO(data)) as archive:
            for entry in archive.namelist():
                yield from programs(f"{name}!{entry}", archive.read(entry))


def files(path):
    if os.path.isfile(path):
        yield path
    for directory, _, names in os.walk(path):
        for name in names:
            if not os.path.islink(file := os.path.join(directory, name)):
                yield file


def main(paths):
    read, wrong = 0, []
    for path in paths:
        if not os.path.exists(path):
            sys.exit(f"nothing at {path}")
        for file in files(path):
            with open(file, "rb") as opened:
                if opened.read(4) not in (b"\x7fELF", b"PK\x03\x04"):
                    continue
                opened.seek(0)
                data = opened.read()
            for name, program in programs(file, data):
                read += 1
                needed = glibc(program)
                if needed and needed > OLDEST:
                    wrong.append(f"{name} needs glibc {needed[0]}.{needed[1]}")
    oldest = f"{OLDEST[0]}.{OLDEST[1]}"
    if not read:
        sys.exit(f"no Linux program or library in {', '.join(paths)}")
    if wrong:
        sys.exit("\n".join(wrong) + f"\nLinked on a machine newer than what dittoCODE runs on: at most glibc {oldest} is there.")
    print(f"{read} Linux programs and libraries need glibc {oldest} or an older one")


if __name__ == "__main__":
    main(sys.argv[1:])
