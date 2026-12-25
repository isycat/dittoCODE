using System; using System.Collections.Generic; using System.Diagnostics; using System.IO; using System.Runtime.InteropServices; using System.Text; using System.Threading; using Microsoft.Win32.SafeHandles;
// Records what a program that doesn't answer was doing: each of its windows, each thread's state, and a dump with every thread's stack.
// All of it goes to the directory given. Record it before the program is stopped: afterwards nothing is left to read.
public static class Stuck {
  delegate bool EnumProc(IntPtr h, IntPtr l);
  [StructLayout(LayoutKind.Sequential)] struct RECT { public int L, T, R, B; }
  [DllImport("user32.dll")] static extern bool EnumWindows(EnumProc f, IntPtr l);
  [DllImport("user32.dll")] static extern bool EnumChildWindows(IntPtr h, EnumProc f, IntPtr l);
  [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
  [DllImport("user32.dll")] static extern bool IsWindowVisible(IntPtr h);
  [DllImport("user32.dll")] static extern bool IsWindow(IntPtr h);
  [DllImport("user32.dll")] static extern bool GetWindowRect(IntPtr h, out RECT r);
  [DllImport("user32.dll")] static extern IntPtr SendMessageTimeout(IntPtr h, uint m, IntPtr w, IntPtr l, uint flags, uint ms, out IntPtr result);
  [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetClassName(IntPtr h, StringBuilder s, int max);
  [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int InternalGetWindowText(IntPtr h, StringBuilder s, int max);
  [DllImport("dbghelp.dll", SetLastError = true)] static extern bool MiniDumpWriteDump(IntPtr p, uint id, SafeFileHandle f, uint kind, IntPtr a, IntPtr b, IntPtr c);
  static readonly object one = new object(); static int number;

  static bool Answers(IntPtr h, uint ms) { IntPtr r; return SendMessageTimeout(h, 0, IntPtr.Zero, IntPtr.Zero, 0, ms, out r) != IntPtr.Zero; }
  static List<IntPtr> Windows(int id) { var all = new List<IntPtr>(); EnumWindows((h, l) => { uint q; GetWindowThreadProcessId(h, out q); if (q == id) all.Add(h); return true; }, IntPtr.Zero); return all; }
  // InternalGetWindowText asks the system, not the window, so a silent window can't hold it up.
  static string About(IntPtr h) { uint q; uint t = GetWindowThreadProcessId(h, out q); RECT r; GetWindowRect(h, out r); var c = new StringBuilder(99); GetClassName(h, c, 99); var s = new StringBuilder(200); InternalGetWindowText(h, s, 200);
    return h.ToInt64().ToString("x") + " " + c + " '" + s + "' " + r.L + "," + r.T + " " + (r.R - r.L) + "x" + (r.B - r.T) + (IsWindowVisible(h) ? "" : " hidden") + ", thread " + t.ToString("x"); }

  // Handles, thread times and unloaded libraries with every thread's stack; no heap, so it stays small.
  public static string Dump(Process p, string file) { using (var s = File.Create(file)) { bool ok = MiniDumpWriteDump(p.Handle, (uint)p.Id, s.SafeFileHandle, 0x1000 | 0x4 | 0x20, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero); int e = Marshal.GetLastWin32Error(); return (ok ? "dump " : "DUMP FAILED (" + e.ToString("x") + ") ") + Path.GetFileName(file) + ", " + (s.Length >> 10) + " KB"; } }

  // The program and the launcher that started it, which has windows of its own. [asked] is the window the check was talking to.
  public static string Record(string why, Process program, Process launcher, IntPtr asked, string dir) {
    lock (one) { int n = ++number; var threads = new StringBuilder(); var said = new StringBuilder("STUCK " + n + ": " + why + " at " + DateTime.Now.ToString("HH:mm:ss.fff") + "\n");
      if (asked != IntPtr.Zero) said.Append("  asked window " + (IsWindow(asked) ? About(asked) : asked.ToInt64().ToString("x") + " is gone") + "\n");
      foreach (var p in new[] { program, launcher }) { if (p == null) continue; string name = p == program ? "program" : "launcher";
        try { p.Refresh(); if (p.HasExited) { said.Append("  " + name + " " + p.Id + " has ended, exit code " + p.ExitCode + "\n"); continue; }
          said.Append("  " + name + " " + p.Id + ", running " + (DateTime.Now - p.StartTime).TotalSeconds.ToString("0.0") + " s, processor " + p.TotalProcessorTime.TotalSeconds.ToString("0.00") + " s\n");
          said.Append("  " + Dump(p, Path.Combine(dir, "stuck-" + n + "-" + name + ".dmp")) + "\n");
          foreach (var h in Windows(p.Id)) { said.Append("  window " + About(h) + ", answers " + Answers(h, 300) + "\n"); EnumChildWindows(h, (c, l) => { said.Append("    child " + About(c) + "\n"); return true; }, IntPtr.Zero); }
          foreach (ProcessThread t in p.Threads) { try { threads.Append("  " + name + " thread " + t.Id.ToString("x") + " " + t.ThreadState + (t.ThreadState == System.Diagnostics.ThreadState.Wait ? " " + t.WaitReason : "") + ", processor " + t.TotalProcessorTime.TotalMilliseconds.ToString("0") + " ms\n"); } catch (Exception) { } }
        } catch (Exception e) { said.Append("  " + name + ": " + e.Message + "\n"); } }
      File.WriteAllText(Path.Combine(dir, "stuck-" + n + ".txt"), said.ToString() + threads); return said.ToString(); } }

  // Asks every visible window of [p] once a second from a thread of its own, as the check itself can wait for a silent window for ever
  // (PrintWindow does). Records a silence of [ms] and, 5 s later, whether it still lasts, with a second dump to compare; a program still silent then
  // is ended here, which lets the check go on. One that answers again is watched on, for three silences at most.
  public static void Watch(Process p, Process launcher, int ms, string dir) {
    var t = new Thread(() => { try { for (int silences = 0; silences < 3 && !p.HasExited; Thread.Sleep(1000)) {
      foreach (var h in Windows(p.Id)) { if (!IsWindowVisible(h) || Answers(h, (uint)ms) || !IsWindow(h) || p.HasExited) continue; silences++;
        Console.WriteLine(Record("no answer for " + ms + " ms", p, launcher, h, dir)); Thread.Sleep(5000); if (p.HasExited) return;
        bool back = Answers(h, 1000); Console.WriteLine(Record(back ? "answers again" : "still no answer, ended by the check", p, launcher, h, dir)); if (!back) { p.Kill(); return; } break; }
    } } catch (Exception e) { Console.WriteLine("watch ended: " + e.Message); } });
    t.IsBackground = true; t.Start(); }
}
