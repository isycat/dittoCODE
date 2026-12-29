"""How long two packaged dittoCODEs take from being started to the first frame, in turns, with files that aren't Kotlin:

    python3 ditto-ide-kotlin-native/starts.py <runs> <checkout> <package> <package> ...

A package is the one file that ships, or the directory of a program. Each is copied to a fresh directory first, whose
first start unpacks it as after an install; the later starts find it unpacked. On Linux under a display (xvfb-run).
"""
from pathlib import Path
import shutil
import statistics
import subprocess
import sys
import tempfile
import time

runs, checkout, packages = int(sys.argv[1]), Path(sys.argv[2]).resolve(), [Path(p).resolve() for p in sys.argv[3:]]
FRAME = "first frame composed"
scratch = Path(tempfile.mkdtemp(prefix="starts-"))
note = scratch / "note.md"
note.write_text("# Notes\n\nSome **bold** text.\n")


def start(program, *opened):
    log = scratch / "log.txt"
    at = time.perf_counter()
    with log.open("w") as said:
        process = subprocess.Popen([str(program), "--timed", "--quit-after", "4", *map(str, opened)], stdout=said, stderr=subprocess.STDOUT)
    while FRAME not in log.read_text(errors="replace"):
        if process.poll() is not None or time.perf_counter() - at > 120:
            raise SystemExit(f"{program} drew nothing (exit {process.poll()}):\n{log.read_text(errors='replace')[-3000:]}")
        time.sleep(.005)
    took = time.perf_counter() - at
    process.wait(60)
    return took


def installed(package, name):
    home = scratch / name
    if package.is_dir():
        shutil.copytree(package, home, symlinks=True)
        return next(p for p in (home / "ditto-ide", home / "Contents/MacOS/ditto-ide") if p.is_file())
    home.mkdir()
    return Path(shutil.copy2(package, home / package.name))


found = {package: {"after an install": [], "a Markdown file": [], "a project and a Markdown file": []} for package in packages}
for package in packages:
    whole = sum(f.stat().st_size for f in package.rglob("*") if f.is_file()) if package.is_dir() else package.stat().st_size
    print(f"{package.parent.name}/{package.name}: {whole / 1e6:.1f} MB", flush=True)
for run in range(runs):
    for package in packages if run % 2 == 0 else reversed(packages):
        program = installed(package, f"{packages.index(package)}-{run}")
        times = found[package]
        times["after an install"].append(start(program, note))
        for _ in range(2):
            times["a Markdown file"].append(start(program, note))
        times["a project and a Markdown file"].append(start(program, checkout, checkout / "README.md"))
        size = sum(f.stat().st_size for f in program.parent.rglob("*") if f.is_file())
        shutil.rmtree(program.parent, ignore_errors=True)
    print(f"run {run + 1}: {package.parent.name} is {size / 1e6:.1f} MB once unpacked", flush=True)
for package, times in found.items():
    for what, took in times.items():
        print(f"{package.parent.name:8} {what:30} median {statistics.median(took):6.2f} s of {', '.join(f'{t:.2f}' for t in took)}")
shutil.rmtree(scratch, ignore_errors=True)
