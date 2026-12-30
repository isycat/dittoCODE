#!/usr/bin/env python3
"""Tries updating packaged dittoCODE from OLD to NEW off a local server that answers as GitHub does.
    updates_trial.py <directory> <port> <step ...>   steps: next, now, plugins
<directory> has <OLD>/ and <NEW>/ with the program (or bundle), key (whole key), tool/ (packaging tool's jars), smoke-plugin.jar."""
import hashlib, http.server, json, os, pathlib, re, shutil, signal, subprocess, sys, tempfile, threading, time, zipfile
OLD, NEW = "1.3.0", "1.4.0"
given, port, steps = pathlib.Path(sys.argv[1]).resolve(), int(sys.argv[2]), sys.argv[3:]
windows, mac = sys.platform == "win32", sys.platform == "darwin"
system = "windows-x64" if windows else "macos-arm64" if mac else "linux-x64"
name = "ditto-ide.exe" if windows else "ditto-ide.app" if mac else "ditto-ide"
keys = {k: (given / f"key-{k}").read_text().strip() for k in "abc"}  # the one in use, the next, one the program does not know
shots = given / "shots"; shots.mkdir(exist_ok=True)
work = pathlib.Path(tempfile.mkdtemp(prefix="ide-updates-")).resolve()
pages, asked = {}, []

class GitHub(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def do_GET(self):
        path = self.path.split("?")[0]; asked.append(path)
        body = pages.get(path.removeprefix("/stored")); part = re.fullmatch(r"bytes=(\d+)-(\d+)", self.headers.get("Range") or "")
        status, location, length = (404 if body is None else 200), None, 0
        if body is not None and path.startswith("/isycat/"): status, location, body = 302, "/stored" + path, b""
        elif body is not None and part: status, body = 206, body[int(part[1]):int(part[2]) + 1]
        self.send_response(status)
        if location: self.send_header("Location", location)
        self.send_header("Content-Length", str(len(body or b""))); self.end_headers(); self.wfile.write(body or b"")
    def log_message(self, *a): pass
server = http.server.ThreadingHTTPServer(("127.0.0.1", port), GitHub)
threading.Thread(target=server.serve_forever, daemon=True).start()

old, new = given / OLD / name, given / NEW / name
asset = new
if mac:
    asset = given / "ditto-ide-mac.zip"
    if not asset.exists(): subprocess.run(["ditto", "-c", "-k", "--keepParent", str(new), str(asset)], check=True)
java = str(pathlib.Path(os.environ["JAVA_HOME"]) / "bin/java") if "JAVA_HOME" in os.environ else "java"
def signed(version, key):
    """The release [version] as signed with [key], the same program in it whatever its number."""
    manifest = work / f"update-{version}-{key}.json"
    subprocess.run([java, "-cp", str(given / "tool/*"), "toolkit.packaging.Cli", "sign-release", str(manifest), "--program", "ide", "--version", version, *[a for k in "abc" for a in ("--public", keys[k].split(".")[1])], f"{system}={asset}"], input=keys[key], text=True, check=True)
    at = f"/isycat/dittoCODE/releases/download/release-{version}"
    pages[f"{at}/update.json"] = manifest.read_bytes(); pages[f"{at}/{asset.name}"] = asset.read_bytes()
def release(**by):
    """What GitHub has: 1.4.0 signed with [by] key, and over it 1.5.0 with the unknown one, which a copy must pass over."""
    asked.clear(); signed(NEW, by["key"]); signed("1.5.0", "c")
    pages["/repos/isycat/dittoCODE/releases"] = json.dumps([{"tag_name": f"release-{v}", "assets": [{"name": "update.json"}]} for v in ("1.5.0", NEW)] + [{"tag_name": "release-0.19.0", "assets": []}]).encode()
def passed_over():
    print("  1.5.0 looked at:", any("1.5.0" in a for a in asked), "- downloaded:", any("1.5.0" in a and asset.name in a for a in asked), flush=True)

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
        return [int(l.split()[0]) for l in out.splitlines() if str(self.dir) in l and "updates_trial" not in l]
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
        shot("failed"); print("FAILED", why); print("asked:", asked[-12:]); self.tell(); self.stop(); sys.exit(1)

if "next" in steps:
    print("next: chosen for the next launch, unseen", flush=True)
    release(key="a")
    p = Place("next")
    kept = p.home / ".dittocode/ide/preferences"; kept.mkdir(parents=True); (kept / "update.next").write_text(NEW)
    p.start(p.kt); p.until("the new version is in place", lambda: p.version() == NEW and p.trying()); p.stop()
    p.start(p.kt); p.until("the new version runs and lets go of the one before", lambda: not p.trying()); shot("next-new"); time.sleep(2); p.stop(); passed_over(); p.tell()
if "plugins" in steps:
    def patched(n, inside, a, b):
        to = work / f"{n}.jar"
        with zipfile.ZipFile(given / "smoke-plugin.jar") as z, zipfile.ZipFile(to, "w") as o:
            hit = 0
            for i in z.namelist():
                d = z.read(i)
                if inside(i) and a in d: d = d.replace(a, b); hit += 1
                o.writestr(i, d)
            assert hit, n
        return to
    cases = {
        "install": patched("install", lambda i: i.endswith("SmokePlugin.class"), b"\x00\x05files", b"\x00\x05filez"),
        "open": patched("open", lambda i: "SmokeFiles" in i, b"smoke/SmokeDocument", b"smoke/SmokeDocumenz"),
        "content": patched("content", lambda i: i.endswith("SmokeDocument.class"), b"\x00\x06Canvas", b"\x00\x06Canvaz"),
    }
    for n, jar in cases.items():
        print(f"plugins: {n}", flush=True)
        p = Place("plugin-" + n, new)
        d = p.home / ".dittocode/plugins/smoke"; d.mkdir(parents=True); shutil.copy(jar, d / "smoke.jar")
        (d / "package.json").write_text('{"name":"smoke","displayName":"Smoke plants","dittocode":{"editorExtensions":["smoke"],"editorJars":["smoke.jar"]}}')
        f = p.project / "Plugin.smoke"; f.write_text("")
        q = p.start(f); time.sleep(22); shot("plugin-" + n)
        if not p.running(): p.fail("the program ended")
        p.stop(); p.tell()
if "now" in steps:
    print("now: signed with the next key; asked, answered with Enter, pressed once more as it downloads", flush=True)
    release(key="b")
    p = Place("now"); p.start(p.kt); time.sleep(25); shot("now-asked"); enter(); time.sleep(0.2 if not mac else 0); enter(); time.sleep(1); shot("now-working")
    first = p.started[0].pid
    p.until("the new version is in place", lambda: p.version() == NEW)
    p.until("the old one has ended", lambda: p.started[0].poll() is not None, 60)
    p.until("the new one runs", lambda: p.running(), 60)
    p.until("and stays", lambda: not p.trying(), 90); shot("now-new"); p.stop(); passed_over(); p.tell()
print("OK"); server.shutdown(); shutil.rmtree(work, ignore_errors=True)
