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
    # With the scan code a keyboard sends, and as an extended key where it is one (End), else shortcuts are not known.
    ext = lambda v: 1 if v == 0x23 else 0
    for v in vks: u.keybd_event(v, u.MapVirtualKeyW(v, 0), ext(v), 0); time.sleep(.01)
    for v in reversed(vks): u.keybd_event(v, u.MapVirtualKeyW(v, 0), ext(v) | 2, 0); time.sleep(.01)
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
def shot(name):
    c = ("Add-Type -AssemblyName System.Windows.Forms,System.Drawing; $b=[System.Windows.Forms.SystemInformation]::VirtualScreen; $i=New-Object System.Drawing.Bitmap $b.Width,$b.Height; "
         "$g=[System.Drawing.Graphics]::FromImage($i); $g.CopyFromScreen($b.X,$b.Y,0,0,$i.Size); $m=New-Object IO.MemoryStream; $i.Save($m,[System.Drawing.Imaging.ImageFormat]::Jpeg); [Convert]::ToBase64String($m.ToArray())")
    print(f"SHOT {name} " + subprocess.run(["powershell", "-NoProfile", "-Command", c], capture_output=True, text=True).stdout.strip(), flush=True)
if os.path.exists("measure/hints-look.txt"):
    p = start(list(exes.values())[0]); time.sleep(45); ps = procs(); ids = {int(q[0]) for q in ps if q[1] == "ditto-ide.exe"}
    _, h, rect = window(ids); print("window", h, rect.left, rect.top, rect.right, rect.bottom, "foreground", u.GetForegroundWindow(), ids); shot("before")
    print("set", u.SetForegroundWindow(h)); u.SetCursorPos((rect.left + rect.right) // 2, (rect.top + rect.bottom) // 2); u.mouse_event(2, 0, 0, 0, 0); u.mouse_event(4, 0, 0, 0, 0); time.sleep(.5)
    print("foreground", u.GetForegroundWindow()); key(0x23); key(0x20); key(0xBF); key(0xBF); key(0x41); time.sleep(1); shot("typed"); key(0x11, 0x53); time.sleep(3); shot("saved"); print("DIFF", subprocess.run(["git", "diff", "--", K], capture_output=True, text=True).stdout[-300:]); end(p)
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
