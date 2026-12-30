#!/usr/bin/env python3
"""Updates a packaged dittoCODE, built from main's own files with a lower version, to a release that is public on GitHub.
    trial.py <directory> <old> <new> <step ...>   steps: next, now
<directory> has <old>/ with the program (or bundle)."""
import hashlib, os, pathlib, re, shutil, signal, subprocess, sys, tempfile, time, urllib.request
given, OLD, NEW, steps = pathlib.Path(sys.argv[1]).resolve(), sys.argv[2], sys.argv[3], sys.argv[4:]
windows, mac = sys.platform == "win32", sys.platform == "darwin"
system = "windows-x64" if windows else "macos-arm64" if mac else "linux-x64"
name = "ditto-ide.exe" if windows else "ditto-ide.app" if mac else "ditto-ide"
shots = given / "shots"; shots.mkdir(exist_ok=True)
work = pathlib.Path(tempfile.mkdtemp(prefix="ide-updates-")).resolve()

old = given / OLD / name
# The program as GitHub gives it to anyone, to know it by.
fetched = given / NEW; fetched.mkdir(exist_ok=True)
site = f"https://github.com/isycat/dittoCODE/releases/download/release-{NEW}/"
for f in ("update.json", "ditto-ide-mac.zip" if mac else name):
    urllib.request.urlretrieve(site + f, fetched / f)
    print("downloaded", f, hashlib.sha256((fetched / f).read_bytes()).hexdigest(), flush=True)
if mac: subprocess.run(["ditto", "-x", "-k", str(fetched / "ditto-ide-mac.zip"), str(fetched)], check=True)
new = fetched / name

def print_of(p):
    # A Mac's bundle by its own version and its program's hash.
    f = p / "Contents/MacOS/ditto-ide" if mac else p
    return hashlib.sha256(f.read_bytes()).hexdigest() if f.exists() else None
prints = {print_of(old): OLD, print_of(new): NEW}
def shot(n):
    f = shots / f"{system}-{n}.png"
    if windows:
        subprocess.run(["powershell", "-NoProfile", "-Command", f"Add-Type -A System.Windows.Forms,System.Drawing;$b=[Windows.Forms.Screen]::PrimaryScreen.Bounds;$i=New-Object Drawing.Bitmap $b.Width,$b.Height;[Drawing.Graphics]::FromImage($i).CopyFromScreen(0,0,0,0,$i.Size);$i.Save('{f}')"])
    elif mac: subprocess.run(["screencapture", "-x", str(f)])
    else: subprocess.run(["import", "-window", "root", str(f)])
def enter():
    if windows: subprocess.run(["powershell", "-NoProfile", "-Command", "$w=New-Object -Com WScript.Shell;$w.SendKeys('{ENTER}')"])
    elif mac: subprocess.run(["osascript", "-e", 'tell application "System Events" to key code 36'])
    else: subprocess.run(["xdotool", "key", "Return"])

class Place:
    """A copy of the old program in a directory of its own, with a home of its own."""
    def __init__(self, n, program=old):
        self.dir = work / n / "apps of mine"; self.dir.mkdir(parents=True); self.home = work / n / "home"; self.home.mkdir()
        self.program = self.dir / name; self.started = []
        (shutil.copytree if mac else shutil.copy2)(program, self.program, **({"symlinks": True} if mac else {}))
        self.project = work / n / "project"; self.project.mkdir()
        (self.project / "settings.gradle.kts").write_text('rootProject.name = "trial"\n')
        self.kt = self.project / "Main.kt"; self.kt.write_text("fun twice(x: Int) = x * 2\n\nfun main() = println(twice(21))\n")
        self.env = {**os.environ, "HOME": str(self.home), "USERPROFILE": str(self.home), "JAVA_TOOL_OPTIONS": "-Dditto.ide.gradle.read=false"}
        self.log = work / n / "said.log"
    def version(self): return prints.get(print_of(self.program))
    def trying(self):
        w = self.dir / f".{'ditto-ide'}.update"; return w.exists() and "trying" in w.read_text()
    def start(self, *files):
        exe = self.program / "Contents/MacOS/ditto-ide" if mac else self.program
        p = subprocess.Popen([str(exe), *map(str, files)], env=self.env, cwd=self.dir, stdout=open(self.log, "ab"), stderr=subprocess.STDOUT); self.started.append(p); return p
    def until(self, what, done, seconds=150):
        since = time.time()
        while not done():
            if time.time() - since > seconds: self.fail(f"{what}: not after {seconds} s")
            time.sleep(0.5)
        print(f"  {what}: {time.time() - since:.0f} s", flush=True)
    def running(self):
        """The program's processes, by their path."""
        if windows:
            out = subprocess.run(["powershell", "-NoProfile", "-Command", f"Get-CimInstance Win32_Process | ? {{ $_.ExecutablePath -like '{work}*' }} | % {{ $_.ProcessId }}"], capture_output=True, text=True).stdout
            return [int(x) for x in out.split()]
        out = subprocess.run(["ps", "-eo", "pid,args"], capture_output=True, text=True).stdout
        return [int(l.split()[0]) for l in out.splitlines() if str(self.dir) in l and "trial.py" not in l]
    def stop(self):
        for pid in self.running():
            try: os.kill(pid, signal.SIGTERM)
            except OSError: pass
        time.sleep(4)
        for pid in self.running():
            try: os.kill(pid, signal.SIGTERM if windows else signal.SIGKILL)
            except OSError: pass
        time.sleep(1)
    def tell(self):
        print("  beside it:", sorted(f.name for f in self.dir.iterdir()))
        apps = self.dir / "apps"
        if apps.exists(): print("  apps:", sorted(f.name for f in apps.iterdir()))
        print("  home:", sorted(str(f.relative_to(self.home)) for f in self.home.rglob("*") if f.is_file())[:60])
        for f in self.home.rglob("*.log"): print(f"--- {f.name}\n" + f.read_text(errors="replace")[-2500:])
        print("--- said\n" + "\n".join(l for l in self.log.read_text(errors="replace").splitlines() if "Picked up" not in l)[-2000:], flush=True)
    def fail(self, why):
        shot("failed"); print("FAILED", why); self.tell(); self.stop(); sys.exit(1)

if "next" in steps:
    print("next: chosen for the next launch, unseen", flush=True)
    p = Place("next")
    kept = p.home / ".dittocode/ide/preferences"; kept.mkdir(parents=True); (kept / "update.next").write_text(NEW)
    p.start(p.kt); p.until("the new version is in place", lambda: p.version() == NEW and p.trying()); p.stop()
    p.start(p.kt); p.until("the new version runs and lets go of the one before", lambda: not p.trying()); shot("next-new"); time.sleep(2); p.stop(); p.tell()
if "now" in steps:
    print("now: asked, answered with Enter, pressed once more as it downloads", flush=True)
    p = Place("now"); p.start(p.kt); time.sleep(25); shot("now-asked"); enter(); time.sleep(0.2 if not mac else 0); enter(); time.sleep(1); shot("now-working")
    first = p.started[0].pid
    p.until("the new version is in place", lambda: p.version() == NEW)
    p.until("the old one has ended", lambda: p.started[0].poll() is not None, 60)
    p.until("the new one runs", lambda: p.running(), 60)
    p.until("and stays", lambda: not p.trying(), 90); shot("now-new"); p.stop(); p.tell()
print("OK"); shutil.rmtree(work, ignore_errors=True)
