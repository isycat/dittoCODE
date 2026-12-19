# Pictures of the native ditto-ide's window at any moment, on a private desktop with a scratch home: never a window on
# the person's desktop, never real input (posted window messages only).
#
#   scripts\window-frames.ps1 -File D:\x\a.md -Out D:\x\pictures -Scratch D:\x\run -Steps "shot:live click:824,150 shot:preview"
#
# Steps: shot:<name> (writes <Out>\<name>.png), click:<x>,<y> (window pixels), wait:<ms>, double:<x>,<y>,<ms> (the first
# release to the second press), drag:<x>,<y>,<dx>,<dy> (says whether Windows' own move loop ran),
# lost:<x>,<y>,<dx>,<dy> (a drag whose release never comes, as when that loop took it: no real button is down here, so
# the loop itself ends at once). Clicks and drags say
# the window's place after them.
#
# How: OpenGL's frames never reach a window of a desktop that is not shown, so PrintWindow gives its first frame only.
# Until its thread "OpenGL setup" is done, the window draws every frame on the CPU and paints it with GDI (the host's
# compose-native, ComposeWindow.mingw.kt), which PrintWindow does give. So this pauses that thread as it starts: the first
# the program starts once its window is made. Layout,
# text and colours are the program's own; the edges of letters differ from OpenGL's by up to 11/255 (the host's
# docs/window-start.md). What OpenGL itself would draw wrong does not show here.
# A thread paused while it holds Windows' loader lock stops the window: such a start is ended and made again.
param([string]$File, [string]$Out, [string]$Scratch, [string]$Steps = 'shot:first', [string]$Exe = 'D:\w\dittoCODE-install\ditto-ide.exe',
      [string]$Desktop = "$PSScriptRoot\..\ditto-ide-app\build\tmp\packageIde\desktop\toolkit-desktop.exe", [switch]$There)
$ErrorActionPreference = 'Stop'
if (-not $There) {
  # Without AppData\Local in the home, PowerShell can write its module cache into the current directory.
  New-Item -ItemType Directory -Force $Out, "$Scratch\home\AppData\Local", "$Scratch\home\AppData\Roaming", "$Scratch\temp" | Out-Null
  $set = @{ USERPROFILE = "$Scratch\home"; HOME = "$Scratch\home"; APPDATA = "$Scratch\home\AppData\Roaming"; LOCALAPPDATA = "$Scratch\home\AppData\Local"; TEMP = "$Scratch\temp"; TMP = "$Scratch\temp"; JAVA_TOOL_OPTIONS = "-Duser.home=$Scratch\home" }
  $was = @{}; foreach ($k in $set.Keys) { $was[$k] = [Environment]::GetEnvironmentVariable($k); [Environment]::SetEnvironmentVariable($k, $set[$k]) }
  try {
    $command = "& '$PSCommandPath' -There -File '$File' -Out '$Out' -Scratch '$Scratch' -Steps '$Steps' -Exe '$Exe'"
    $p = Start-Process -FilePath $Desktop -ArgumentList 'powershell.exe', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-Command', "`"$command`"" -WorkingDirectory $Scratch -PassThru -WindowStyle Hidden -RedirectStandardOutput "$Scratch\out.txt" -RedirectStandardError "$Scratch\err.txt"
    if (-not $p.WaitForExit(180000)) { 'not done after 180 s'; Stop-Process -Id $p.Id -Force }
  } finally { foreach ($k in $was.Keys) { [Environment]::SetEnvironmentVariable($k, $was[$k]) } }
  Get-Content "$Scratch\out.txt", "$Scratch\err.txt"
  return
}
Add-Type -AssemblyName System.Drawing
Add-Type @"
using System; using System.Collections.Generic; using System.Diagnostics; using System.Runtime.InteropServices; using System.Threading;
public static class Window {
  public delegate bool EnumProc(IntPtr h, IntPtr l);
  [StructLayout(LayoutKind.Sequential)] public struct RECT { public int L, T, R, B; }
  [DllImport("ntdll.dll")] static extern int NtGetNextThread(IntPtr process, IntPtr thread, uint access, uint attributes, uint flags, out IntPtr next);
  [DllImport("kernel32.dll")] static extern int GetThreadDescription(IntPtr thread, out IntPtr text);
  [DllImport("kernel32.dll")] static extern IntPtr LocalFree(IntPtr p);
  [DllImport("kernel32.dll")] static extern int SuspendThread(IntPtr thread);
  [DllImport("kernel32.dll")] static extern bool CloseHandle(IntPtr h);
  [DllImport("user32.dll")] static extern bool EnumWindows(EnumProc f, IntPtr l);
  [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
  [DllImport("user32.dll")] static extern bool IsWindowVisible(IntPtr h);
  [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out RECT r);
  [DllImport("user32.dll")] public static extern uint GetDpiForWindow(IntPtr h);
  [DllImport("user32.dll")] public static extern bool PrintWindow(IntPtr h, IntPtr dc, uint flags);
  [DllImport("user32.dll")] public static extern bool PostMessage(IntPtr h, uint m, IntPtr w, IntPtr l);
  [DllImport("user32.dll")] static extern IntPtr SendMessageTimeout(IntPtr h, uint m, IntPtr w, IntPtr l, uint flags, uint ms, out IntPtr result);
  [DllImport("user32.dll")] public static extern bool SetProcessDpiAwarenessContext(IntPtr c);
  static string Name(IntPtr thread) { IntPtr t; if (GetThreadDescription(thread, out t) < 0 || t == IntPtr.Zero) return ""; string s = Marshal.PtrToStringUni(t); LocalFree(t); return s; }
  /// The process's threads' names.
  public static string Names(Process p) { var all = new List<string>(); Each(p, (h) => { all.Add(Name(h)); return false; }); return string.Join(" | ", all); }
  static bool Each(Process p, Func<IntPtr, bool> f) {
    IntPtr last = IntPtr.Zero, next; bool found = false;
    while (!found && NtGetNextThread(p.Handle, last, 0x1FFFFF, 0, 0, out next) == 0) { if (last != IntPtr.Zero) CloseHandle(last); last = next; found = f(next); }
    if (last != IntPtr.Zero) CloseHandle(last); return found;
  }
  [DllImport("kernel32.dll")] static extern uint GetThreadId(IntPtr thread);
  [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetClassName(IntPtr h, System.Text.StringBuilder s, int max);
  /// The process [p] started that runs the program: the single file's launcher starts itself again.
  public static Process Child(int p, int within) {
    var w = Stopwatch.StartNew();
    while (w.ElapsedMilliseconds < within) foreach (var q in Process.GetProcessesByName("ditto-ide")) { var i = new PBI(); int n; if (q.Id != p && NtQueryInformationProcess(q.Handle, 0, ref i, Marshal.SizeOf(i), out n) == 0 && (int)i.Parent == p) return q; }
    return null;
  }
  [StructLayout(LayoutKind.Sequential)] struct PBI { public IntPtr Status, Peb, Affinity, Priority, Id, Parent; }
  [DllImport("ntdll.dll")] static extern int NtQueryInformationProcess(IntPtr p, int kind, ref PBI i, int size, out int got);
  static bool Made(Process p, string kind) {
    bool found = false;
    EnumWindows((h, l) => { uint q; GetWindowThreadProcessId(h, out q); if (q != p.Id) return true; var s = new System.Text.StringBuilder(99); GetClassName(h, s, 99); found = s.ToString() == kind; return !found; }, IntPtr.Zero);
    return found;
  }
  /// Pauses the first thread [p] starts once it has made a window of class [kind]: its OpenGL's; milliseconds from now, or -1.
  public static long Pause(Process p, string kind, int within) {
    var w = Stopwatch.StartNew(); var seen = new HashSet<uint>();
    while (w.ElapsedMilliseconds < within && !p.HasExited) {
      bool made = Made(p, kind);
      if (Each(p, (h) => { if (!seen.Add(GetThreadId(h)) || !made) return false; SuspendThread(h); return true; })) return w.ElapsedMilliseconds;
    }
    return -1;
  }
  /// The process's largest visible window.
  public static IntPtr Of(Process p) {
    IntPtr best = IntPtr.Zero; long area = 0;
    EnumWindows((h, l) => { uint q; GetWindowThreadProcessId(h, out q); RECT r; if (q == p.Id && IsWindowVisible(h) && GetWindowRect(h, out r)) { long a = (long)(r.R - r.L) * (r.B - r.T); if (a > area) { area = a; best = h; } } return true; }, IntPtr.Zero);
    return best;
  }
  [StructLayout(LayoutKind.Sequential)] struct GUI { public int Size, Flags; public IntPtr Active, Focus, Capture, Menu, Move, Caret; public RECT At; }
  [DllImport("user32.dll")] static extern bool GetGUIThreadInfo(uint thread, ref GUI info);
  [DllImport("user32.dll")] static extern bool IsZoomed(IntPtr h);
  static IntPtr At(int x, int y) { return (IntPtr)((y << 16) | (x & 0xFFFF)); }
  static bool Moving(IntPtr h) { uint q; var g = new GUI(); g.Size = Marshal.SizeOf(g); return GetGUIThreadInfo(GetWindowThreadProcessId(h, out q), ref g) && (g.Flags & 2) != 0; }
  public static string Place(IntPtr h) { RECT r; GetWindowRect(h, out r); return (IsZoomed(h) ? "maximised " : "not maximised ") + r.L + "," + r.T + " " + (r.R - r.L) + "x" + (r.B - r.T); }
  static void Press(IntPtr h, int x, int y) { PostMessage(h, 0x201, (IntPtr)1, At(x, y)); }
  static void Release(IntPtr h, int x, int y) { PostMessage(h, 0x202, IntPtr.Zero, At(x, y)); }
  /// Two clicks; the milliseconds from the first release to the second press.
  public static long Double(IntPtr h, int x, int y, int gap) {
    PostMessage(h, 0x200, IntPtr.Zero, At(x, y)); Thread.Sleep(30); Press(h, x, y); Thread.Sleep(40); Release(h, x, y);
    var w = Stopwatch.StartNew(); Thread.Sleep(Math.Max(1, gap - 20)); while (w.ElapsedMilliseconds < gap) Thread.Yield();
    Press(h, x, y); long was = w.ElapsedMilliseconds; Thread.Sleep(40); Release(h, x, y); return was;
  }
  /// A press, moves by [dx],[dy] in ten steps and the release; whether the system's move loop ran, and whether it ended.
  public static string Drag(IntPtr h, int x, int y, int dx, int dy, bool release) {
    bool moving = false;
    PostMessage(h, 0x200, IntPtr.Zero, At(x, y)); Thread.Sleep(50); Press(h, x, y); Thread.Sleep(50);
    for (int i = 1; i <= 10; i++) { PostMessage(h, 0x200, (IntPtr)1, At(x + dx * i / 10, y + dy * i / 10)); for (int k = 0; k < 2000; k++) moving |= Moving(h); Thread.Sleep(20); }
    if (release) Release(h, x + dx, y + dy); Thread.Sleep(600);
    return "move loop ran: " + moving + ", still in it: " + Moving(h);
  }
  public static bool Answers(IntPtr h) { IntPtr r; return SendMessageTimeout(h, 0, IntPtr.Zero, IntPtr.Zero, 2, 3000, out r) != IntPtr.Zero; }
}
"@
[void][Window]::SetProcessDpiAwarenessContext([IntPtr](-4))
function Save-Frame([string]$png) {
  $r = New-Object Window+RECT; [void][Window]::GetWindowRect($window, [ref]$r)
  $bitmap = New-Object Drawing.Bitmap ($r.R - $r.L), ($r.B - $r.T); $g = [Drawing.Graphics]::FromImage($bitmap); $dc = $g.GetHdc()
  [void][Window]::PrintWindow($window, $dc, 3); $g.ReleaseHdc($dc); $g.Dispose(); $bitmap.Save($png); $bitmap.Dispose()
}
foreach ($try in 1..8) {
  $start = New-Object Diagnostics.ProcessStartInfo $Exe, "`"$File`""; $start.UseShellExecute = $false
  $launcher = [Diagnostics.Process]::Start($start); $p = $null
  try {
    $p = [Window]::Child($launcher.Id, 10000); if (-not $p) { "start ${try}: the launcher started no program"; continue }
    $paused = [Window]::Pause($p, 'ComposeNativeWindow', 15000)
    Start-Sleep -Seconds 4
    $window = [Window]::Of($p)
    if ($paused -lt 0 -or $window -eq [IntPtr]::Zero -or -not [Window]::Answers($window)) { "start ${try}: paused after $paused ms, window $window, not usable; threads: $([Window]::Names($p))"; continue }
    $r = New-Object Window+RECT; [void][Window]::GetWindowRect($window, [ref]$r)
    "start ${try}: OpenGL setup paused after $paused ms, window $($r.R - $r.L)x$($r.B - $r.T), dpi $([Window]::GetDpiForWindow($window))"
    foreach ($step in $Steps.Split(' ', [StringSplitOptions]::RemoveEmptyEntries)) {
      $kind, $at = $step.Split(':', 2)
      switch ($kind) {
        'shot' { Save-Frame "$Out\$at.png"; "$at.png" }
        'wait' { Start-Sleep -Milliseconds ([int]$at) }
        'click' {
          $x, $y = $at.Split(',') | ForEach-Object { [int]$_ }; $l = [IntPtr](($y -shl 16) -bor $x)
          foreach ($m in 0x200, 0x201, 0x202) { [void][Window]::PostMessage($window, $m, [IntPtr][int]($m -eq 0x201), $l); Start-Sleep -Milliseconds 50 }
          Start-Sleep -Milliseconds 1500
          "click $at, window answers: $([Window]::Answers($window))"
        }
        'double' { $v = $at.Split(',') | ForEach-Object { [int]$_ }; $gap = [Window]::Double($window, $v[0], $v[1], $v[2]); Start-Sleep -Milliseconds 1500; "double click ($gap ms apart): $([Window]::Place($window))" }
        { $_ -in 'drag', 'lost' } { $v = $at.Split(',') | ForEach-Object { [int]$_ }; $was = [Window]::Place($window); "${kind}: $([Window]::Drag($window, $v[0], $v[1], $v[2], $v[3], $kind -eq 'drag')); $was -> $([Window]::Place($window))" }
        default { throw "unknown step $step" }
      }
    }
    break
  } finally { foreach ($one in $p, $launcher) { if ($one -and -not $one.HasExited) { Stop-Process -Id $one.Id -Force -ErrorAction SilentlyContinue } } }
}
