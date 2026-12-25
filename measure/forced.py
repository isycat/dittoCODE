"""Ten starts of one program: what its windows do in the 12 s after, and what it says."""
import os, sys, subprocess, time, ctypes, re
src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "starts.py")).read()
head = src[:src.index("os.makedirs(\"out\"")]; sys.argv, argv = ["x", "0", "0"], sys.argv
exec(head.replace('open("measure/starts.txt")', "[]")); exe, name = os.path.abspath(argv[1]), argv[2]
import collections; bad = 0
for n in range(10):
    home = os.path.abspath(f"forced-homes/{n}"); os.makedirs(home + "/project"); open(home + "/project/Notes.md", "w").write("# Notes\n\nSome **bold** text.\n")
    env = {q: v for q, v in os.environ.items() if q not in ("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS")}; env.update(HOME=home, USERPROFILE=home)
    log = open(home + "/log", "w"); p = subprocess.Popen([exe, "--timed", home + "/project/Notes.md"], env=env, stdout=log, stderr=subprocess.STDOUT); t = time.time(); line = []; last = None
    while time.time() - t < 12:
        hs = [h for q in tree(p.pid, children()) for h in windows().get(q, [])]; a = [about(h) for h in hs]; now = (p.poll(), tuple(a))
        if now != last: print(f"{name} {n} {time.time() - t:.1f}s exit {p.poll()} windows {a}", flush=True); last = now
        if p.poll() is not None: break
        time.sleep(.1)
    text = open(home + "/log", errors="replace").read(); failed = "xception" in text; bad += failed
    print(f"{name} {n} failed {failed}:", text[:1500 if n < 2 else 250], flush=True)
    if n == 0 and failed: shot("forced")
    subprocess.run(["taskkill", "/F", "/T", "/PID", str(p.pid)], capture_output=True)
print(f"== {name}: {bad} of 10 failed")
