"""Holds the first thread of the next ditto-ide.exe that a ditto-ide.exe started, so its window stops answering: a hang made on purpose."""
import sys, time, ctypes, ctypes.wintypes as w
k = ctypes.windll.kernel32; k.CreateToolhelp32Snapshot.restype = k.OpenThread.restype = ctypes.c_void_p
class P(ctypes.Structure): _fields_ = [("size", w.DWORD), ("u", w.DWORD), ("pid", w.DWORD), ("heap", ctypes.c_void_p), ("m", w.DWORD), ("threads", w.DWORD), ("parent", w.DWORD), ("pri", w.LONG), ("f", w.DWORD), ("exe", ctypes.c_char * 260)]
class T(ctypes.Structure): _fields_ = [("size", w.DWORD), ("u", w.DWORD), ("tid", w.DWORD), ("pid", w.DWORD), ("a", w.LONG), ("b", w.LONG), ("f", w.DWORD)]
def walk(kind, make, first, after):
    s = ctypes.c_void_p(k.CreateToolhelp32Snapshot(kind, 0)); e = make(); e.size = ctypes.sizeof(make); ok = first(s, ctypes.byref(e)); all = []
    while ok: all.append(make.from_buffer_copy(e)); ok = after(s, ctypes.byref(e))
    k.CloseHandle(s); return all
def programs(): ps = [p for p in walk(2, P, k.Process32First, k.Process32Next) if p.exe.lower() == b"ditto-ide.exe"]; ids = {p.pid for p in ps}; return {p.pid for p in ps if p.parent in ids}
was = programs(); until = time.time() + 60
while time.time() < until:
    new = programs() - was
    if new:
        pid = new.pop(); time.sleep(float(sys.argv[1])); tid = [t.tid for t in walk(4, T, k.Thread32First, k.Thread32Next) if t.pid == pid][0]
        h = ctypes.c_void_p(k.OpenThread(2, False, tid)); print("held thread %x of %d, was %d" % (tid, pid, k.SuspendThread(h)), flush=True); break
    time.sleep(.05)
else: print("nothing to hold")
