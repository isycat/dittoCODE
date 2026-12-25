"""Starts of the packaged Windows programs in turn. For each: when its window shows, how long it then doesn't answer, and
what its interface thread was doing meanwhile, sampled. start.py <minutes> <percent of the processor, 100 for no limit>"""
import bisect, collections, ctypes, ctypes.wintypes as w, glob, msvcrt, os, random, re, statistics, subprocess, sys, threading, time
minutes, percent = float(sys.argv[1]), int(sys.argv[2])
names = [os.path.basename(d)[4:] for d in sorted(glob.glob("exe-*"))]
u, k, ps = ctypes.WinDLL("user32"), ctypes.WinDLL("kernel32"), ctypes.WinDLL("psapi")
V = ctypes.c_void_p
k.CreateJobObjectW.restype = V
class SI(ctypes.Structure):
    _fields_ = [("cb", w.DWORD), ("r", w.LPWSTR), ("desktop", w.LPWSTR), ("title", w.LPWSTR)] + [(n, w.DWORD) for n in ("x", "y", "xs", "ys", "xc", "yc", "fill", "flags")] + [("show", w.WORD), ("r2", w.WORD), ("r3", V), ("i", w.HANDLE), ("o", w.HANDLE), ("e", w.HANDLE)]
class PI(ctypes.Structure): _fields_ = [("p", w.HANDLE), ("t", w.HANDLE), ("pid", w.DWORD), ("tid", w.DWORD)]
class Rate(ctypes.Structure): _fields_ = [("flags", w.DWORD), ("rate", w.DWORD)]
class MI(ctypes.Structure): _fields_ = [("base", V), ("size", w.DWORD), ("entry", V)]
u.SendMessageTimeoutW.argtypes = [w.HWND, w.UINT, ctypes.c_size_t, ctypes.c_size_t, w.UINT, w.UINT, ctypes.POINTER(ctypes.c_size_t)]
u.GetClassNameW.argtypes = [w.HWND, w.LPWSTR, ctypes.c_int]
class PE(ctypes.Structure): _fields_ = [("size", w.DWORD), ("usage", w.DWORD), ("pid", w.DWORD), ("heap", ctypes.c_size_t), ("mod", w.DWORD), ("threads", w.DWORD), ("parent", w.DWORD), ("pri", w.LONG), ("flags", w.DWORD), ("exe", ctypes.c_wchar * 260)]
class TE(ctypes.Structure): _fields_ = [(n, w.DWORD) for n in ("size", "usage", "tid", "pid")] + [("pri", w.LONG), ("delta", w.LONG), ("flags", w.DWORD)]
k.CreateToolhelp32Snapshot.restype = k.OpenThread.restype = k.OpenProcess.restype = V
def listed(kind, e, first, following):
    s = V(k.CreateToolhelp32Snapshot(kind, 0)); e.size = ctypes.sizeof(e); ok = first(s, ctypes.byref(e))
    while ok: yield e; ok = following(s, ctypes.byref(e))
    k.CloseHandle(s)
def child(pid):
    """The program itself, which the packed one unpacks and starts: its process and its first thread."""
    q = next((e.pid for e in listed(2, PE(), k.Process32FirstW, k.Process32NextW) if e.parent == pid and "ditto" in e.exe.lower()), None)
    t = q and next((e.tid for e in listed(4, TE(), k.Thread32First, k.Thread32Next) if e.pid == q), None)
    return (q, V(k.OpenThread(0x1FFFFF, False, t)), V(k.OpenProcess(0x1FFFFF, False, q))) if t else None
def window(pid):
    got = []
    @ctypes.WINFUNCTYPE(w.BOOL, w.HWND, w.LPARAM)
    def each(h, _):
        q = w.DWORD(); u.GetWindowThreadProcessId(h, ctypes.byref(q))
        if q.value == pid and u.IsWindowVisible(h):
            c = ctypes.create_unicode_buffer(100); u.GetClassNameW(h, c, 100)
            if "ComposeNativeWindow" in c.value: got.append(h)
        return True
    u.EnumWindows(each, 0); return got[0] if got else None
def modules(p):
    a = (V * 1024)(); n = w.DWORD(); ps.EnumProcessModulesEx(p, a, ctypes.sizeof(a), ctypes.byref(n), 3); out = []
    for b in a[:n.value // 8]:
        s = ctypes.create_unicode_buffer(300); m = MI(); ps.GetModuleBaseNameW(p, V(b), s, 300); ps.GetModuleInformation(p, V(b), ctypes.byref(m), ctypes.sizeof(m)); out.append((b, m.size, s.value.lower()))
    return sorted(out)
# A thread's context needs 16-byte alignment; its instruction pointer is at 0xF8, what is asked for at 0x30.
raw = ctypes.create_string_buffer(1232 + 16); at = (ctypes.addressof(raw) + 15) & ~15
def sample(t):
    if k.SuspendThread(t) == 0xFFFFFFFF: return None
    ctypes.c_uint32.from_address(at + 0x30).value = 0x100001
    ok = k.GetThreadContext(t, V(at)); ip = ctypes.c_uint64.from_address(at + 0xF8).value
    k.ResumeThread(t); return ip if ok else None
def symbols(exe):
    o = subprocess.run([r"C:\msys64\ucrt64\bin\nm.exe", "--defined-only", "-n", exe], capture_output=True, text=True, errors="replace").stdout
    got = [(int(m[1], 16), m[2]) for m in re.finditer(r"^([0-9a-f]+) [tT] (.*)$", o, re.M)]
    print(os.path.dirname(exe), "symbols", len(got), flush=True); return [a for a, _ in got], [b for _, b in got]
def imagebase(exe):
    b = open(exe, "rb").read(4096); pe = int.from_bytes(b[60:64], "little"); return int.from_bytes(b[pe + 48:pe + 56], "little")
table = {}; base = {}
def known(name, p):
    if name in table: return
    s = ctypes.create_unicode_buffer(600); ps.GetModuleFileNameExW(p, None, s, 600); print(name, s.value); table[name] = symbols(s.value); base[name] = imagebase(s.value)
def once(name):
    home = os.path.abspath(f"home-{name}"); d = home + "/docs"
    if not os.path.exists(d):
        os.makedirs(d)
        open(d + "/Page.md", "w").write("# Page\n\nSome **bold** text, `code` and a [link](other.md).\n\n- one\n- two\n\n| a | b |\n|---|---|\n| 1 | 2 |\n"); open(d + "/other.md", "w").write("# Other\n")
    env = {q: v for q, v in os.environ.items() if q not in ("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS")}; env.update(HOME=home, USERPROFILE=home)
    log = open(home + "/log", "w"); si = SI(); si.cb = ctypes.sizeof(SI); si.flags = 0x100; si.o = si.e = msvcrt.get_osfhandle(log.fileno()); os.set_handle_inheritable(si.o, True); pi = PI()
    block = ctypes.create_unicode_buffer("\0".join(f"{a}={b}" for a, b in sorted(env.items(), key=lambda x: x[0].upper())) + "\0\0")
    line = ctypes.create_unicode_buffer(subprocess.list2cmdline([os.path.abspath(f"exe-{name}/ditto-ide.exe"), "--timed", d, d + "/Page.md"]))
    if not k.CreateProcessW(None, line, None, None, True, 0x404, block, None, ctypes.byref(si), ctypes.byref(pi)): raise OSError(k.GetLastError())
    job = V(k.CreateJobObjectW(None, None)); rate = Rate(1 | 4, percent * 100)
    if percent < 100 and not k.SetInformationJobObject(job, 15, ctypes.byref(rate), 8): print("no limit")
    k.AssignProcessToJobObject(job, V(pi.p)); t0 = time.perf_counter(); k.ResumeThread(V(pi.t))
    c = None
    while c is None and time.perf_counter() - t0 < 60: c = child(pi.pid)
    if c is None: k.TerminateJobObject(job, 0); return None
    pid, ui, process = c; began = time.perf_counter() - t0; t0 += began
    seen = []; done = threading.Event()
    def sampling():
        while not done.is_set():
            ip = sample(ui); seen.append((time.perf_counter() - t0, ip)); time.sleep(.004)
    s = threading.Thread(target=sampling); s.start(); h = None
    while h is None and time.perf_counter() - t0 < 60: h = window(pid); time.sleep(.005)
    shown = time.perf_counter() - t0; waits = []
    while h and time.perf_counter() - t0 < shown + 4:
        a = time.perf_counter(); r = ctypes.c_size_t(); u.SendMessageTimeoutW(h, 0, 0, 0, 0, 8000, ctypes.byref(r)); waits.append((a - t0, time.perf_counter() - a)); time.sleep(.005)
    done.set(); s.join(); m = modules(process); known(name, process); k.TerminateJobObject(job, 0); k.WaitForSingleObject(V(pi.p), 5000)
    for x in (V(pi.p), V(pi.t), job, ui, process): k.CloseHandle(x)
    log.close(); first = re.search(r"composed (\d+) ms", open(home + "/log", errors="replace").read())
    return (dict(unpacker=began * 1000, window=shown * 1000, first=waits[0][1] * 1000, silent=sum(b for _, b in waits if b > .05) * 1000, longest=max(b for _, b in waits) * 1000, composed=int(first[1]) if first else -1), seen, m, shown, waits) if h else None
def where(name, ip, m):
    i = bisect.bisect_right(m, (ip, 1 << 40, "")) - 1
    if i < 0 or ip >= m[i][0] + m[i][1]: return "made at run time", ""
    if m[i][2] != "ditto-ide.exe": return m[i][2], ""
    a, b = table.get(name, ([], [])); j = bisect.bisect_right(a, ip - m[i][0] + base.get(name, 0)) - 1; return m[i][2], b[j][:110] if a and j >= 0 else ""
got = collections.defaultdict(list); mods = collections.defaultdict(collections.Counter); funs = collections.defaultdict(collections.Counter); until = time.time() + minutes * 60; turn = 0
while time.time() < until:
    for name in random.sample(names, len(names)):
        r = once(name)
        if r is None: print("no window", name, flush=True); continue
        if turn < 2: continue  # what a first start makes for the next ones
        got[name].append(r[0]); busy = [(a, a + b) for a, b in r[4] if b > .05]; times = r[1]
        for i, (t, ip) in enumerate(times[:-1]):
            if ip is None: continue
            part = "before" if t < r[3] else "silent" if any(a <= t < b for a, b in busy) else None
            if part: ms = (times[i + 1][0] - t) * 1000; a, b = where(name, ip, r[2]); mods[name, part][a] += ms; funs[name, part][a, b] += ms
    turn += 1
print("processor", percent, "%")
for name in names: print(name, "kept beside it:", sorted({os.path.basename(x) for x in glob.glob(f"exe-{name}/**/*", recursive=True) if x.endswith((".png", ".ttf"))}))
for name in names:
    v = got[name]
    if not v: print(name, "never answered"); continue
    print(f"{name:12}", len(v), "starts;", "; ".join(f"{q} {statistics.median(x[q] for x in v):.0f} [{sorted(x[q] for x in v)[len(v) // 4]:.0f}, {sorted(x[q] for x in v)[len(v) * 3 // 4]:.0f}]" for q in v[0]))
for part in ("before", "silent"):
    for name in names: print(f"\n{part} {name}, ms a start:", ", ".join(f"{a} {b / max(1, len(got[name])):.0f}" for a, b in mods[name, part].most_common(14)))
    for name in names: print(f"\n{part} {name}:", *(f"  {b / max(1, len(got[name])):.1f} {a[0]} {a[1]}" for a, b in funs[name, part].most_common(25)), sep="\n")
