"""Runs the program many times each way, a few at once, and counts the runs that are still there after 6 s."""
import subprocess, sys, time, collections
import glob
seen = collections.Counter(); cdb = (glob.glob(r"C:\Program Files*\Windows Kits\10\Debuggers\x64\cdb.exe") + [None])[0]
def look(way, p):
    seen[way] += 1
    if cdb and seen[way] <= 1: print("STACKS", way, subprocess.run([cdb, "-p", str(p.pid), "-pv", "-c", "~*kn 24; qd"], capture_output=True, text=True, errors="replace").stdout, "END STACKS", flush=True)
exe, minutes, at_once = sys.argv[1], float(sys.argv[2]), int(sys.argv[3]); ways = sys.argv[4:] or ["as-it-is", "pause", "early"]
ran = collections.Counter(); hung = collections.Counter(); other = collections.Counter(); first = collections.defaultdict(list); until = time.time() + minutes * 60; live = []; n = 0
while live or time.time() < until:
    while len(live) < at_once and time.time() < until: way = ways[n % len(ways)]; n += 1; live.append((way, time.time(), subprocess.Popen([exe, way], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)))
    for x in list(live):
        way, t, p = x
        if p.poll() is not None:
            out = p.stdout.read(); ran[way] += 1; live.remove(x)
            if p.returncode or "ended" not in out: other[way] += 1; print("OTHER", way, p.returncode, out[-600:], flush=True)
            else: first[way].append(out.split("took ")[1].strip())
        elif time.time() - t > 6: ran[way] += 1; hung[way] += 1; look(way, p); p.kill(); p.wait(); live.remove(x)
    time.sleep(.01)
for w in ways: print("==", w, "runs", ran[w], "hung", hung[w], "other", other[w], "first step", sorted(first[w], key=lambda s: (("ms" in s), float("".join(c for c in s if c in "0123456789."))))[len(first[w]) // 2] if first[w] else "")
