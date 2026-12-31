"""Two packed dittoCODEs for Windows in turns: first frame after an install and later, and first Kotlin hints, by the
native analysis and by Java alone (its library taken away), whose class cache must be taken.

    python compare.py <runs> <checkout> <file.kt> <label=exe> <label=exe>
"""
from pathlib import Path
import shutil, statistics, subprocess, sys, tempfile, time
import psutil

runs, checkout, file = int(sys.argv[1]), Path(sys.argv[2]).resolve(), Path(sys.argv[3]).resolve()
packages = dict(p.split("=", 1) for p in sys.argv[4:])
scratch = Path(tempfile.mkdtemp(prefix="size-"))
note = scratch / "note.md"
note.write_text("# Notes\n\n```mermaid\nflowchart LR\n  A --> B\n```\n\nSome **bold** text.\n")
found = {}
marks = lambda: [f for f in (checkout / ".dittocode/cache/kotlin-marks").glob("*") if f.suffix != ".writing"]


def end(process):
    for one in [*process.children(recursive=True), process]:
        try: one.kill()
        except psutil.Error: pass
    psutil.wait_procs([process], timeout=20)
    time.sleep(2)


def start(program, opened, until, wait=300):
    log = scratch / "log.txt"
    at = time.perf_counter()
    with log.open("w") as said:
        process = psutil.Popen([str(program), "--timed", *map(str, opened)], stdout=said, stderr=subprocess.STDOUT)
    while not until(log):
        if process.poll() is not None or time.perf_counter() - at > wait:
            text = log.read_text(errors="replace"); end(process)
            raise SystemExit(f"{program}: nothing (exit {process.poll()})\n{text[-3000:]}")
        time.sleep(.01)
    took = time.perf_counter() - at
    text = log.read_text(errors="replace")
    end(process)
    if took > 6: print(f"SLOW {took:.2f} s, processor {psutil.cpu_times_percent(.5)}\n{text[-2500:]}", flush=True)
    if "AOT cache" in text or "aot" in text.lower() and "error" in text.lower():
        raise SystemExit(f"class cache refused:\n{text[-3000:]}")
    return took


frame = lambda log: "first frame composed" in log.read_text(errors="replace")
homes = {}
for label, exe in packages.items():
    print(f"{label}: {Path(exe).stat().st_size} bytes", flush=True)
    homes[label] = scratch / label; homes[label].mkdir()
def add(label, what, took):
    found.setdefault((what, label), []).append(took); print(f"{label:8} {what:28} {took:6.2f} s", flush=True)
for run in range(runs):
    order = list(packages) if run % 2 == 0 else list(reversed(packages))
    for label in order:
        fresh = scratch / f"{label}-{run}"; fresh.mkdir()
        program = Path(shutil.copy2(packages[label], fresh / "ditto-ide.exe"))
        add(label, "frame after an install", start(program, [note], frame))
        for _ in range(2): add(label, "frame later", start(program, [note], frame))
        if run < runs - 1: shutil.rmtree(fresh, ignore_errors=True)
        else: homes[label] = fresh
programs = {label: home / "ditto-ide.exe" for label, home in homes.items()}
start(next(iter(programs.values())), [checkout, file], lambda log: marks(), wait=900)  # Gradle reads the build, uncounted
time.sleep(60)
for what in ("hints, native analysis",):
    if what.endswith("alone"):
        for home in homes.values():
            for library in home.rglob("ditto-analysis.dll"): library.unlink()
    for run in range(runs + 1):
        for label in (list(programs) if run % 2 == 0 else list(reversed(programs))):
            for kept in marks(): kept.unlink()
            took = start(programs[label], [checkout, file], lambda log: marks())
            if run: add(label, what, took)
print()
for (what, label), took in sorted(found.items()):
    print(f"{what:28} {label:8} median {statistics.median(took):6.2f} s of {', '.join(f'{t:.2f}' for t in took)}")
