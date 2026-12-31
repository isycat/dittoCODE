"""First starts after an install of packed dittoCODEs for Windows, in turns, and where each one's time went:

    python first.py <pairs> <label=exe> <label=exe>

Asked for (Windows starting the program, its antivirus with it), the launcher's own steps (TOOLKIT_START_REPORT: unpacking
begun and done, the program started), the program's first frame; and the processor time Windows' antivirus took meanwhile.
"""
from pathlib import Path
import os, re, shutil, statistics, subprocess, sys, tempfile, time
import psutil

pairs, packages = int(sys.argv[1]), dict(p.split("=", 1) for p in sys.argv[2:])
scratch = Path(tempfile.mkdtemp(prefix="first-"))
note = scratch / "note.md"
note.write_text("# Notes\n\nSome **bold** text.\n")
rows = {label: [] for label in packages}


def antivirus():
    total = 0
    for p in psutil.process_iter(["name"]):
        if (p.info["name"] or "").lower() == "msmpeng.exe":
            try: total += sum(p.cpu_times()[:2])
            except psutil.Error: pass
    return total


def first(label, n):
    home = scratch / f"{label}-{n}"
    home.mkdir()
    exe = Path(shutil.copy2(packages[label], home / "ditto-ide.exe"))
    report, log = home / "report.txt", home / "log.txt"
    busy, disk = antivirus(), psutil.disk_io_counters()
    epoch, at = time.time(), time.perf_counter()
    with log.open("w") as said:
        process = psutil.Popen([str(exe), "--timed", str(note)], stdout=said, stderr=subprocess.STDOUT, env={**os.environ, "TOOLKIT_START_REPORT": str(report)})
    asked = time.perf_counter() - at
    created = process.create_time() - epoch
    while "first frame composed" not in (text := log.read_text(errors="replace")):
        if process.poll() is not None or time.perf_counter() - at > 200:
            raise SystemExit(f"{label}: no frame (exit {process.poll()})\n{text[-2000:]}")
        time.sleep(.01)
    took = time.perf_counter() - at
    busy, after = antivirus() - busy, psutil.disk_io_counters()
    frame = int(re.search(r"first frame composed (\d+) ms", text)[1]) / 1000
    said = report.read_text() if report.exists() else ""
    for one in [*process.children(recursive=True), process]:
        try: one.kill()
        except psutil.Error: pass
    psutil.wait_procs([process], timeout=20)
    time.sleep(1.5)
    shutil.rmtree(home, ignore_errors=True)
    step = lambda name, i=0: float(re.search(name + r"((?: -?[\d.]+)+)", said)[1].split()[i]) / 1000
    row = dict(total=took, asked=asked, unpack_from=step("unpack"), unpack_to=step("unpack", 1), program_from=step("start"), frame_says=frame, antivirus_cpu=busy)
    rows[label].append(row)
    print(f"{n:3} {label:4} " + "  ".join(f"{k} {v:.2f}" for k, v in row.items()) + f"  created {created:.2f}  wrote {(after.write_bytes - disk.write_bytes) / 1e6:.0f} MB", flush=True)
    if took > 4: print("    SLOW " + said.strip(), flush=True)


# The first pair on a machine is told and not counted: nothing is in Windows' caches yet. Which goes first there changes by machine.
odd = int(os.environ.get("MACHINE", "1")) % 2
for n in range(pairs + 1):
    for label in (list(packages) if (n + odd) % 2 == 0 else list(reversed(packages))): first(label, n)
    if n == 0:
        for found in rows.values(): found.clear()
for label, found in rows.items():
    totals = [r["total"] for r in found]
    print(f"{label} of {len(found)}: over 4 s {sum(t > 4 for t in totals)}, over 5 s {sum(t > 5 for t in totals)}, most {max(totals):.2f}; medians " + ", ".join(f"{k} {statistics.median(r[k] for r in found):.2f}" for k in found[0]))
