using System; using System.Collections.Generic; using System.Diagnostics; using System.Drawing; using System.Drawing.Imaging; using System.Runtime.InteropServices; using System.Threading;
public static class Win {
  public delegate bool EnumProc(IntPtr h, IntPtr l);
  [StructLayout(LayoutKind.Sequential)] public struct RECT { public int L, T, R, B; }
  [StructLayout(LayoutKind.Sequential)] struct PBI { public IntPtr Status, Peb, Affinity, Priority, Id, Parent; }
  [DllImport("ntdll.dll")] static extern int NtQueryInformationProcess(IntPtr p, int kind, ref PBI i, int size, out int got);
  [DllImport("ntdll.dll")] static extern int NtGetNextThread(IntPtr process, IntPtr thread, uint access, uint attributes, uint flags, out IntPtr next);
  [DllImport("kernel32.dll")] static extern int SuspendThread(IntPtr t);
  [DllImport("kernel32.dll")] static extern bool CloseHandle(IntPtr h);
  [DllImport("kernel32.dll")] static extern uint GetThreadId(IntPtr t);
  [DllImport("kernel32.dll")] static extern uint GetCurrentThreadId();
  [DllImport("user32.dll")] static extern bool EnumWindows(EnumProc f, IntPtr l);
  [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
  [DllImport("user32.dll")] static extern bool IsWindowVisible(IntPtr h);
  [DllImport("user32.dll")] static extern bool GetWindowRect(IntPtr h, out RECT r);
  [DllImport("user32.dll")] public static extern uint GetDpiForWindow(IntPtr h);
  [DllImport("user32.dll")] static extern bool PrintWindow(IntPtr h, IntPtr dc, uint flags);
  [DllImport("user32.dll")] static extern bool PostMessage(IntPtr h, uint m, IntPtr w, IntPtr l);
  [DllImport("user32.dll")] static extern IntPtr SendMessageTimeout(IntPtr h, uint m, IntPtr w, IntPtr l, uint flags, uint ms, out IntPtr result);
  [DllImport("user32.dll")] public static extern bool SetProcessDpiAwarenessContext(IntPtr c);
  [DllImport("user32.dll")] static extern bool AttachThreadInput(uint a, uint b, bool on);
  [DllImport("user32.dll")] static extern bool SetKeyboardState(byte[] s);
  [DllImport("user32.dll")] static extern uint MapVirtualKey(uint c, uint t);
  [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetClassName(IntPtr h, System.Text.StringBuilder s, int max);
  public static IntPtr H; public static Stopwatch Clock;
  public static Process Child(int p, int within) {
    var w = Stopwatch.StartNew();
    while (w.ElapsedMilliseconds < within) { foreach (var q in Process.GetProcessesByName("ditto-ide")) { try { var i = new PBI(); int n; if (q.Id != p && NtQueryInformationProcess(q.Handle, 0, ref i, Marshal.SizeOf(i), out n) == 0 && (int)i.Parent == p) return q; } catch (Exception) { } } Thread.Sleep(1); }
    return null;
  }
  [DllImport("kernel32.dll")] static extern int GetThreadDescription(IntPtr thread, out IntPtr text);
  [DllImport("kernel32.dll")] static extern IntPtr LocalFree(IntPtr p);
  [DllImport("kernel32.dll")] static extern int ResumeThread(IntPtr t);
  static string NameOf(IntPtr thread) { IntPtr t; if (GetThreadDescription(thread, out t) < 0 || t == IntPtr.Zero) return ""; string s = Marshal.PtrToStringUni(t); LocalFree(t); return s; }
  // Every thread's name; the suspended ones marked with [paused].
  public static string Threads(Process p) { var all = new List<string>(); IntPtr last = IntPtr.Zero, next;
    while (NtGetNextThread(p.Handle, last, 0x1FFFFF, 0, 0, out next) == 0) { if (last != IntPtr.Zero) CloseHandle(last); last = next; int n = SuspendThread(next); ResumeThread(next); string s = NameOf(next); if (n > 0) all.Insert(0, "[paused]" + s); else if (s != "") all.Add(s); }
    if (last != IntPtr.Zero) CloseHandle(last); return string.Join(" | ", all); }
  [DllImport("ntdll.dll")] static extern int NtQueryInformationThread(IntPtr t, int kind, ref IntPtr info, int size, IntPtr got);
  static string Start(Process p, IntPtr t) { IntPtr a = IntPtr.Zero; NtQueryInformationThread(t, 9, ref a, IntPtr.Size, IntPtr.Zero); try { p.Refresh(); foreach (ProcessModule m in p.Modules) { long b = (long)m.BaseAddress; if ((long)a >= b && (long)a < b + m.ModuleMemorySize) return m.ModuleName + "+" + ((long)a - b).ToString("x"); } } catch (Exception) { } return ((long)a).ToString("x"); }
  // The threads in the order they start for [ms], each with where it starts and whether the window was made.
  public static string Order(Process p, int ms) { var w = Stopwatch.StartNew(); var all = new List<string>(); var seen = new HashSet<uint>();
    while (w.ElapsedMilliseconds < ms && !p.HasExited) { bool made = Made(p, "ComposeNativeWindow"); IntPtr last = IntPtr.Zero, next;
      while (NtGetNextThread(p.Handle, last, 0x1FFFFF, 0, 0, out next) == 0) { if (last != IntPtr.Zero) CloseHandle(last); last = next; if (seen.Add(GetThreadId(next))) { IntPtr a = IntPtr.Zero; NtQueryInformationThread(next, 9, ref a, IntPtr.Size, IntPtr.Zero); all.Add(w.ElapsedMilliseconds + (made ? "W " : " ") + ((long)a).ToString("x") + " " + GetThreadId(next)); } }
      if (last != IntPtr.Zero) CloseHandle(last); }
    var names = new Dictionary<string, string>(); { IntPtr last = IntPtr.Zero, next; while (NtGetNextThread(p.Handle, last, 0x1FFFFF, 0, 0, out next) == 0) { if (last != IntPtr.Zero) CloseHandle(last); last = next; names[GetThreadId(next).ToString()] = Start(p, next) + " " + NameOf(next); } }
    for (int i = 0; i < all.Count; i++) { var id = all[i].Substring(all[i].LastIndexOf(' ') + 1); string n; all[i] += " " + (names.TryGetValue(id, out n) ? n : "(ended)"); }
    return string.Join("\n", all); }
  // Private MB of [root] and every process under it.
  public static string Memory(int root) { var parent = new Dictionary<int, int>(); foreach (var q in Process.GetProcesses()) { try { var i = new PBI(); int n; if (NtQueryInformationProcess(q.Handle, 0, ref i, Marshal.SizeOf(i), out n) == 0) parent[q.Id] = (int)i.Parent; } catch (Exception) { } }
    var mine = new List<int> { root }; for (int i = 0; i < mine.Count; i++) foreach (var e in parent) if (e.Value == mine[i] && !mine.Contains(e.Key)) mine.Add(e.Key);
    long all = 0; var said = new List<string>(); foreach (var id in mine) { try { var q = Process.GetProcessById(id); long m = q.PrivateMemorySize64 >> 20; all += m; said.Add(q.ProcessName + " " + m); } catch (Exception) { } } return "private MB " + all + " (" + string.Join(", ", said) + ")"; }
  [DllImport("user32.dll")] static extern bool SetWindowPos(IntPtr h, IntPtr a, int x, int y, int w, int t, uint f);
  public static string Size(int w, int t) { SetWindowPos(H, IntPtr.Zero, 0, 0, w, t, 0x16); Thread.Sleep(1500); RECT r; GetWindowRect(H, out r); return "window " + (r.R - r.L) + "x" + (r.B - r.T) + " answers " + Answers(); }
  // Resizes the window [n] times and takes pictures between; a picture is blank where nearly the whole middle has one colour.
  public static string Resize(int n, string stem) { RECT r; GetWindowRect(H, out r); int w0 = r.R - r.L, h0 = r.B - r.T, all = 0, blank = 0, least = int.MaxValue; double most = 0; var said = new List<string>();
    for (int i = 1; i <= n; i++) { int k = i <= n / 2 ? i : n - i; SetWindowPos(H, IntPtr.Zero, 0, 0, w0 - k * 14, h0 - k * 9, 0x16);
      for (int j = 0; j < 4; j++) { using (var b = Frame()) { all++; var c = new Dictionary<int, int>(); int t = 0, top = 0; var p = Pixels(b); for (int y = b.Height * 25 / 100; y < b.Height * 65 / 100; y += 3) for (int x = b.Width * 40 / 100; x < b.Width * 62 / 100; x += 3) { int v = p[y * b.Width + x] & 0xFFFFFF, q; c.TryGetValue(v, out q); c[v] = ++q; t++; if (q > top) top = q; }
          double share = 100.0 * top / t; if (c.Count < least) { least = c.Count; b.Save(stem + "-worst.png"); } if (share > most) most = share; if (share > 90) { blank++; if (blank < 6) b.Save(stem + "-blank" + i + "-" + j + ".png"); } } Thread.Sleep(25); } }
    return "resized " + n + " times, pictures " + all + ", blank middle " + blank + ", least colours " + least + ", most of one colour " + most.ToString("0") + "%, answers " + Answers(); }
  static bool Made(Process p, string kind) {
    bool found = false;
    EnumWindows((h, l) => { uint q; GetWindowThreadProcessId(h, out q); if (q != p.Id) return true; var s = new System.Text.StringBuilder(99); GetClassName(h, s, 99); found = s.ToString() == kind; return !found; }, IntPtr.Zero);
    return found;
  }
  static IntPtr held = IntPtr.Zero;
  [DllImport("kernel32.dll", CharSet = CharSet.Unicode)] static extern IntPtr LoadLibrary(string name);
  // Pauses OpenGL's setup thread as it starts: the second C runtime thread after the one started in the program's own library. Every frame is GDI's then.
  public static long Pause(Process p, string kind, int within) {
    var w = Stopwatch.StartNew(); var seen = new HashSet<uint>(); long crt = (long)LoadLibrary("msvcrt.dll"), nt = (long)LoadLibrary("ntdll.dll"), exe = 0; int after = -1; held = IntPtr.Zero;
    while (w.ElapsedMilliseconds < within && !p.HasExited) {
      IntPtr last = IntPtr.Zero, next;
      while (NtGetNextThread(p.Handle, last, 0x1FFFFF, 0, 0, out next) == 0) { if (last != IntPtr.Zero && last != held) CloseHandle(last); last = next;
        if (!seen.Add(GetThreadId(next))) continue;
        IntPtr at = IntPtr.Zero; NtQueryInformationThread(next, 9, ref at, IntPtr.Size, IntPtr.Zero); long a = (long)at;
        bool c = a >= crt && a < crt + 0x120000, n = a >= nt && a < nt + 0x300000;
        if (exe == 0) { exe = a; continue; }
        if (!c && !n && after < 0) after = 0; else if (c && after >= 0 && ++after == 2) { SuspendThread(next); held = next; return w.ElapsedMilliseconds; } }
      if (last != IntPtr.Zero) CloseHandle(last);
    }
    return -1;
  }
  public static void Resume() { if (held != IntPtr.Zero) { ResumeThread(held); CloseHandle(held); held = IntPtr.Zero; } }
  public static IntPtr Of(Process p) {
    IntPtr best = IntPtr.Zero; long area = 0;
    EnumWindows((h, l) => { uint q; GetWindowThreadProcessId(h, out q); RECT r; if (q == p.Id && IsWindowVisible(h) && GetWindowRect(h, out r)) { long a = (long)(r.R - r.L) * (r.B - r.T); if (a > area) { area = a; best = h; } } return true; }, IntPtr.Zero);
    return best;
  }
  public static bool Answers() { IntPtr r; return SendMessageTimeout(H, 0, IntPtr.Zero, IntPtr.Zero, 2, 5000, out r) != IntPtr.Zero; }
  public static Bitmap Frame() {
    RECT r; GetWindowRect(H, out r); var b = new Bitmap(r.R - r.L, r.B - r.T, PixelFormat.Format32bppRgb);
    using (var g = Graphics.FromImage(b)) { var dc = g.GetHdc(); PrintWindow(H, dc, 3); g.ReleaseHdc(dc); } return b;
  }
  static int[] Pixels(Bitmap b) { var d = b.LockBits(new Rectangle(0, 0, b.Width, b.Height), ImageLockMode.ReadOnly, PixelFormat.Format32bppRgb); var a = new int[b.Width * b.Height]; Marshal.Copy(d.Scan0, a, 0, a.Length); b.UnlockBits(d); return a; }
  // Saves each frame that differs from the last saved one by more than [least] pixels, named by its time since the start.
  public static string Watch(string stem, int seconds, int least, int every, bool until) { long stop = long.MaxValue;
    int[] was = null; var said = new List<string>(); var w = Stopwatch.StartNew();
    while (w.ElapsedMilliseconds < seconds * 1000L && w.ElapsedMilliseconds < stop) {
      long at = Clock.ElapsedMilliseconds;
      using (var b = Frame()) { var now = Pixels(b); int n = 0; if (was == null || was.Length != now.Length) n = int.MaxValue; else for (int i = 0; i < now.Length; i++) if (now[i] != was[i]) n++;
        if (n > least) { b.Save(stem + "-" + at.ToString("000000") + ".png"); said.Add(at + (n == int.MaxValue ? "" : "(" + n + ")")); was = now; if (until && n != int.MaxValue && n > 150000 && at > 12000 && stop == long.MaxValue) stop = w.ElapsedMilliseconds + 3000; } }
      Thread.Sleep(every);
    }
    return string.Join(" ", said);
  }
  static IntPtr At(int x, int y) { return (IntPtr)((y << 16) | (x & 0xFFFF)); }
  public static void Click(int x, int y, int mods) {
    int m = ((mods & 1) != 0 ? 8 : 0) | ((mods & 2) != 0 ? 4 : 0);
    PostMessage(H, 0x200, (IntPtr)m, At(x, y)); Thread.Sleep(50); PostMessage(H, 0x201, (IntPtr)(1 | m), At(x, y)); Thread.Sleep(50); PostMessage(H, 0x202, (IntPtr)m, At(x, y));
  }
  public static void Press(int x, int y, int ms) { Over(x, y); Thread.Sleep(250); PostMessage(H, 0x201, (IntPtr)1, At(x, y)); Thread.Sleep(ms); PostMessage(H, 0x202, IntPtr.Zero, At(x, y)); }
  public static void RightClick(int x, int y) { PostMessage(H, 0x200, IntPtr.Zero, At(x, y)); Thread.Sleep(50); PostMessage(H, 0x204, (IntPtr)2, At(x, y)); Thread.Sleep(50); PostMessage(H, 0x205, IntPtr.Zero, At(x, y)); }
  // The pointer stays over the place: an X button's press (hover checks).
  public static void Over(int x, int y) { PostMessage(H, 0x20B, (IntPtr)0x20040, At(x, y)); Thread.Sleep(40); PostMessage(H, 0x20C, (IntPtr)0x20000, At(x, y)); }
  public static void Wheel(int x, int y, int notches) { RECT r; GetWindowRect(H, out r); PostMessage(H, 0x20A, (IntPtr)((long)(notches * 120) << 16), At(x + r.L, y + r.T)); }
  // mods: 1 Ctrl, 2 Shift, 4 Alt. The key state is the window's own thread's on the private desktop; no input is sent.
  public static void Key(int vk, int mods) {
    uint pid, target = GetWindowThreadProcessId(H, out pid), me = GetCurrentThreadId();
    bool attached = AttachThreadInput(me, target, true);
    if (!attached) throw new Exception("not attached: " + Marshal.GetLastWin32Error());
    try {
      var s = new byte[256]; if ((mods & 1) != 0) s[0x11] = s[0xA2] = 0x80; if ((mods & 2) != 0) s[0x10] = s[0xA0] = 0x80; if ((mods & 4) != 0) s[0x12] = s[0xA4] = 0x80;
      SetKeyboardState(s); uint scan = MapVirtualKey((uint)vk, 0); long ext = (vk >= 0x21 && vk <= 0x28) || vk == 0x2E ? 1L << 24 : 0;
      bool sys = (mods & 4) != 0 && (mods & 1) == 0; long l = 1 | ((long)scan << 16) | ext | (sys ? 1L << 29 : 0);
      PostMessage(H, sys ? 0x104u : 0x100u, (IntPtr)vk, (IntPtr)l); Answers(); Thread.Sleep(30);
      PostMessage(H, sys ? 0x105u : 0x101u, (IntPtr)vk, (IntPtr)(l | 0xC0000000L)); Answers();
      SetKeyboardState(new byte[256]);
    } finally { AttachThreadInput(me, target, false); }
  }
  public static void Type(string text) { foreach (char c in text) { PostMessage(H, 0x102, (IntPtr)c, (IntPtr)1); Thread.Sleep(25); } }
  public static void Back(int x, int y, int b) { PostMessage(H, 0x20B, (IntPtr)((b << 16) | (b == 1 ? 0x20 : 0x40)), At(x, y)); Thread.Sleep(40); PostMessage(H, 0x20C, (IntPtr)(b << 16), At(x, y)); }
  public static void Close() { PostMessage(H, 0x10, IntPtr.Zero, IntPtr.Zero); }
  public static IntPtr Main;
  [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetWindowText(IntPtr h, System.Text.StringBuilder s, int max);
  static string Say(IntPtr h) { RECT r; GetWindowRect(h, out r); var c = new System.Text.StringBuilder(99); GetClassName(h, c, 99); var t = new System.Text.StringBuilder(200); GetWindowText(h, t, 200); return c + " '" + t + "' " + r.L + "," + r.T + " " + (r.R - r.L) + "x" + (r.B - r.T); }
  // Every visible window of [p]; the biggest one that is not the main window becomes the one steps go to.
  public static string Dialog(Process p, int within) { if (Main == IntPtr.Zero) Main = H; var w = Stopwatch.StartNew(); IntPtr best = IntPtr.Zero;
    while (w.ElapsedMilliseconds < within && best == IntPtr.Zero) { long area = 5000; EnumWindows((h, l) => { uint q; GetWindowThreadProcessId(h, out q); RECT r; var k = new System.Text.StringBuilder(99); GetClassName(h, k, 99); if (h != Main && !k.ToString().StartsWith("UAC") && q == p.Id && IsWindowVisible(h) && GetWindowRect(h, out r)) { long a = (long)(r.R - r.L) * (r.B - r.T); if (a > area) { area = a; best = h; } } return true; }, IntPtr.Zero); Thread.Sleep(50); }
    if (best == IntPtr.Zero) return "no dialog within " + within + " ms; main " + Say(Main);
    long at = w.ElapsedMilliseconds; Thread.Sleep(1500); H = best; RECT m, d; GetWindowRect(Main, out m); GetWindowRect(best, out d);
    return "dialog after " + at + " ms: " + Say(best) + "; main " + Say(Main) + "; centre off by " + ((d.L + d.R) / 2 - (m.L + m.R) / 2) + "," + ((d.T + d.B) / 2 - (m.T + m.B) / 2); }
  public static void Drag(int x, int y, int x2, int y2) { Over(x, y); Thread.Sleep(150); PostMessage(H, 0x201, (IntPtr)1, At(x, y)); Thread.Sleep(80); for (int i = 1; i <= 12; i++) { PostMessage(H, 0x200, (IntPtr)1, At(x + (x2 - x) * i / 12, y + (y2 - y) * i / 12)); Thread.Sleep(30); } PostMessage(H, 0x202, IntPtr.Zero, At(x2, y2)); Thread.Sleep(300); }
  [DllImport("user32.dll")] static extern bool EnumChildWindows(IntPtr h, EnumProc f, IntPtr l);
  // The child window under the place, drawn over the main one; steps go to it with their places put into it.
  static IntPtr Under(ref int x, ref int y) { RECT m; GetWindowRect(H, out m); int sx = m.L + x, sy = m.T + y; IntPtr best = H; long area = long.MaxValue; RECT b = m; EnumChildWindows(H, (h, l) => { RECT r; if (IsWindowVisible(h) && GetWindowRect(h, out r) && sx >= r.L && sx < r.R && sy >= r.T && sy < r.B) { long a = (long)(r.R - r.L) * (r.B - r.T); if (a <= area) { area = a; best = h; b = r; } } return true; }, IntPtr.Zero); x = sx - b.L; y = sy - b.T; return best; }
  public static string Children() { var said = new List<string>(); EnumChildWindows(H, (h, l) => { said.Add(Say(h) + (IsWindowVisible(h) ? "" : " hidden")); return true; }, IntPtr.Zero); return "children: " + string.Join("; ", said); }
  public static void DragUnder(int x, int y, int x2, int y2) { int dx = x2 - x, dy = y2 - y; var was = H; H = Under(ref x, ref y); try { Drag(x, y, x + dx, y + dy); } finally { H = was; } }
  public static void ClickUnder(int x, int y) { var was = H; H = Under(ref x, ref y); try { Click(x, y, 0); } finally { H = was; } }
  public static void SlowDragUnder(int x, int y, int x2, int y2) { int dx = x2 - x, dy = y2 - y; var h = Under(ref x, ref y); PostMessage(h, 0x200, IntPtr.Zero, At(x, y)); Thread.Sleep(60); PostMessage(h, 0x201, (IntPtr)1, At(x, y)); Thread.Sleep(120); for (int i = 1; i <= 10; i++) { PostMessage(h, 0x200, (IntPtr)1, At(x + dx * i / 10, y + dy * i / 10)); Thread.Sleep(60); } PostMessage(h, 0x202, IntPtr.Zero, At(x + dx, y + dy)); Thread.Sleep(300); }
  public static void WithFrame(string file) { RECT r; GetWindowRect(H, out r); using (var b = new Bitmap(r.R - r.L, r.B - r.T, PixelFormat.Format32bppRgb)) { using (var g = Graphics.FromImage(b)) { var dc = g.GetHdc(); PrintWindow(H, dc, 2); g.ReleaseHdc(dc); } b.Save(file); } }
  // From a key to each change of [r] (more than 12 pixels), until nothing changed for [quiet] ms after the first change. The caret's column must be outside [r].
  public static string Hint(string name, Rectangle r, int vk, char c, int within, int quiet, string dir) {
    int[] was; using (var b = Frame()) { was = Cut(b, r); } var said = new List<string>(); long last = -1; int polls = 0;
    if (c != 0) PostMessage(H, 0x102, (IntPtr)c, (IntPtr)1); else { long l = 1 | ((long)MapVirtualKey((uint)vk, 0) << 16); PostMessage(H, 0x100, (IntPtr)vk, (IntPtr)l); PostMessage(H, 0x101, (IntPtr)vk, (IntPtr)(l | 0xC0000000L)); }
    var w = Stopwatch.StartNew();
    while (w.ElapsedMilliseconds < within && (last < 0 || w.ElapsedMilliseconds - last < quiet)) { long at = w.ElapsedMilliseconds; polls++;
      using (var b = Frame()) { var now = Cut(b, r); int n = 0; for (int i = 0; i < now.Length; i++) if (now[i] != was[i]) n++; if (n > 12) { was = now; last = at; said.Add(at + "(" + n + ")"); using (var d = b.Clone(new Rectangle(500, Math.Max(0, r.Y - 60), 1000, 150), b.PixelFormat)) d.Save(dir + "\\hint-" + name + "-" + at.ToString("00000") + ".png"); } }
      Thread.Sleep(8); }
    return "hint " + name + ": " + (said.Count == 0 ? "no change" : string.Join(" ", said)) + " ms; a look each " + (w.ElapsedMilliseconds / Math.Max(1, polls)) + " ms"; }
  static int[] Cut(Bitmap b, Rectangle r) { var d = b.LockBits(r, ImageLockMode.ReadOnly, PixelFormat.Format32bppRgb); var a = new int[r.Width * r.Height]; for (int y = 0; y < r.Height; y++) Marshal.Copy(IntPtr.Add(d.Scan0, y * d.Stride), a, y * r.Width, r.Width); b.UnlockBits(d); return a; }
  public static void Cancel() { if (Main != IntPtr.Zero && H != Main) Close(); }
  public static void ToMain() { if (Main != IntPtr.Zero) H = Main; }
}
