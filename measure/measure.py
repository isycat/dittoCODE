"""The packaged Windows program's memory at rest, split by kind, on a project whose model is stored."""
import os, sys, subprocess, time, re, glob, ctypes, ctypes.wintypes as w, csv, collections
root = os.getcwd(); exe = [f for f in glob.glob("exe/**/ditto-ide.exe", recursive=True)][0]; exe = os.path.abspath(exe)
md = os.path.join(root, "docs", "ide-performance.md"); kt = os.path.join(root, *"ditto-ide/src/commonMain/kotlin/ditto/ide/code/CodeView.kt".split("/"))
os.makedirs("out", exist_ok=True)
def sh(*a, env=None):
    return subprocess.run(a, capture_output=True, text=True, errors="replace", env=env).stdout
clean = {k: v for k, v in os.environ.items() if k not in ("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS")}
def procs():
    o = sh("powershell", "-NoProfile", "-Command", "Get-CimInstance Win32_Process | Where-Object {$_.Name -in 'ditto-ide.exe','java.exe'} | ForEach-Object { \"$($_.ProcessId)|$($_.Name)|$([int]($_.PrivatePageCount/1MB))|$([int]($_.WorkingSetSize/1MB))|$($_.CommandLine)\" }")
    return [l.split("|", 4) for l in o.splitlines() if l.count("|") >= 4]
k = ctypes.WinDLL("kernel32", use_last_error=True)
class MBI(ctypes.Structure):
    _fields_ = [("base", ctypes.c_ulonglong), ("alloc", ctypes.c_ulonglong), ("aprot", w.DWORD), ("part", w.WORD), ("size", ctypes.c_ulonglong), ("state", w.DWORD), ("prot", w.DWORD), ("type", w.DWORD)]
def regions(pid):
    k.OpenProcess.restype = ctypes.c_void_p; h = ctypes.c_void_p(k.OpenProcess(0x410, False, pid)); a = 0; m = MBI(); by = collections.OrderedDict()
    k.VirtualQueryEx.argtypes = [ctypes.c_void_p, ctypes.c_void_p, ctypes.POINTER(MBI), ctypes.c_size_t]
    while k.VirtualQueryEx(h, a, ctypes.byref(m), ctypes.sizeof(m)):
        if m.state == 0x1000 and m.type == 0x20000: by.setdefault(m.alloc, [0, 0]); by[m.alloc][0] += m.size; by[m.alloc][1] += 1
        a = m.base + m.size
        if a >= 0x7fffffff0000: break
    return by
def run(name, files, secs, opts="", wait_gradle=False):
    env = dict(clean); env["JAVA_TOOL_OPTIONS"] = "-XX:NativeMemoryTracking=summary"
    if opts: env["_JAVA_OPTIONS"] = opts
    p = subprocess.Popen([exe, "--timed", *files], env=env, stdout=open(f"out/{name}.log", "w"), stderr=subprocess.STDOUT); t = time.time()
    seen = False
    while time.time() - t < secs:
        time.sleep(5)
        if p.poll() is not None: break
        j = [q for q in procs() if "GradleDaemon" in q[4]]
        seen = seen or bool(j)
        if wait_gradle and seen and not j: break
    print(f"== {name} after {time.time()-t:.0f}s, gradle seen {seen}, exit {p.poll()}", flush=True)
    if p.poll() is not None:
        print(open(f"out/{name}.log", errors="replace").read()[-3000:], flush=True); sys.exit("the program ended by itself")
    try:
        for q in procs():
            print("  ", q[0], q[1], "private", q[2], "working set", q[3], "" if q[1] == "ditto-ide.exe" else q[4][:60])
            if q[1] != "ditto-ide.exe" or int(q[2]) < 60: continue
            pid = int(q[0]); n = sh("jcmd", str(pid), "VM.native_memory", "summary", "scale=KB", env=clean)
            open(f"out/{name}-nmt.txt", "w").write(n); g = re.search(r"Total: reserved=\d+KB, committed=(\d+)KB", n)
            print("   java", int(g[1]) // 1024 if g else None, {a.strip(): int(b) // 1024 for a, b in re.findall(r"-\s+(.*?) \(reserved=\d+KB, committed=(\d+)KB", n) if int(b) > 3000})
            print("   ", [l.strip() for l in sh("jcmd", str(pid), "GC.heap_info", env=clean).splitlines() if "used" in l])
            by = regions(pid); print("   private commit", sum(v[0] for v in by.values()) >> 20, "in", len(by), "allocations; largest:", [(hex(a), v[0] >> 20) for a, v in sorted(by.items(), key=lambda i: -i[1][0])[:25]])
            sizes = collections.Counter()
            for v in by.values(): sizes[v[0] >> 10] += 1
            print("   by size KB x count:", sorted(((s * c >> 10, s, c) for s, c in sizes.items()), reverse=True)[:14])
            subprocess.run([os.path.abspath("vmmap/vmmap64.exe"), "-accepteula", "-p", str(pid), os.path.abspath(f"out/{name}-vmmap.csv")], timeout=120)
            f = f"out/{name}-vmmap.csv"
            if os.path.exists(f):
                for l in open(f, encoding="utf-8", errors="replace").read().splitlines()[:22]: print("   vm", l[:200])
    except Exception as e: print("   failed", e)
    sys.stdout.flush(); subprocess.run(["taskkill", "/F", "/T", "/PID", str(p.pid)], capture_output=True); time.sleep(3)
run("prime", [root, md, kt], 1200, wait_gradle=True)
for line in open("measure/runs.txt").read().splitlines():
    if line.strip():
        name, secs, which, *o = line.split(None, 3)
        run(name, [md] if which == "md" else [root, md, kt], int(secs), o[0] if o else "")
