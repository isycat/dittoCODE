"""Types and scrolls in the native Linux program for some minutes and tells what memory its processes hold: memory.py <program> <minutes>.

What is typed is taken back, so that the text stays as long as it was and only what each drawing leaves behind can grow."""
import os, subprocess, sys, time

program, minutes = sys.argv[1], float(sys.argv[2])
where = os.path.expanduser("~/memory trial")
os.makedirs(where, exist_ok=True)
with open(f"{where}/data.json", "w") as f:
    f.write("[\n" + ",\n".join(f'  {{ "id": {n}, "name": "item {n}", "note": "the words of row {n}, long enough to be laid out {n * 7919 % 100003} and {n * 104729 % 1000003} times, no two the same", "on": true }}' for n in range(30000)) + "\n]\n")


def xdo(*args):
    return subprocess.run(["xdotool", *args], capture_output=True, text=True).stdout.strip()


def held():
    """Each process of the program: its name and the memory it alone holds, in MB."""
    found = []
    for pid in filter(str.isdigit, os.listdir("/proc")):
        try:
            if "ditto" not in os.readlink(f"/proc/{pid}/exe"):
                continue
            status = dict(l.split(":", 1) for l in open(f"/proc/{pid}/status").read().splitlines() if ":" in l)
            found.append((int(pid), int(status.get("RssAnon", "0 kB").split()[0]) // 1024))
        except OSError:
            pass
    return found


subprocess.Popen([program, f"{where}/data.json"], stdout=open("/tmp/program.log", "w"), stderr=subprocess.STDOUT)
window = ""
for _ in range(60):
    time.sleep(1)
    window = xdo("search", "--onlyvisible", "--name", "dittoCODE").split("\n")[0]
    if window:
        break
print("RESULT window", window or "never came", flush=True)
if not window:
    print(open("/tmp/program.log").read()[-3000:])
    sys.exit(1)
time.sleep(10)
size = dict(l.split("=") for l in xdo("getwindowgeometry", "--shell", window).splitlines())
xdo("windowfocus", "--sync", window)
xdo("mousemove", str(int(size["X"]) + int(size["WIDTH"]) * 2 // 3), str(int(size["Y"]) + int(size["HEIGHT"]) // 2), "click", "1")
subprocess.run(["import", "-window", "root", "/tmp/first.png"])
begin = time.time()
told = -30.0
rounds = 0
pages = 0
while time.time() - begin < minutes * 60:
    if time.time() - begin - told >= 30:
        told = time.time() - begin
        print(f"RESULT {told:5.0f} s, {rounds} rounds: " + ", ".join(f"{pid} {mb} MB" for pid, mb in held()), flush=True)
    text = "quick brown fox jumps over it"
    xdo("type", "--delay", "8", text)
    if rounds == 1:
        subprocess.run(["import", "-window", "root", "/tmp/typed.png"])
    xdo("key", "--delay", "8", "--repeat", str(len(text)), "BackSpace")
    # On through the whole file, each page's lines new ones; back to its start after its end.
    xdo("key", "--delay", "16", "--repeat", "120", "Next")
    pages += 120
    if pages >= 660:
        pages = 0
        xdo("key", "ctrl+Home")
    rounds += 1
print(f"RESULT end, {rounds} rounds: " + ", ".join(f"{pid} {mb} MB" for pid, mb in held()), flush=True)
subprocess.run(["import", "-window", "root", "/tmp/last.png"])
