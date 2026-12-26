# Opens a small project in the program and does the steps of steps.txt in it, one a line, taking pictures as told: look.ps1 <program>
param($program)
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
Add-Type @'
using System; using System.Runtime.InteropServices; using System.Text;
public static class Win {
  delegate bool Each(IntPtr w, IntPtr l);
  [DllImport("user32.dll")] static extern bool EnumWindows(Each e, IntPtr l);
  [DllImport("user32.dll")] static extern bool IsWindowVisible(IntPtr w);
  [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr w, out uint p);
  [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetClassName(IntPtr w, StringBuilder s, int n);
  [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetWindowText(IntPtr w, StringBuilder s, int n);
  [DllImport("user32.dll")] static extern bool GetWindowRect(IntPtr w, out R r);
  [DllImport("user32.dll")] public static extern bool MoveWindow(IntPtr w, int x, int y, int cx, int cy, bool b);
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr w);
  [DllImport("user32.dll")] public static extern bool PostMessage(IntPtr w, uint m, IntPtr a, IntPtr b);
  [DllImport("user32.dll")] static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] static extern void mouse_event(uint f, uint x, uint y, uint d, UIntPtr e);
  struct R { public int L, T, Rt, B; }
  static string Class(IntPtr w) { var s = new StringBuilder(200); GetClassName(w, s, 200); return s.ToString(); }
  static uint Process(IntPtr w) { uint p; GetWindowThreadProcessId(w, out p); return p; }
  public static IntPtr Window() { IntPtr f = IntPtr.Zero; EnumWindows((w, l) => { if (Class(w) == "ComposeNativeWindow" && IsWindowVisible(w)) { f = w; return false; } return true; }, IntPtr.Zero); return f; }
  public static string All(IntPtr main) { var all = new StringBuilder(); EnumWindows((w, l) => { if (Process(w) == Process(main) && IsWindowVisible(w)) { R r; GetWindowRect(w, out r); var t = new StringBuilder(200); GetWindowText(w, t, 200); all.Append(Class(w) + " '" + t + "' " + r.L + "," + r.T + " " + (r.Rt - r.L) + "x" + (r.B - r.T) + "; "); } return true; }, IntPtr.Zero); return all.ToString(); }
  [DllImport("user32.dll")] static extern IntPtr SendMessageTimeout(IntPtr w, uint m, IntPtr a, IntPtr b, uint f, uint ms, out IntPtr r);
  public static string Ask(IntPtr w, uint m, int a) { IntPtr r; var t = System.Diagnostics.Stopwatch.StartNew(); var ok = SendMessageTimeout(w, m, new IntPtr(a), IntPtr.Zero, 0, 20000, out r); return "answered " + (ok != IntPtr.Zero) + " " + r + " after " + t.ElapsedMilliseconds + " ms"; }
  public static void Move(int x, int y) { SetCursorPos(x, y); mouse_event(1, 0, 0, 0, UIntPtr.Zero); System.Threading.Thread.Sleep(60); }
  public static void Button(uint f) { mouse_event(f, 0, 0, 0, UIntPtr.Zero); System.Threading.Thread.Sleep(80); }
  public static void Drag(int x, int y, int tx, int ty) { Move(x, y); System.Threading.Thread.Sleep(200); Button(2); for (int i = 1; i <= 25; i++) Move(x + (tx - x) * i / 25, y + (ty - y) * i / 25); System.Threading.Thread.Sleep(300); Button(4); }
}
'@
$dir = 'C:\look trial\plants'; New-Item -ItemType Directory -Force "$dir\trees" | Out-Null
Set-Content "$dir\Notes.txt" "Text.`n"; Set-Content "$dir\trees\Oak.kt" "class Oak {`n    fun leaves() = 3`n}`n"; Set-Content "$dir\Planets.csv" "name,moons`nEarth,1`nMars,2`nJupiter,95`n"; Set-Content "$dir\Plants.md" "# Plants`n`nGreen.`n"
function Picture($name) {
  $b = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds; $p = New-Object System.Drawing.Bitmap $b.Width, $b.Height
  $g = [System.Drawing.Graphics]::FromImage($p); $g.CopyFromScreen(0, 0, 0, 0, $b.Size); $m = New-Object System.IO.MemoryStream; $p.Save($m, [System.Drawing.Imaging.ImageFormat]::Png)
  $t = [Convert]::ToBase64String($m.ToArray()); "PICTURE $name begin"; for ($i = 0; $i -lt $t.Length; $i += 4000) { "PIC " + $t.Substring($i, [Math]::Min(4000, $t.Length - $i)) }; "PICTURE $name end"
}
Start-Process $program -ArgumentList "`"$dir\Notes.txt`""
for ($i = 0; $i -lt 300 -and [Win]::Window() -eq [IntPtr]::Zero; $i++) { Start-Sleep -Milliseconds 100 }
Start-Sleep 6; $main = [Win]::Window(); "RESULT opened: $([Win]::All($main))"; Picture 'opened'; [Win]::MoveWindow($main, 0, 0, 900, 700, $true) | Out-Null; Start-Sleep 1; [Win]::SetForegroundWindow($main) | Out-Null; Start-Sleep 1
foreach ($line in Get-Content "$PSScriptRoot\steps.txt") {
  $w = $line -split ' '
  switch ($w[0]) {
    'click' { [Win]::Move($w[1], $w[2]); [Win]::Button(2); [Win]::Button(4) }
    'right' { [Win]::Move($w[1], $w[2]); [Win]::Button(8); [Win]::Button(16) }
    'move' { [Win]::Move($w[1], $w[2]) }
    'drag' { [Win]::Drag($w[1], $w[2], $w[3], $w[4]) }
    'key' { [System.Windows.Forms.SendKeys]::SendWait($line.Substring(4)) }
    'shot' { "RESULT $($w[1]): $([Win]::All($main)) processes $((Get-Process ditto-ide -ErrorAction SilentlyContinue).Count)"; Picture $w[1] }
    'logoff' {
      "RESULT may it end: $([Win]::Ask($main, 0x11, 0))"; "RESULT it ends: $([Win]::Ask($main, 0x16, 1))"; Start-Sleep 3
      "RESULT processes left: $((Get-Process ditto-ide -ErrorAction SilentlyContinue).Count)"
      Get-ChildItem "$env:USERPROFILE\.dittocode\ide\recovery" -Recurse -File -ErrorAction SilentlyContinue | ForEach-Object { "RESULT kept: $($_.FullName) $($_.Length) $(try { [IO.File]::ReadAllText($_.FullName) } catch { 'in use' })" }
    }
    'again' {
      Get-Process ditto-ide -ErrorAction SilentlyContinue | Stop-Process -Force; Start-Process $program -ArgumentList "`"$dir\Notes.txt`""
      for ($i = 0; $i -lt 300 -and [Win]::Window() -eq [IntPtr]::Zero; $i++) { Start-Sleep -Milliseconds 100 }
      Start-Sleep 6; $main = [Win]::Window(); [Win]::MoveWindow($main, 0, 0, 900, 700, $true) | Out-Null; Start-Sleep 1
    }
    'close' { [Win]::PostMessage($main, 0x10, [IntPtr]::Zero, [IntPtr]::Zero) | Out-Null; Start-Sleep 3; "RESULT left after closing: $((Get-Process ditto-ide -ErrorAction SilentlyContinue).Count)" }
  }
  Start-Sleep -Milliseconds 900
}
exit 0
