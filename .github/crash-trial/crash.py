"""Types into a new file, lets the interface fail on purpose and starts the program again: is the text offered? crash.py <program>"""
import os, subprocess, sys, time

program, home, steps = sys.argv[1], os.path.expanduser("~"), os.path.join(os.path.dirname(__file__), "steps-linux.txt")
where, fail = f"{home}/crash trial/plants", f"{home}/fail on purpose"
os.makedirs(where, exist_ok=True)
open(f"{where}/Notes.txt", "w").write("Text.\n")


def xdo(*args):
    return subprocess.run(["xdotool", *args], capture_output=True, text=True).stdout.strip()


def running():
    found = []
    for pid in filter(str.isdigit, os.listdir("/proc")):
        try:
            if "ditto" in os.readlink(f"/proc/{pid}/exe") and open(f"/proc/{pid}/stat").read().rsplit(")", 1)[1].split()[0] != "Z":
                found.append(int(pid))
        except OSError:
            pass
    return found


def picture(name):
    subprocess.run(["import", "-window", "root", f"/tmp/{name}.png"])


def kept():
    for at, _, files in os.walk(f"{home}/.dittocode"):
        for name in files:
            path = os.path.join(at, name)
            if "recovery" in path or "crash" in path:
                data = open(path, "rb").read()
                print(f"RESULT kept: {path} {len(data)}, holds the text: {b'typed and never saved' in data}", flush=True)


def begin(what):
    process = subprocess.Popen([program, f"{where}/Notes.txt"], stdout=open(f"/tmp/{what}.log", "w"), stderr=subprocess.STDOUT)
    window = ""
    for _ in range(60):
        time.sleep(1)
        window = xdo("search", "--onlyvisible", "--name", "dittoCODE").split("\n")[0]
        if window:
            break
    print(f"RESULT {what} start: window {window or 'never came'}", flush=True)
    time.sleep(8)
    if window:
        xdo("windowfocus", "--sync", window)
    return process


first = begin("first")
xdo("key", "ctrl+n"); time.sleep(2); xdo("type", "--delay", "20", "typed and never saved"); time.sleep(1); picture("typed")
time.sleep(75); kept()
open(fail, "w").write("x"); since = time.time()
while time.time() - since < 110 and running():
    first.poll(); time.sleep(0.05)
print(f"RESULT after the error: {len(running())} processes left after {time.time() - since:.1f} s, exit code {first.poll()}", flush=True)
picture("failed"); kept()
print("\n".join("LOG " + line for line in open("/tmp/first.log").read()[-2500:].splitlines()))
for pid in running():
    os.kill(pid, 9)
os.remove(fail)
begin("second"); picture("again")
for line in open(steps):
    word = line.split()
    if word and word[0] == "click":
        xdo("mousemove", word[1], word[2], "click", "1"); time.sleep(2)
picture("offered"); kept()
