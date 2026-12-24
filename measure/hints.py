"""From a key at rest to the analysis of the new text kept, per program, on Windows. hints.txt: `name Build-run-id` lines."""
import os, sys, subprocess, time, glob, ctypes, ctypes.wintypes as w, statistics
root = os.getcwd(); K = "ditto-ide/src/commonMain/kotlin/ditto/ide/code/CodeView.kt"; kt = os.path.join(root, *K.split("/"))
KEYS, ROUNDS, PAUSE = 5, 2, 18
clean = {k: v for k, v in os.environ.items() if k not in ("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS")}
u = ctypes.WinDLL("user32", use_last_error=True); u.SetProcessDPIAware()
def marks():
    fs = [f for f in glob.glob(root + "/.dittocode/cache/kotlin-marks/*") if len(os.path.basename(f)) == 32]
    return max((os.stat(f).st_mtime_ns for f in fs), default=0)
def key(*vks):
    for v in vks: u.keybd_event(v, 0, 0, 0)
    for v in reversed(vks): u.keybd_event(v, 0, 2, 0)
    time.sleep(.03)
def window(pids):
    best = []
    @ctypes.WINFUNCTYPE(w.BOOL, w.HWND, w.LPARAM)
    def each(h, _):
        pid = w.DWORD(); u.GetWindowThreadProcessId(h, ctypes.byref(pid)); r = w.RECT(); u.GetWindowRect(h, ctypes.byref(r))
        if pid.value in pids and u.IsWindowVisible(h): best.append(((r.right - r.left) * (r.bottom - r.top), h, r))
        return True
    u.EnumWindows(each, 0); return max(best, key=lambda b: b[0]) if best else None
def procs():
    o = subprocess.run(["powershell", "-NoProfile", "-Command", "Get-CimInstance Win32_Process | Where-Object {$_.Name -in 'ditto-ide.exe','java.exe'} | ForEach-Object { \"$($_.ProcessId)|$($_.Name)|$($_.CommandLine)\" }"], capture_output=True, text=True).stdout
    return [l.split("|", 2) for l in o.splitlines() if l.count("|") >= 2]
def start(exe):
    subprocess.run(["git", "checkout", "-q", "--", K]); return subprocess.Popen([exe, root, kt], env=clean, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
def end(p): subprocess.run(["taskkill", "/F", "/T", "/PID", str(p.pid)], capture_output=True); time.sleep(3)
programs = [l.split() for l in open("measure/hints.txt") if l.strip()]
exes = {n: os.path.abspath(f"exe-{n}/ditto-ide.exe") for n, _ in programs}
for n, e in exes.items(): assert os.path.isfile(e), glob.glob(f"exe-{n}/**", recursive=True)
p = start(exes[programs[0][0]]); t = time.time(); seen = False
while time.time() - t < 700:
    time.sleep(5); g = any("GradleDaemon" in q[2] for q in procs()); seen = seen or g
    if p.poll() is not None: sys.exit("the program ended by itself")
    if seen and not g: break
print(f"primed in {time.time() - t:.0f}s, gradle seen {seen}", flush=True); end(p)
got = {n: [] for n in exes}
for r in range(ROUNDS):
    for n in (list(exes) if r % 2 == 0 else list(reversed(exes))):
        p = start(exes[n]); time.sleep(50)
        _, h, rect = window({int(q[0]) for q in procs() if q[1] == "ditto-ide.exe"}); u.SetForegroundWindow(h)
        u.SetCursorPos((rect.left + rect.right) // 2, (rect.top + rect.bottom) // 2); u.mouse_event(2, 0, 0, 0, 0); u.mouse_event(4, 0, 0, 0, 0); time.sleep(.5)
        key(0x23); key(0x20); key(0xBF); key(0xBF); time.sleep(PAUSE); out = []
        for _ in range(KEYS):
            m = marks(); t = time.time(); key(0x41); key(0x11, 0x53)
            while marks() == m and time.time() - t < 30: time.sleep(.004)
            out.append(round((time.time() - t) * 1000)); time.sleep(PAUSE)
        changed = subprocess.run(["git", "diff", "--", K], capture_output=True, text=True).stdout
        print(n, "ms:", out, "| edited:", [l for l in changed.splitlines() if l.startswith("+") and not l.startswith("+++")][:2], flush=True); got[n] += out; end(p)
for n, v in got.items(): print("==", n, "median", statistics.median(v), "of", len(v), "from", min(v), "to", max(v))
