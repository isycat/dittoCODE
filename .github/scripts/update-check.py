#!/usr/bin/env python3
"""Updates a dittoCODE that is out to the newest release, off GitHub as a person's does, and fails unless the new one runs.

    update-check.py <program> <new version> <directory for pictures>

<program> is ditto-ide.exe, ditto-ide or ditto-ide.app of an earlier release. It is updated twice, each time from a copy
with a home of its own: by the choice "For next launch" made before, and by "Now", answered with Enter in its window.
"""
import hashlib, json, os, pathlib, shutil, signal, subprocess, sys, tempfile, time, urllib.request

old, new, pictures = pathlib.Path(sys.argv[1]).resolve(), sys.argv[2], pathlib.Path(sys.argv[3]).resolve()
windows, mac = sys.platform == "win32", sys.platform == "darwin"
work = pathlib.Path(tempfile.mkdtemp(prefix="ide-update-")).resolve()
pictures.mkdir(parents=True, exist_ok=True)


def github_answers():
    """Runners share addresses, and GitHub answers an address 60 questions an hour that are asked without an account, as the
    program asks. Until some are left the updater could only say that it was refused."""
    while True:
        with urllib.request.urlopen("https://api.github.com/rate_limit") as answer:
            left = json.load(answer)["resources"]["core"]
        if left["remaining"] >= 5: return
        wait = max(5, left["reset"] - time.time() + 5)
        print(f"GitHub answers this address again in {wait:.0f} s", flush=True)
        time.sleep(wait)


def print_of(program):
    """The program's SHA-256: a Mac's bundle by the program in it."""
    file = program / "Contents/MacOS/ditto-ide" if mac else program
    return hashlib.sha256(file.read_bytes()).hexdigest() if file.exists() else None


def released():
    """The new version's program as anyone downloads it, and its print."""
    name = "ditto-ide-mac.zip" if mac else old.name
    fetched = work / "released"
    fetched.mkdir()
    urllib.request.urlretrieve(f"https://github.com/isycat/dittoCODE/releases/download/release-{new}/{name}", fetched / name)
    print(name, hashlib.sha256((fetched / name).read_bytes()).hexdigest(), flush=True)
    if mac: subprocess.run(["ditto", "-x", "-k", str(fetched / name), str(fetched)], check=True)
    return print_of(fetched / old.name)


def picture(name):
    file = pictures / f"{name}.png"
    if windows:
        subprocess.run(["powershell", "-NoProfile", "-Command", "Add-Type -A System.Windows.Forms,System.Drawing;"
            "$b=[Windows.Forms.Screen]::PrimaryScreen.Bounds;$i=New-Object Drawing.Bitmap $b.Width,$b.Height;"
            f"[Drawing.Graphics]::FromImage($i).CopyFromScreen(0,0,0,0,$i.Size);$i.Save('{file}')"])
    elif mac: subprocess.run(["screencapture", "-x", str(file)])
    else: subprocess.run(["import", "-window", "root", str(file)])


def enter():
    if windows: subprocess.run(["powershell", "-NoProfile", "-Command", "(New-Object -Com WScript.Shell).SendKeys('{ENTER}')"], check=True)
    elif mac: subprocess.run(["osascript", "-e", 'tell application "System Events" to key code 36'], check=True)
    else: subprocess.run(["xdotool", "key", "Return"], check=True)


class Copy:
    """The old program in a directory of its own, whose name has a space, with a home and a file to open."""

    def __init__(self, name):
        self.name = name
        self.directory, self.home = work / name / "my apps", work / name / "home"
        self.directory.mkdir(parents=True)
        self.home.mkdir()
        self.program = self.directory / old.name
        if mac: subprocess.run(["ditto", str(old), str(self.program)], check=True)
        else: shutil.copy2(old, self.program)
        self.file = work / name / "note.md"
        self.file.write_text("# A note\n")
        self.said = work / name / "said.log"

    def start(self):
        github_answers()
        program = self.program / "Contents/MacOS/ditto-ide" if mac else self.program
        environment = {**os.environ, "HOME": str(self.home), "USERPROFILE": str(self.home)}
        with open(self.said, "ab") as said:
            return subprocess.Popen([str(program), str(self.file)], env=environment, cwd=self.directory, stdout=said, stderr=said)

    def is_new(self): return print_of(self.program) == new_print

    def trying(self):
        """Whether the new version has yet to show that it starts: until then the one before is kept."""
        note = self.directory / ".ditto-ide.update"
        return note.exists() and "trying" in note.read_text()

    def running(self):
        if windows:
            asked = f"Get-CimInstance Win32_Process | ? {{ $_.ExecutablePath -like '{self.directory}*' }} | % {{ $_.ProcessId }}"
            found = subprocess.run(["powershell", "-NoProfile", "-Command", asked], capture_output=True, text=True).stdout
            return [int(line) for line in found.split()]
        found = subprocess.run(["ps", "-eo", "pid,args"], capture_output=True, text=True).stdout
        return [int(line.split()[0]) for line in found.splitlines() if str(self.directory) in line]

    def stop(self):
        for how in (signal.SIGTERM, signal.SIGTERM if windows else signal.SIGKILL):
            for process in self.running():
                try: os.kill(process, how)
                except OSError: pass
            time.sleep(3)

    def until(self, what, done, seconds=240):
        since = time.time()
        while not done():
            if time.time() - since > seconds:
                picture(f"{self.name}-failed")
                print(f"::error::{self.name}: {what}: not after {seconds} s")
                self.tell()
                self.stop()
                sys.exit(1)
            time.sleep(0.5)
        print(f"{self.name}: {what}: {time.time() - since:.0f} s", flush=True)

    def tell(self):
        print("beside the program:", sorted(file.name for file in self.directory.iterdir()))
        for log in [*self.home.rglob("*.log"), self.said]: print(f"--- {log.name}\n{log.read_text(errors='replace')[-4000:]}", flush=True)


new_print = released()
if print_of(old) == new_print: sys.exit("the program to update is the new one already")

later = Copy("next-launch")
preferences = later.home / ".dittocode/ide/preferences"
preferences.mkdir(parents=True)
(preferences / "update.next").write_text(new)
later.start()
later.until("the new version is in place", lambda: later.is_new() and later.trying())
later.stop()
later.start()
later.until("the new version has started", lambda: not later.trying())
picture("next-launch")
later.tell()
later.stop()

now = Copy("now")
before = now.start()
time.sleep(30)
picture("now-asked")
enter()
now.until("the new version is in place", now.is_new)
now.until("the old one has ended", lambda: before.poll() is not None)
now.until("the new one has started", lambda: not now.trying() and now.running())
picture("now")
now.tell()
now.stop()
shutil.rmtree(work, ignore_errors=True)
print(f"updated to {new}, both ways")
