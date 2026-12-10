#!/usr/bin/env python3
"""Measures code editors the same way, from outside them, on one Linux machine (docs/ide-performance-targets.md): dittoCODE
beside VS Code and IntelliJ IDEA, so their numbers compare.

Each editor runs on a private Xvfb whose screen is memory-mapped (Xvfb -fbdir), so a frame is read the moment the X
server has it, with no X round trip. Keys go in through XTEST, as a person's do. This is Typometer's method (a key
sent, then the first frame in the caret's line that differs), with the screen read directly rather than captured.

    Xvfb :77 -screen 0 1600x1000x24 -fbdir /tmp/ide-bench -nolisten tcp &
    export DISPLAY=:77 IDE_BENCH_SCREEN=/tmp/ide-bench/Xvfb_screen0
    ide-bench.py typing <x> <y> <keys>                 # the editor already open; x, y: a point on a line to type at
    ide-bench.py start <reference> <x0> <y0> <x1> <y1> <seconds> -- <command...>
    ide-bench.py timeline <seconds> <directory> -- <command...>

`typing` puts the caret at the end of the line at x, y, then types a letter and deletes it, <keys> times each, and
prints the latency of each kind (milliseconds: min, median, p90, p99, max). Before each key the caret's line has been
still for 150 ms, so a key's first changed frame is its own.

`start` times a start: from launching the command to its window showing, in the region x0..x1, y0..y1, exactly what
the reference picture holds. The first run, with no reference file, waits <seconds> and writes the reference (the
editor settled: its file shown, coloured and analysed), with the memory its processes then hold (proportional set
size). Leave the editor's caret and anything that moves out of the region.

`timeline` keeps a picture of every change of the screen for <seconds> after launching, named by its time.
"""
import ctypes
import json
import mmap
import os
import signal
import statistics
import struct
import subprocess
import sys
import time
import zlib


class Screen:
    """The Xvfb screen as memory, and XTEST's keys and clicks."""

    def __init__(self):
        path = os.environ.get("IDE_BENCH_SCREEN", "/tmp/ide-bench/Xvfb_screen0")
        self.file = open(path, "rb")
        self.mm = mmap.mmap(self.file.fileno(), 0, access=mmap.ACCESS_READ)
        # An XWD file: its header, then the colour map, then the pixels, 32 bits each.
        h = struct.unpack(">25I", self.mm[:100])
        self.width, self.height, self.bpl = h[4], h[5], h[12]
        self.offset = h[0] + h[19] * 12
        x11 = ctypes.cdll.LoadLibrary("libX11.so.6")
        xtst = ctypes.cdll.LoadLibrary("libXtst.so.6")
        x11.XOpenDisplay.restype = ctypes.c_void_p
        x11.XKeysymToKeycode.argtypes = [ctypes.c_void_p, ctypes.c_ulong]
        x11.XStringToKeysym.restype = ctypes.c_ulong
        x11.XStringToKeysym.argtypes = [ctypes.c_char_p]
        x11.XFlush.argtypes = [ctypes.c_void_p]
        xtst.XTestFakeKeyEvent.argtypes = [ctypes.c_void_p, ctypes.c_uint, ctypes.c_int, ctypes.c_ulong]
        xtst.XTestFakeMotionEvent.argtypes = [ctypes.c_void_p, ctypes.c_int, ctypes.c_int, ctypes.c_int, ctypes.c_ulong]
        xtst.XTestFakeButtonEvent.argtypes = [ctypes.c_void_p, ctypes.c_uint, ctypes.c_int, ctypes.c_ulong]
        self.x11, self.xtst = x11, xtst
        self.display = x11.XOpenDisplay(os.environ["DISPLAY"].encode())
        if not self.display:
            sys.exit(f"cannot open the display {os.environ['DISPLAY']}")

    def rows(self, y0, y1):
        return self.mm[self.offset + y0 * self.bpl: self.offset + y1 * self.bpl]

    def frame(self):
        return self.rows(0, self.height)

    def region(self, x0, y0, x1, y1):
        rows = self.rows(y0, y1)
        return b"".join(rows[r * self.bpl + x0 * 4: r * self.bpl + x1 * 4] for r in range(y1 - y0))

    def key(self, name):
        code = self.x11.XKeysymToKeycode(self.display, self.x11.XStringToKeysym(name.encode()))
        self.xtst.XTestFakeKeyEvent(self.display, code, 1, 0)
        self.xtst.XTestFakeKeyEvent(self.display, code, 0, 0)
        self.x11.XFlush(self.display)

    def move(self, x, y):
        self.xtst.XTestFakeMotionEvent(self.display, -1, x, y, 0)
        self.x11.XFlush(self.display)

    def click(self, x, y):
        self.move(x, y)
        self.xtst.XTestFakeButtonEvent(self.display, 1, 1, 0)
        self.xtst.XTestFakeButtonEvent(self.display, 1, 0, 0)
        self.x11.XFlush(self.display)

    def changed_rows(self, a, b):
        changed = [y for y in range(self.height) if a[y * self.bpl:(y + 1) * self.bpl] != b[y * self.bpl:(y + 1) * self.bpl]]
        return (changed[0], changed[-1]) if changed else None

    def settle(self, y0, y1, quiet, limit):
        """Waits until rows y0..y1 have not changed for `quiet` seconds, at most `limit`."""
        last, since, start = self.rows(y0, y1), time.perf_counter(), time.perf_counter()
        while time.perf_counter() - since < quiet and time.perf_counter() - start < limit:
            time.sleep(0.002)
            now = self.rows(y0, y1)
            if now != last:
                last, since = now, time.perf_counter()

    def png(self, data, path):
        raw = bytearray()
        for y in range(self.height):
            row = data[y * self.bpl: y * self.bpl + self.width * 4]
            pixels = bytearray(self.width * 3)
            pixels[0::3], pixels[1::3], pixels[2::3] = row[2::4], row[1::4], row[0::4]
            raw += b"\0" + pixels

        def chunk(kind, body):
            return struct.pack(">I", len(body)) + kind + body + struct.pack(">I", zlib.crc32(kind + body) & 0xFFFFFFFF)
        header = struct.pack(">IIBBBBB", self.width, self.height, 8, 2, 0, 0, 0)
        with open(path, "wb") as out:
            out.write(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(bytes(raw), 3)) + chunk(b"IEND", b""))


def summary(values):
    v = sorted(values)
    at = lambda q: round(v[min(len(v) - 1, int(q * (len(v) - 1)))], 2)
    return {"n": len(v), "min": round(v[0], 2), "median": round(statistics.median(v), 2), "p90": at(0.9), "p99": at(0.99), "max": round(v[-1], 2)}


def typing(screen, x, y, keys):
    screen.click(x, y)
    time.sleep(0.5)
    screen.key("End")
    screen.settle(0, screen.height, 0.5, 10)
    before = screen.frame()
    screen.key("a")
    time.sleep(0.5)
    band = screen.changed_rows(before, screen.frame())
    screen.key("BackSpace")
    time.sleep(0.5)
    if band is None:
        sys.exit("typing changed nothing on the screen: is the editor focused at that point?")
    y0, y1 = max(0, band[0] - 2), min(screen.height, band[1] + 3)
    # Something beyond the line changed too (a status bar's column): the line alone, around the point given.
    if y1 - y0 > 80:
        y0, y1 = max(0, y - 20), min(screen.height, y + 20)
    times = {"type": [], "delete": []}
    missed = 0
    for _ in range(keys):
        for kind, key in (("type", "a"), ("delete", "BackSpace")):
            screen.settle(y0, y1, 0.15, 3)
            before = screen.rows(y0, y1)
            lo, hi = screen.offset + y0 * screen.bpl, screen.offset + y1 * screen.bpl
            screen.key(key)
            start = time.perf_counter()
            while screen.mm[lo:hi] == before:
                if time.perf_counter() - start > 2:
                    missed += 1
                    break
            else:
                times[kind].append((time.perf_counter() - start) * 1000)
    print(json.dumps({kind: summary(v) for kind, v in times.items()} | {"rows": [y0, y1], "missed": missed}))


def launch(command):
    return subprocess.Popen(command, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)


def stop(process):
    """Ends the command's processes as a person's closing would (SIGTERM), then for certain."""
    try:
        os.killpg(process.pid, signal.SIGTERM)
        process.wait(10)
    except (ProcessLookupError, subprocess.TimeoutExpired):
        pass
    try:
        os.killpg(process.pid, signal.SIGKILL)
    except ProcessLookupError:
        pass


def memory_mb(session):
    """The proportional set size of every process in [session], in MB."""
    total = 0
    for pid in filter(str.isdigit, os.listdir("/proc")):
        try:
            if int(open(f"/proc/{pid}/stat").read().rsplit(")", 1)[1].split()[3]) != session:
                continue
            total += sum(int(line.split()[1]) for line in open(f"/proc/{pid}/smaps_rollup") if line.startswith("Pss:"))
        except (OSError, IndexError, ValueError):
            pass
    return total // 1024


def start(screen, reference, box, seconds, command):
    screen.move(screen.width - 1, screen.height - 1)
    if not os.path.exists(reference):
        process = launch(command)
        time.sleep(seconds)
        open(reference, "wb").write(screen.region(*box))
        print(json.dumps({"reference": reference, "memory_mb": memory_mb(process.pid)}))
        stop(process)
        return
    want = open(reference, "rb").read()
    waited = time.perf_counter()
    while screen.region(*box) == want and time.perf_counter() - waited < 10:
        time.sleep(0.05)
    began = time.perf_counter()
    process = launch(command)
    settled = None
    while time.perf_counter() - began < seconds:
        if screen.region(*box) == want:
            settled = round(time.perf_counter() - began, 2)
            break
        time.sleep(0.005)
    print(json.dumps({"settled_s": settled}))
    stop(process)


def timeline(screen, seconds, directory, command):
    os.makedirs(directory, exist_ok=True)
    began = time.perf_counter()
    process = launch(command)
    last = None
    while time.perf_counter() - began < seconds:
        now = screen.frame()
        if now != last:
            at = time.perf_counter() - began
            screen.png(now, os.path.join(directory, f"{at:07.3f}.png"))
            print(f"{at:.3f}", flush=True)
            last = now
        time.sleep(0.02)
    stop(process)


def main(args):
    command = args[args.index("--") + 1:] if "--" in args else []
    screen = Screen()
    if args[0] == "typing":
        typing(screen, int(args[1]), int(args[2]), int(args[3]))
    elif args[0] == "start":
        start(screen, args[1], tuple(map(int, args[2:6])), float(args[6]), command)
    elif args[0] == "timeline":
        timeline(screen, float(args[1]), args[2], command)
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main(sys.argv[1:] or ["help"])
