"""Many starts of the packaged Windows program, several at once, each asked to close as a person does. Every close request
is logged with its time, its asker and whose window it goes to, and beside every start that ends unasked its own log.

closes.py <minutes> <slots> <old|own|force>
  old    a start's processes are found by parent ids alone, as the script of 12-25 did
  own    only children made after their parent count: Windows uses a process's id again
  force  as old, and one start in ten is given the id of this script's parent, which has ended
"""
import collections, ctypes, ctypes.wintypes as w, glob, msvcrt, os, shutil, subprocess, sys, time

if sys.argv[1] == "middle":  # Starts the measuring and ends, so that the measuring's parent is gone.
    subprocess.Popen([sys.executable, "-u", __file__, *sys.argv[2:]]); sys.exit()
minutes, slots, mode = float(sys.argv[1]), int(sys.argv[2]), sys.argv[3]
if mode == "force" and "MEASURE_CHILD" not in os.environ:
    done = os.path.abspath("done"); subprocess.run([sys.executable, __file__, "middle", *sys.argv[1:]], env=dict(os.environ, MEASURE_CHILD=done))
    while not os.path.exists(done): time.sleep(1)
    sys.exit()

here = os.path.dirname(os.path.abspath(__file__)); exe = os.path.abspath("exe/ditto-ide.exe")
u, k = ctypes.WinDLL("user32", use_last_error=True), ctypes.WinDLL("kernel32", use_last_error=True)
u.SendMessageTimeoutW.argtypes = [w.HWND, w.UINT, ctypes.c_size_t, ctypes.c_size_t, w.UINT, w.UINT, ctypes.POINTER(ctypes.c_size_t)]
u.GetClassNameW.argtypes = [w.HWND, w.LPWSTR, ctypes.c_int]; u.PostMessageW.argtypes = [w.HWND, w.UINT, ctypes.c_size_t, ctypes.c_size_t]
k.CreateToolhelp32Snapshot.restype = k.CreateJobObjectW.restype = k.OpenProcess.restype = ctypes.c_void_p; u.CreateDesktopW.restype = ctypes.c_void_p
k.CloseHandle.argtypes = [ctypes.c_void_p]; k.GetProcessTimes.argtypes = [ctypes.c_void_p] + [ctypes.POINTER(w.FILETIME)] * 4
class PE(ctypes.Structure):
    _fields_ = [("size", w.DWORD), ("usage", w.DWORD), ("pid", w.DWORD), ("heap", ctypes.c_size_t), ("mod", w.DWORD), ("threads", w.DWORD), ("parent", w.DWORD), ("pri", w.LONG), ("flags", w.DWORD), ("exe", ctypes.c_wchar * 260)]
class SI(ctypes.Structure):
    _fields_ = [("cb", w.DWORD), ("r", w.LPWSTR), ("desktop", w.LPWSTR), ("title", w.LPWSTR)] + [(n, w.DWORD) for n in ("x", "y", "xs", "ys", "xc", "yc", "fill", "flags")] + [("show", w.WORD), ("r2", w.WORD), ("r3", ctypes.c_void_p), ("i", w.HANDLE), ("o", w.HANDLE), ("e", w.HANDLE)]
class PI(ctypes.Structure): _fields_ = [("p", w.HANDLE), ("t", w.HANDLE), ("pid", w.DWORD), ("tid", w.DWORD)]
class Rate(ctypes.Structure): _fields_ = [("flags", w.DWORD), ("rate", w.DWORD)]

began = time.time()
def say(*a): print(f"{time.time() - began:8.2f}", *a, flush=True)
def processes():
    s = k.CreateToolhelp32Snapshot(2, 0); e = PE(); e.size = ctypes.sizeof(PE); out = {}; ok = k.Process32FirstW(ctypes.c_void_p(s), ctypes.byref(e))
    while ok: out[e.pid] = (e.parent, e.exe); ok = k.Process32NextW(ctypes.c_void_p(s), ctypes.byref(e))
    k.CloseHandle(s); return out
def made(pid):
    h = k.OpenProcess(0x1000, False, pid)
    if not h: return None
    t = [w.FILETIME() for _ in range(4)]; ok = k.GetProcessTimes(h, *map(ctypes.byref, t)); k.CloseHandle(h)
    return t[0].dwHighDateTime << 32 | t[0].dwLowDateTime if ok else None
def tree(pid, ps, own):
    """[pid] and what descends from it; [own] leaves out a process older than the parent it names, whose id was used again."""
    kids = collections.defaultdict(list); out = [pid]
    for q, (parent, _) in ps.items(): kids[parent].append(q)
    for q in out:
        for x in kids.get(q, []):
            if x and x not in out and (not own or (made(x) or 0) >= (made(q) or 0)): out.append(x)
    return out
def windows():
    got = collections.defaultdict(list)
    @ctypes.WINFUNCTYPE(w.BOOL, w.HWND, w.LPARAM)
    def each(h, _):
        pid = w.DWORD(); u.GetWindowThreadProcessId(h, ctypes.byref(pid)); r = w.RECT(); u.GetWindowRect(h, ctypes.byref(r)); c = ctypes.create_unicode_buffer(100); u.GetClassNameW(h, c, 100)
        if u.IsWindowVisible(h) and r.right - r.left > 200 and "ComposeNativeWindow" in c.value: got[pid.value].append(h)
        return True
    u.EnumWindows(each, 0); return got
def answers(h): r = ctypes.c_size_t(); return bool(u.SendMessageTimeoutW(h, 0, 0, 0, 2, 200, ctypes.byref(r)))
def left(p): c = w.DWORD(); k.GetExitCodeProcess(p, ctypes.byref(c)); return None if c.value == 259 else c.value

DESK = "measure-starts"; desk = u.CreateDesktopW(DESK, None, None, 0, 0x10000000, None); say("desktop", bool(desk), bool(u.SetThreadDesktop(ctypes.c_void_p(desk))))
ps = processes(); q = os.getpid(); line = []
for _ in range(12):
    line.append(f"{q} {ps[q][1] if q in ps else 'GONE'}")
    if q not in ps or not ps[q][0]: break
    q = ps[q][0]
say("this script and its parents:", " <- ".join(line)); mine = os.getppid()

def start(env, log, wanted):
    """The program, suspended till it is held to a quarter of the processor. [wanted]: tried until it has that process id."""
    for tries in range(4000 if wanted else 1):
        si = SI(); si.cb = ctypes.sizeof(SI); si.desktop = DESK; si.flags = 0x100; si.o = si.e = msvcrt.get_osfhandle(log.fileno()); os.set_handle_inheritable(si.o, True); pi = PI()
        block = ctypes.create_unicode_buffer("\0".join(f"{a}={b}" for a, b in sorted(env.items(), key=lambda x: x[0].upper())) + "\0\0")
        if not k.CreateProcessW(None, ctypes.create_unicode_buffer(subprocess.list2cmdline([exe, "--timed", env["HOME"] + "/docs", env["HOME"] + "/docs/Page.md"])), None, None, True, 0x404, block, None, ctypes.byref(si), ctypes.byref(pi)): raise OSError(ctypes.get_last_error())
        if not wanted or pi.pid == wanted or tries == 3999: break
        k.TerminateProcess(pi.p, 9); k.CloseHandle(pi.t); k.CloseHandle(pi.p)
    if wanted: say(f"wanted id {wanted}, got {pi.pid} after {tries + 1} tries")
    job = ctypes.c_void_p(k.CreateJobObjectW(None, None)); rate = Rate(1 | 4, 2500)
    if not (k.SetInformationJobObject(job, 15, ctypes.byref(rate), 8) and k.AssignProcessToJobObject(job, pi.p)): say("no limit")
    k.ResumeThread(pi.t); k.CloseHandle(pi.t); return pi, job
def ownlog(home):
    logs = [f for f in glob.glob(home + "/.dittocode/**/*.log", recursive=True)]
    return open(max(logs, key=os.path.getmtime), errors="replace").read()[-1500:] if logs else "none"

count = collections.Counter(); run = []; posts = []; n = 0; until = time.time() + minutes * 60; said = time.time()
def begin(slot):
    global n
    for twin in "ab":
        n += 1; home = os.path.abspath(f"pc/{slot}-{twin}"); d = home + "/docs"
        if not os.path.exists(d):
            os.makedirs(d); shutil.copytree(here + "/plugins", home + "/.dittocode/plugins")
            open(d + "/Page.md", "w").write("# Page\n\nSome **bold** text, `code` and a [link](other.md).\n\n- one\n- two\n\n| a | b |\n|---|---|\n| 1 | 2 |\n"); open(d + "/other.md", "w").write("# Other\n")
        env = {q: v for q, v in os.environ.items() if q not in ("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS")}; env.update(HOME=home, USERPROFILE=home)
        log = open(home + "/log", "w"); pi, job = start(env, log, mine if mode == "force" and n % 10 == 1 and mine not in processes() else None)
        run.append(dict(slot=slot, n=n, pi=pi, job=job, t=time.time(), state="opening", home=home, log=log, seen=None, pids={pi.pid}))
def close(r, theirs, own):
    """Asks the windows [theirs] to close, and says of each whose it is."""
    for h in theirs:
        pid = w.DWORD(); u.GetWindowThreadProcessId(h, ctypes.byref(pid)); whose = next((x["n"] for x in run if pid.value in x["pids"]), None); now = time.time()
        if h not in own: count["windows of others in a start's tree"] += 1; say(f"FOREIGN start {r['n']} (id {r['pi'].pid}) {'asks' if mode != 'own' else 'would have asked'} window {h:x} of start {whose} (process {pid.value}) to close; its tree by parent ids:", tree(r["pi"].pid, processes(), False))
        if h in own or mode != "own": posts.append((now, h, pid.value, r["n"], whose)); u.PostMessageW(h, 0x10, 0, 0)
for s in range(slots): begin(s)
while run:
    ps, ws = processes(), windows()
    for r in list(run):
        now = time.time(); gone = left(r["pi"].p); own = theirs = []; fault = None
        if gone is None:
            mineOnly = tree(r["pi"].pid, ps, True); r["pids"].update(mineOnly)
            own = [h for q in mineOnly for h in ws.get(q, [])]; theirs = [h for q in tree(r["pi"].pid, ps, False) for h in ws.get(q, [])]
        if r["state"] == "opening":
            if gone is not None: fault = f"ended {gone}"
            elif own and r["seen"] is None: r["seen"] = now
            elif r["seen"] and now - r["seen"] > 2:
                if all(answers(h) for h in own): r["state"] = "closing"; r["asked"] = now; close(r, theirs, own)
                elif now - r["seen"] > 17: fault = "silent"
            elif r["seen"] is None and now - r["t"] > 40: fault = "no window"
        elif gone is None and now - r["asked"] > 20: fault = "not closed"
        if fault or gone is not None:
            count["starts"] += 1
            if fault:
                asked = [p for p in posts if p[2] in r["pids"] and p[0] >= r["t"]]
                count[fault + (" asked by another start" if any(p[3] != r["n"] for p in asked) else " asked by nobody" if not asked else "")] += 1
                say(f"FAULT {fault}: start {r['n']} (id {r['pi'].pid}, processes {sorted(r['pids'])}) after {now - r['t']:.2f}s; close requests to it:", [f"at {p[0] - began:.2f} by start {p[3]} to {p[1]:x}" for p in asked], "\nOUTPUT", open(r["home"] + "/log", errors="replace").read()[-1500:], "\nLOG", ownlog(r["home"]))
            subprocess.run(["taskkill", "/F", "/T", "/PID", str(r["pi"].pid)], capture_output=True) if gone is None else None
            k.CloseHandle(r["pi"].p); k.CloseHandle(r["job"].value); r["log"].close(); run.remove(r)
            if not any(x["slot"] == r["slot"] for x in run) and time.time() < until: begin(r["slot"])
    time.sleep(.1)
    if time.time() - said > 120: said = time.time(); say("so far", dict(count))
say("==", mode, dict(count))
if "MEASURE_CHILD" in os.environ: open(os.environ["MEASURE_CHILD"], "w").close()
