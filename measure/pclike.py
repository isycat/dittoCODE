"""Starts as the check on a PC makes them: a home used before, a private desktop, a plugin beside, each program held to a
quarter of the processor, two versions at once. Each must answer, then close when asked; every thread's stack where not."""
import os, sys, subprocess, time, ctypes, ctypes.wintypes as w, shutil, collections, glob, msvcrt
here = os.path.dirname(os.path.abspath(__file__)); src = open(os.path.join(here, "starts.py")).read().replace("starts.txt", "pclike.txt")
asked = float(sys.argv[1]), int(sys.argv[2]); sys.argv = ["x", "0", "0"]
exec(src[:src.index('os.makedirs("out"')]); os.makedirs("out", exist_ok=True); names = list(exes); minutes, slots = asked  # starts.py's own are read above
k.CreateJobObjectW.restype = k.OpenProcess.restype = ctypes.c_void_p; u.CreateDesktopW.restype = ctypes.c_void_p
DESK = "measure-starts"; desk = u.CreateDesktopW(DESK, None, None, 0, 0x10000000, None); print("desktop", bool(desk), bool(u.SetThreadDesktop(ctypes.c_void_p(desk))), flush=True)
class SI(ctypes.Structure):
    _fields_ = [("cb", w.DWORD), ("r", w.LPWSTR), ("desktop", w.LPWSTR), ("title", w.LPWSTR)] + [(n, w.DWORD) for n in ("x", "y", "xs", "ys", "xc", "yc", "fill", "flags")] + [("show", w.WORD), ("r2", w.WORD), ("r3", ctypes.c_void_p), ("i", w.HANDLE), ("o", w.HANDLE), ("e", w.HANDLE)]
class PI(ctypes.Structure): _fields_ = [("p", w.HANDLE), ("t", w.HANDLE), ("pid", w.DWORD), ("tid", w.DWORD)]
class Rate(ctypes.Structure): _fields_ = [("flags", w.DWORD), ("rate", w.DWORD)]
def start(args, env, log):
    si = SI(); si.cb = ctypes.sizeof(SI); si.desktop = DESK; si.flags = 0x100; si.o = si.e = msvcrt.get_osfhandle(log.fileno()); os.set_handle_inheritable(si.o, True); pi = PI()
    block = ctypes.create_unicode_buffer("\0".join(f"{a}={b}" for a, b in sorted(env.items(), key=lambda x: x[0].upper())) + "\0\0")
    line = ctypes.create_unicode_buffer(subprocess.list2cmdline(args))
    if not k.CreateProcessW(None, line, None, None, True, 0x404, block, None, ctypes.byref(si), ctypes.byref(pi)): raise OSError(k.GetLastError())
    job = ctypes.c_void_p(k.CreateJobObjectW(None, None)); rate = Rate(1 | 4, 2500); ok = k.SetInformationJobObject(job, 15, ctypes.byref(rate), 8) and k.AssignProcessToJobObject(job, pi.p); k.ResumeThread(pi.t); k.CloseHandle(pi.t)
    if not ok: print("no limit", flush=True)
    return pi, job
def left(pi): c = w.DWORD(); k.GetExitCodeProcess(pi.p, ctypes.byref(c)); return None if c.value == 259 else c.value
def ours(pid): c = children(); ws = windows(); return [h for q in tree(pid, c) for h in ws.get(q, []) if "ComposeNativeWindow" in about(h)]
def dump(tag, pid):
    c = children()
    for q in tree(pid, c):
        o = subprocess.run([cdb, "-p", str(q), "-pv", "-c", ".lines -d; lm; !runaway 7; ~*kn 70; qd"], capture_output=True, text=True, errors="replace").stdout
        open(f"out/{tag}-{q}.txt", "w").write(o)
        if bad[tag.split("-")[1]] <= 3: print(f"DUMP {tag} {q}\n" + "\n".join(l for l in o.splitlines() if "NatVis" not in l)[:70000], flush=True)
count = collections.Counter(); bad = collections.Counter(); slow = collections.defaultdict(list); n = 0; run = []; until = time.time() + minutes * 60; said = time.time(); plugins = os.path.join(here, "plugins")
def begin(slot):
    global n; n += 1
    for name in names:
        home = os.path.abspath(f"pc/{slot}-{name}"); d = home + "/docs"
        if not os.path.exists(d):
            os.makedirs(d); shutil.copytree(plugins, home + "/.dittocode/plugins")
            open(d + "/Page.md", "w").write("# Page\n\nSome **bold** text, `code` and a [link](other.md).\n\n- one\n- two\n\n| a | b |\n|---|---|\n| 1 | 2 |\n"); open(d + "/other.md", "w").write("# Other\n")
        env = {q: v for q, v in os.environ.items() if q not in ("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS")}; env.update(HOME=home, USERPROFILE=home)
        log = open(f"{home}/log", "w"); pi, job = start([exes[name], "--timed", d, d + "/Page.md"], env, log)
        run.append(dict(slot=slot, name=name, n=n, pi=pi, job=job, t=time.time(), state="opening", home=home, log=log, seen=None))
for s in range(slots): begin(s)
while run:
    for r in list(run):
        now = time.time(); gone = left(r["pi"]); hs = [] if gone is not None else ours(r["pi"].pid); fault = None
        if r["state"] == "opening":
            if gone is not None: fault = f"ended {gone}"
            elif hs and r["seen"] is None: r["seen"] = now
            elif r["seen"] and now - r["seen"] > 2:
                if all(answers(h) for h in hs): r["quiet"] = now - r["seen"]; slow[r["name"]].append(r["quiet"]); r["state"] = "closing"; r["asked"] = now; [u.PostMessageW(ctypes.c_void_p(h), 0x10, 0, 0) for h in hs]
                elif now - r["seen"] > 17: fault = "silent"
            elif r["seen"] is None and now - r["t"] > 40: fault = "no window"
        elif gone is None and now - r["asked"] > 20: fault = "not closed"
        if fault or gone is not None:
            count[r["name"]] += 1; text = open(r["home"] + "/log", errors="replace").read()
            if fault:
                bad[r["name"]] += 1; print(f"FAULT {fault}: {r['name']} start {r['n']} after {now - r['t']:.1f}s;", " | ".join(about(h) for h in hs), "log:", text[-3000:], flush=True)
                if gone is None: dump(f"{fault.replace(' ', '')}-{r['name']}-{r['n']}", r["pi"].pid); print("after the dump:", " | ".join(about(h) for h in hs), flush=True)
            elif "xception" in text: print(f"THROWN {r['name']} {r['n']}", text[:3000], flush=True)
            subprocess.run(["taskkill", "/F", "/T", "/PID", str(r["pi"].pid)], capture_output=True); k.CloseHandle(r["pi"].p); k.CloseHandle(r["job"]); r["log"].close(); run.remove(r)
            if not any(x["slot"] == r["slot"] for x in run) and time.time() < until: begin(r["slot"])
    time.sleep(.1)
    if time.time() - said > 120: said = time.time(); print("so far", dict(count), "faults", dict(bad), flush=True)
print("==", dict(count), "faults", dict(bad), {a: "answered after median %.1f, longest %.1f s" % (sorted(v)[len(v) // 2], max(v)) for a, v in slow.items()})
