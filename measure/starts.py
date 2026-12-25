"""Many starts of the packaged Windows programs in turns; every thread's stack where one stops answering for 3 s."""
import os, sys, subprocess, time, glob, ctypes, ctypes.wintypes as w, shutil, random, collections
minutes, beside = float(sys.argv[1]), int(sys.argv[2])
u = ctypes.WinDLL("user32", use_last_error=True); root = os.getcwd()
u.SendMessageTimeoutW.argtypes = [w.HWND, w.UINT, ctypes.c_size_t, ctypes.c_size_t, w.UINT, w.UINT, ctypes.POINTER(ctypes.c_size_t)]
exes = {l.split()[0]: os.path.abspath(f"exe-{l.split()[0]}/ditto-ide.exe") for l in open("measure/starts.txt") if l.strip()}
cdb = next(iter(glob.glob(r"C:\Program Files*\Windows Kits\10\Debuggers\x64\cdb.exe")), None); print("cdb", cdb, flush=True)
def windows():
    got = collections.defaultdict(list)
    @ctypes.WINFUNCTYPE(w.BOOL, w.HWND, w.LPARAM)
    def each(h, _):
        pid = w.DWORD(); u.GetWindowThreadProcessId(h, ctypes.byref(pid)); r = w.RECT(); u.GetWindowRect(h, ctypes.byref(r))
        if u.IsWindowVisible(h) and r.right - r.left > 200: got[pid.value].append(h)
        return True
    u.EnumWindows(each, 0); return got
def shot(name):
    subprocess.run(["powershell", "-c", "Add-Type -A System.Windows.Forms,System.Drawing; $b=New-Object Drawing.Bitmap 1024,768; [Drawing.Graphics]::FromImage($b).CopyFromScreen(0,0,0,0,$b.Size); $b.Save('shot.png')"])
    import base64; print("PICTURE", name, base64.b64encode(open("shot.png", "rb").read()).decode() if os.path.exists("shot.png") else None, flush=True)
class PE(ctypes.Structure):
    _fields_ = [("size", w.DWORD), ("usage", w.DWORD), ("pid", w.DWORD), ("heap", ctypes.c_size_t), ("mod", w.DWORD), ("threads", w.DWORD), ("parent", w.DWORD), ("pri", w.LONG), ("flags", w.DWORD), ("exe", ctypes.c_wchar * 260)]
k = ctypes.WinDLL("kernel32"); k.CreateToolhelp32Snapshot.restype = ctypes.c_void_p
def children():
    s = ctypes.c_void_p(k.CreateToolhelp32Snapshot(2, 0)); e = PE(); e.size = ctypes.sizeof(PE); out = collections.defaultdict(list); ok = k.Process32FirstW(s, ctypes.byref(e))
    while ok: out[e.parent].append(e.pid); ok = k.Process32NextW(s, ctypes.byref(e))
    k.CloseHandle(s); return out
def tree(pid, c):
    # Windows uses a process's id again, so a parent named can be a later one: each is taken once.
    out = [pid]
    for q in out: out += [x for x in c.get(q, []) if x and x not in out]
    return out
u.GetClassNameW.argtypes = u.GetWindowTextW.argtypes = [w.HWND, w.LPWSTR, ctypes.c_int]
def about(h):
    """What a window is, and whether it is still there and answers: a handle whose window has closed doesn't answer either."""
    c, t = ctypes.create_unicode_buffer(100), ctypes.create_unicode_buffer(100); pid = w.DWORD(); u.GetWindowThreadProcessId(h, ctypes.byref(pid)); u.GetClassNameW(h, c, 100)
    ok = answers(h); why = ctypes.get_last_error(); there = bool(u.IsWindow(h))
    return f"{h:x} pid {pid.value} class {c.value!r} there {there} visible {bool(u.IsWindowVisible(h))} answers {ok} error {0 if ok else why}"
def answers(h):
    r = ctypes.c_size_t(); return bool(u.SendMessageTimeoutW(h, 0, 0, 0, 2, 200, ctypes.byref(r)))
os.makedirs("out", exist_ok=True); count = collections.Counter(); hung = collections.Counter(); unseen = collections.Counter(); n = 0; thrown = collections.Counter(); quiet = collections.defaultdict(list)
class Start:
    def __init__(s, name):
        global n; n += 1; s.id = n; s.name = name; s.home = os.path.abspath(f"homes/{n}"); d = s.home + "/project"; os.makedirs(d + "/docs")
        for f, t in {"Notes.md": "# Notes\n\nSome **bold** text and `code`.\n\n- one\n- two\n", "a.json": "{}", "b.yaml": "a: 1", "c.kt": "val a = 1", "d.rs": "fn main() {}", "e.toml": "a = 1", "f.csv": "a,b\n1,2", "g.html": "<p>a", "h.py": "a = 1", "i.svg": "<svg/>", "docs/x.md": "# x"}.items(): open(d + "/" + f, "w").write(t)
        files = [d, d + "/Notes.md"] if n // len(exes) % 2 else [d + "/Notes.md"]; s.files = len(files)
        env = {q: v for q, v in os.environ.items() if q not in ("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS")}; env.update(HOME=s.home, USERPROFILE=s.home)
        s.log = open(s.home + "/log", "w"); s.p = subprocess.Popen([exes[name], "--timed", *files], env=env, stdout=s.log, stderr=subprocess.STDOUT); s.t = time.time(); s.shown = None; s.good = None; s.quiet = 0; s.last = None; s.told = False
    def step(s, ws, c):
        """True once it is done with."""
        now = time.time(); hs = [(q, h) for q in tree(s.p.pid, c) for h in ws.get(q, [])]
        if hs and s.shown is None: s.shown = s.good = now
        if hs and all(answers(h) for _, h in hs): s.good = time.time()
        if s.shown: s.quiet = max(s.quiet, time.time() - s.good, s.good - (s.last or s.good)); s.last = s.good
        if s.shown and time.time() - s.good > 8:
            hung[s.name] += 1; print(f"HUNG {s.name} start {s.id} files {s.files} window after {s.shown - s.t:.1f}s, silent since {s.good - s.t:.1f}s", flush=True)
            for pid in {q for q, _ in hs}:
                if cdb:
                    o = subprocess.run([cdb, "-p", str(pid), "-pv", "-c", ".lines -d; lm; ~*kn 70; qd"], capture_output=True, text=True, errors="replace").stdout; open(f"out/hung-{s.name}-{s.id}-{pid}.txt", "w").write(o); print(o[:60000] if hung[s.name] <= 2 else o[:200], flush=True)
            print("log:", open(s.home + "/log", errors="replace").read()[-1500:]); 
            for i in range(6): print("after", i * 2, "s:", " | ".join(about(h) for _, h in hs), "exit", s.p.poll(), flush=True); time.sleep(2)
            print("windows now:", " | ".join(about(h) for q in tree(s.p.pid, children()) for h in windows().get(q, [])), flush=True); return True
        if s.shown and now - s.shown > 3.5: return True
        if s.shown is None and now - s.t > 25: unseen[s.name] += 1; print(f"NO WINDOW {s.name} start {s.id} exit {s.p.poll()}", open(s.home + "/log", errors="replace").read()[-800:], flush=True); return True
        return False
    def end(s):
        text = open(s.home + "/log", errors="replace").read()
        if "xception" in text or "rror" in text:
            thrown[s.name] += 1; print(f"THROWN {s.name} start {s.id} files {s.files}\n{text[:14000] if thrown[s.name] <= 6 else text[:600]}", flush=True)
            if thrown[s.name] <= 2: shot(f"{s.name}-{s.id}")
        count[s.name] += 1; quiet[s.name, s.files].append(s.quiet); subprocess.run(["taskkill", "/F", "/T", "/PID", str(s.p.pid)], capture_output=True); s.log.close(); shutil.rmtree(s.home, ignore_errors=True)
until = time.time() + minutes * 60; running = []; turn = 0; names = list(exes); said = time.time()
while time.time() < until or running:
    while len(running) < beside and time.time() < until: running.append(Start(names[turn % len(names)])); turn += 1; time.sleep(.3)
    ws, c = windows(), children()
    for s in list(running):
        if s.step(ws, c): s.end(); running.remove(s)
    time.sleep(.05)
    if time.time() - said > 120: said = time.time(); print("so far", dict(count), "hung", dict(hung), "thrown", dict(thrown), "no window", dict(unseen), flush=True)
print("==", dict(count), "hung", dict(hung), "thrown", dict(thrown), "no window", dict(unseen))
for (name, files), v in sorted(quiet.items()):
    v.sort(); print("QUIET", name, "directory" if files == 2 else "file alone", len(v), "starts, median %.2f s, 90%% %.2f s, longest %.2f s, over 3 s: %d" % (v[len(v) // 2], v[len(v) * 9 // 10], v[-1], sum(x > 3 for x in v)))
import platform; print("cpu", platform.processor(), os.cpu_count(), subprocess.run(["powershell", "-c", "(Get-CimInstance Win32_Processor).Name"], capture_output=True, text=True).stdout.strip())
