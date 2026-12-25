"""Starts the packaged native dittoCODE with a Kotlin file of a checkout, in turns without and with the analysis library
beside its jars, and says how long it took to the first hints (the file's kept marks) and what memory is its own at rest:

    pip install psutil && python3 ditto-ide-kotlin-native/program.py <build/native-image> <runs> <checkout> <file>

On Windows <build/package-native>, whose one file unpacks itself beside it at its first start.
On Linux under a display (xvfb-run). The checkout's build is read by Gradle at a first start, which is not counted but told.
"""
import ctypes
from pathlib import Path
import platform
import shutil
import statistics
import struct
import subprocess
import sys
import time

import psutil

packaged, runs, checkout, file = Path(sys.argv[1]).resolve(), int(sys.argv[2]), Path(sys.argv[3]).resolve(), Path(sys.argv[4]).resolve()
system = platform.system()
named = {"Windows": "ditto-analysis.dll", "Darwin": "libditto-analysis.dylib"}.get(system, "libditto-analysis.so")
aside = packaged.parent / named


def place():
    """The library's, beside the jars."""
    return next(packaged.rglob("ditto-ide.cfg")).parent / named


command = {"Windows": packaged / "ditto-ide.exe", "Darwin": packaged / "ditto-ide.app/Contents/MacOS/ditto-ide"}.get(system, packaged / "ditto-ide")
# On a slow machine the use counts take half a minute, and what they left is collected once nothing was asked for a while.
REST = 100


def marks():
    return [file for file in (checkout / ".dittocode/cache/kotlin-marks").glob("*") if file.suffix != ".writing"]


def tree(process):
    return [process, *process.children(recursive=True)]


def main(process):
    """The program's own process: Windows' one file starts it from where it unpacked it."""
    return next((one for one in reversed(tree(process)) if one.name() == command.name), process)


def own(process):
    try:
        if system == "Darwin":
            # As Activity Monitor says it: psutil's own walk over the memory never came back there.
            usage = ctypes.create_string_buffer(512)
            if ctypes.CDLL(None).proc_pid_rusage(main(process).pid, 0, usage):
                return 0
            return struct.unpack_from("16x8Q", usage)[7] / 1e6
        return main(process).memory_full_info().uss / 1e6
    except psutil.Error:
        return 0


def java_in(process):
    if system == "Darwin":
        return "libjvm" in subprocess.run(["lsof", "-p", str(main(process).pid)], capture_output=True, text=True, timeout=60).stdout
    return any(Path(m.path).name.lower() in ("jvm.dll", "libjvm.so") for m in main(process).memory_maps())


def start(native, gradle=False):
    """Seconds to the first hints, MB of its own then and at rest, and whether Java ran in it."""
    if native is not None and native == aside.exists():
        shutil.move(*((aside, place()) if native else (place(), aside)))
    # Hints equal to those kept are not written again: kept anew each time, each start has as much to do.
    for kept in marks():
        kept.unlink()
    at = time.perf_counter()
    log = packaged.parent / f"program-{'native' if native else 'java'}.log"
    with log.open("w") as said:
        process = psutil.Popen([str(command), "--timed", str(checkout), str(file)], stdout=said, stderr=subprocess.STDOUT)
    while not marks():
        if process.poll() is not None or time.perf_counter() - at > 300:
            raise SystemExit(f"no hints; the program {'ended with ' + str(process.poll()) if process.poll() is not None else 'runs'}\n{log.read_text(errors='replace')[-3000:]}")
        time.sleep(.02)
    hints, first = time.perf_counter() - at, own(process)
    most, seen, quiet = first, False, time.perf_counter()
    while time.perf_counter() - quiet < REST:
        time.sleep(1)
        most = max(most, own(process))
        if gradle and any("GradleDaemon" in " ".join(p.cmdline()) for p in tree(process)[1:]):
            seen, quiet = True, time.perf_counter()
        if time.perf_counter() - at > 900:
            break
    rest = own(process)
    java = java_in(process)
    refused = [line for line in log.read_text(errors="replace").splitlines() if "native Kotlin analysis" in line]
    for one in reversed(tree(process)):
        try:
            one.kill()
        except psutil.Error:
            pass
    psutil.wait_procs([process], timeout=20)
    time.sleep(2)
    print(f"{'first' if native is None else 'native' if native else 'Java':7} hints {hints:6.2f} s, own memory {first:5.0f} MB then, {most:5.0f} at most, {rest:5.0f} at rest; Java in it: {java}{'; Gradle ran' if seen else ''} {refused or ''}", flush=True)
    return hints, first, most, rest


start(native=None, gradle=True)
carried = place().exists() or aside.exists()
found = {native: [] for native in ((False, True) if carried else (False,))}
for run in range(runs):
    for native in sorted(found, reverse=run % 2 == 1):
        found[native].append(start(native))
if aside.exists():
    shutil.move(aside, place())
for native, measured in found.items():
    hints, first, most, rest = (statistics.median(column) for column in zip(*measured))
    print(f"median of {runs}, {'native' if native else 'Java'}: hints {hints:.2f} s, own memory {first:.0f} MB then, {most:.0f} at most, {rest:.0f} at rest")
