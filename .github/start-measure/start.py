"""Starts programs in turn on a virtual screen and tells when each shows its window and when its picture stands as it stays.
start.py <seconds watched> <rounds> <cold rounds> <name>=<program> ..."""
import mmap, os, re, shutil, statistics, subprocess, sys, time

watched, rounds, colds = float(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3])
programs = [a.split("=", 1) for a in sys.argv[4:]]
scratch = os.environ["RUNNER_TEMP"] + "/starts"
W, H = 1280, 800
os.makedirs(scratch + "/fb", exist_ok=True)
xvfb = subprocess.Popen(["Xvfb", ":77", "-screen", "0", f"{W}x{H}x24", "-fbdir", scratch + "/fb"], stderr=subprocess.DEVNULL)
time.sleep(3)
f = open(scratch + "/fb/Xvfb_screen0", "rb")
screen = mmap.mmap(f.fileno(), 0, prot=mmap.PROT_READ)
start = len(screen) - W * H * 4
import numpy as np
def frame(): return np.frombuffer(screen[start:], np.uint32) & 0xFFFFFF

texts = {
    "Notes.txt": "".join(f"Line {n} of some plain notes, as a person keeps them.\n" for n in range(200)),
    "Notes.md": "# Notes\n\nSome **bold** text and a [link](https://example.org).\n\n- one\n- two\n\n| a | b |\n|---|---|\n| 1 | 2 |\n\n```json\n{ \"a\": 1 }\n```\n" * 8,
    "data.json": "[\n" + ",\n".join(f'  {{ "id": {n}, "name": "item {n}", "on": true }}' for n in range(300)) + "\n]\n",
}
for name, _ in programs:
    for kind, text in texts.items():
        d = f"{scratch}/{name}/project"; os.makedirs(d, exist_ok=True); open(f"{d}/{kind}", "w").write(text)
    os.makedirs(f"{scratch}/{name}/home", exist_ok=True)

def once(name, program, kind, cold, keep=None):
    if cold: subprocess.run("sync; echo 3 | sudo tee /proc/sys/vm/drop_caches", shell=True, stdout=subprocess.DEVNULL)
    env = dict(os.environ, HOME=f"{scratch}/{name}/home", DISPLAY=":77", JAVA_TOOL_OPTIONS="-Dditto.ide.gradle.read=false")
    log = open(f"{scratch}/{name}.log", "w")
    before = frame().copy(); seen = []; begin = time.perf_counter()
    p = subprocess.Popen([program, "--timed", "--quit-after", str(int(watched) + 1), f"{scratch}/{name}/project/{kind}"], env=env, stdout=log, stderr=subprocess.STDOUT)
    last = before
    while time.perf_counter() - begin < watched:
        now = frame(); at = (time.perf_counter() - begin) * 1000
        if not np.array_equal(now, last): last = now.copy(); seen.append((at, last))
        time.sleep(0.004)
    try: p.wait(30)
    except subprocess.TimeoutExpired: p.kill(); print("RESULT did not end", name, kind)
    if keep: open(keep, "wb").write(last.astype("<u4").tobytes())
    if not seen: print("RESULT drew nothing", name, kind, open(log.name).read()[-1500:]); return None
    def same(limit): return next(at for at, s in seen if np.count_nonzero(s != last) <= limit)
    cpu = None
    # Window: the first change. Picture: all but 1 in 100 pixels as at the end. Whole: all but 1 in 1000 (a caret blinks).
    return seen[0][0], same(W * H // 100), same(W * H // 1000)

for name, program in programs:
    for kind in texts: print(f"RESULT first {name} {kind}:", once(name, program, kind, False, f"{scratch}/{name}-{kind}.raw"), flush=True)
    said = open(f"{scratch}/{name}.log").read(); print(f"LOG {name}\n" + said[-3500:])
def tell(what, got):
    for name, _ in programs:
        rows = [r for r in got[name] if r]
        print(f"RESULT {what} {name:7}: " + "; ".join(f"{label} median {statistics.median(v):.0f} ms (quarters {np.percentile(v, 25):.0f} to {np.percentile(v, 75):.0f}, least {min(v):.0f})" for label, v in zip(("window", "picture", "whole"), zip(*rows))) + f"; {len(rows)} starts", flush=True)
for kind in texts:
    for cold in (False, True):
        got = {name: [] for name, _ in programs}
        for n in range(colds if cold else rounds):
            for name, program in (programs if n % 2 else programs[::-1]): got[name].append(once(name, program, kind, cold))
        tell(f"{'disk cold' if cold else 'warm'} {kind}", got)
xvfb.terminate()
