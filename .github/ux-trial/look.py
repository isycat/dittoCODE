"""Uses the finished program as steps.txt says, by real keys and presses, and prints pictures of it: look.py <program> <project>.

A picture is printed as base64 between "PICTURE name begin" and "end", each line of it after "PIC ". Places are the window's."""
import base64, io, os, subprocess, sys, time

program, project = sys.argv[1], sys.argv[2]
here = os.path.dirname(os.path.abspath(__file__))
WIDTH, HEIGHT, OPENS = 1000, 700, 45
left = top = 0
frame = 20 if sys.platform == "linux" else 0  # openbox puts its own bar over the window

if sys.platform == "win32":
    import ctypes
    from PIL import ImageGrab
    user = ctypes.windll.user32
    user.SetProcessDPIAware()
    KEYS = {"ctrl": 0x11, "mod": 0x11, "shift": 0x10, "alt": 0x12, "escape": 0x1B, "enter": 0x0D, "space": 0x20, "up": 0x26, "comma": 0xBC, "f12": 0x7B}

    def code(name): return KEYS.get(name) or ord(name.upper())
    def press(name, down): user.keybd_event(code(name), user.MapVirtualKeyW(code(name), 0), (0 if down else 2) | (1 if name == "up" else 0), 0)
    def move(x, y): user.SetCursorPos(int(x), int(y)); user.mouse_event(1, 0, 0, 0, 0)
    def button(right, down): user.mouse_event({(0, 1): 2, (0, 0): 4, (1, 1): 8, (1, 0): 16}[(int(right), int(down))], 0, 0, 0, 0)
    def picture(): return ImageGrab.grab()

    def window():
        found = []
        each = ctypes.WINFUNCTYPE(ctypes.c_bool, ctypes.c_void_p, ctypes.c_void_p)
        def one(w, _):
            name = ctypes.create_unicode_buffer(200)
            user.GetClassNameW(ctypes.c_void_p(w), name, 200)
            if name.value == "ComposeNativeWindow" and user.IsWindowVisible(ctypes.c_void_p(w)): found.append(w)
            return True
        user.EnumWindows(each(one), None)
        return ctypes.c_void_p(found[0])

    def size(w, h):
        user.MoveWindow(window(), left, top, w, h, True)
        user.SetForegroundWindow(window())
elif sys.platform == "darwin":
    import Quartz
    from PIL import Image
    top = 30
    KEYS = {"ctrl": 59, "mod": 55, "shift": 56, "alt": 58, "escape": 53, "enter": 36, "space": 49, "up": 126, "comma": 43, "f12": 111,
            **dict(zip("asdfhgzxcv", range(10))), "b": 11, "q": 12, "w": 13, "e": 14, "r": 15, "y": 16, "t": 17, "o": 31, "u": 32, "i": 34, "p": 35, "l": 37, "j": 38, "k": 40, "n": 45, "m": 46}
    FLAGS = {"ctrl": Quartz.kCGEventFlagMaskControl, "mod": Quartz.kCGEventFlagMaskCommand, "shift": Quartz.kCGEventFlagMaskShift, "alt": Quartz.kCGEventFlagMaskAlternate}
    held, at = set(), [0, 0]

    def press(name, down):
        if name in FLAGS: (held.add if down else held.discard)(name)
        event = Quartz.CGEventCreateKeyboardEvent(None, KEYS[name], down)
        Quartz.CGEventSetFlags(event, sum(FLAGS[h] for h in held))
        Quartz.CGEventPost(Quartz.kCGHIDEventTap, event)

    def mouse(kind, which=0): Quartz.CGEventPost(Quartz.kCGHIDEventTap, Quartz.CGEventCreateMouseEvent(None, kind, tuple(at), which))
    def move(x, y): at[:] = [x, y]; mouse(Quartz.kCGEventMouseMoved)
    def button(right, down): mouse({(0, 1): 1, (0, 0): 2, (1, 1): 3, (1, 0): 4}[(int(right), int(down))], int(right))

    def picture():
        subprocess.run(["screencapture", "-x", "/tmp/shot.png"])
        return Image.open("/tmp/shot.png")

    def size(w, h):
        script = 'tell application "System Events" to tell (first process whose name contains "ditto")\nset frontmost to true\nset position of window 1 to {%d, %d}\nset size of window 1 to {%d, %d}\nend tell' % (left, top, w, h)
        print(subprocess.run(["osascript", "-e", script], capture_output=True, text=True))
else:
    from PIL import Image
    NAMES = {"mod": "ctrl", "escape": "Escape", "enter": "Return", "up": "Up", "f12": "F12", "alt": "Alt_L"}

    def x(*args): return subprocess.run(["xdotool", *map(str, args)], capture_output=True, text=True).stdout.split()
    def press(name, down): x("keydown" if down else "keyup", NAMES.get(name, name))
    def move(a, b): x("mousemove", a, b)
    def button(right, down): x("mousedown" if down else "mouseup", 3 if right else 1)

    def picture():
        subprocess.run(["import", "-window", "root", "/tmp/shot.png"])
        return Image.open("/tmp/shot.png")

    def size(w, h):
        for one in x("search", "--onlyvisible", "--name", "dittoCODE"):
            x("windowsize", one, w, h, "windowmove", one, left, top, "windowactivate", one)


def shot(name):
    kept = io.BytesIO()
    picture().convert("RGB").save(kept, "JPEG", quality=88)
    text = base64.b64encode(kept.getvalue()).decode()
    print(f"PICTURE {name} begin", *("PIC " + text[i:i + 4000] for i in range(0, len(text), 4000)), f"PICTURE {name} end", sep="\n", flush=True)


def key(chord):
    names = chord.split("+")
    for name in names: press(name, True); time.sleep(.04)
    for name in reversed(names): press(name, False); time.sleep(.04)


running = subprocess.Popen([program, project])
time.sleep(OPENS)
size(WIDTH, HEIGHT)
time.sleep(2)
for line in open(os.path.join(here, "steps.txt")).read().splitlines():
    what, *rest = line.split()
    if what == "wait": time.sleep(float(rest[0]))
    elif what == "shot": shot(rest[0])
    elif what == "key": key(rest[0])
    elif what == "type":
        for letter in rest[0]: key(letter); time.sleep(.08)
    elif what == "size": size(int(rest[0]), int(rest[1]))
    else:
        x0, y0 = left + int(rest[0]), top + frame + int(rest[1])
        move(x0 - 2, y0); time.sleep(.05); move(x0, y0); time.sleep(.1)
        button(what == "right", True); time.sleep(.06); button(what == "right", False)
    time.sleep(.5)
print("RESULT still runs:", running.poll() is None, flush=True)
running.kill()
