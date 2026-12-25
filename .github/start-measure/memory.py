"""What programs hold in memory, in turn: once a file stands, and after paging through a long one and back.
memory.py <rounds> <name>=<program> ..."""
import os, statistics, subprocess, sys, time
rounds = int(sys.argv[1]); programs = [a.split("=", 1) for a in sys.argv[2:]]
scratch = os.environ["RUNNER_TEMP"] + "/memory"
subprocess.Popen(["Xvfb", ":79", "-screen", "0", "1280x800x24"], stderr=subprocess.DEVNULL); time.sleep(3)
got = {name: [] for name, _ in programs}
def family(pid):
    # The launcher and every process under it.
    below = {}
    for d in os.listdir("/proc"):
        if d.isdigit():
            try: below.setdefault(int(open(f"/proc/{d}/stat").read().rsplit(")", 1)[1].split()[1]), []).append(int(d))
            except OSError: pass
    out = [pid]
    for one in out: out += below.get(one, [])
    return out
def held(pid):
    each = {}
    for one in family(pid):
        try: each[one] = int(next(l for l in open(f"/proc/{one}/smaps_rollup") if l.startswith("Pss:")).split()[1]) / 1024
        except (OSError, StopIteration): pass
    return sum(each.values())
for n in range(rounds):
    for name, program in (programs if n % 2 else programs[::-1]):
        d = f"{scratch}/{name}"; os.makedirs(d + "/project", exist_ok=True); os.makedirs(d + "/home", exist_ok=True)
        open(d + "/project/data.json", "w").write("[\n" + ",\n".join(f'  {{ "id": {i}, "name": "item {i}", "on": true }}' for i in range(30000)) + "\n]\n")
        env = dict(os.environ, HOME=d + "/home", DISPLAY=":79")
        p = subprocess.Popen([program, "--quit-after", "60", d + "/project/data.json"], env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        time.sleep(8); stands = held(p.pid)
        subprocess.run(["xdotool", "mousemove", "800", "500", "click", "1"], env=env)
        for key in ("Next", "Prior"): subprocess.run(["xdotool", "key", "--repeat", "400", "--delay", "25", key], env=env)
        time.sleep(3); got[name].append((stands, held(p.pid))); [os.kill(one, 9) for one in family(p.pid)[::-1]]; p.wait()
for name, rows in got.items():
    a, b = zip(*rows)
    print(f"RESULT memory {name:7}: file stands {statistics.median(a):.0f} MB ({min(a):.0f} to {max(a):.0f}); after paging {statistics.median(b):.0f} MB ({min(b):.0f} to {max(b):.0f}); {len(rows)} runs", flush=True)
