# Types into a new file, lets the interface fail on purpose and starts the program again: is the text offered? crash.ps1 <program>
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
  public static void Move(int x, int y) { SetCursorPos(x, y); mouse_event(1, 0, 0, 0, UIntPtr.Zero); System.Threading.Thread.Sleep(60); }
  public static void Button(uint f) { mouse_event(f, 0, 0, 0, UIntPtr.Zero); System.Threading.Thread.Sleep(80); }
  public static void Drag(int x, int y, int tx, int ty) { Move(x, y); System.Threading.Thread.Sleep(200); Button(2); for (int i = 1; i <= 25; i++) Move(x + (tx - x) * i / 25, y + (ty - y) * i / 25); System.Threading.Thread.Sleep(300); Button(4); }
}
'@
$dir = 'C:\look trial\plants'; New-Item -ItemType Directory -Force "$dir\trees" | Out-Null
Set-Content "$dir\Notes.txt" "Text.`n"; Set-Content "$dir\trees\Oak.kt" "class Oak {`n    fun leaves() = 3`n}`n"; Set-Content "$dir\Plants.md" "# Plants`n`nGreen.`n"
function Picture($name) {
  $b = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds; $p = New-Object System.Drawing.Bitmap $b.Width, $b.Height
  $g = [System.Drawing.Graphics]::FromImage($p); $g.CopyFromScreen(0, 0, 0, 0, $b.Size); $m = New-Object System.IO.MemoryStream; $p.Save($m, [System.Drawing.Imaging.ImageFormat]::Png)
  $t = [Convert]::ToBase64String($m.ToArray()); "PICTURE $name begin"; for ($i = 0; $i -lt $t.Length; $i += 4000) { "PIC " + $t.Substring($i, [Math]::Min(4000, $t.Length - $i)) }; "PICTURE $name end"
}

$fail = "$env:USERPROFILE\fail on purpose"; Remove-Item $fail -ErrorAction SilentlyContinue
function Begin($what) {
  Start-Process $program -ArgumentList "`"$dir\Notes.txt`""
  for ($i = 0; $i -lt 300 -and [Win]::Window() -eq [IntPtr]::Zero; $i++) { Start-Sleep -Milliseconds 100 }
  Start-Sleep 6; $w = [Win]::Window(); [Win]::MoveWindow($w, 0, 0, 1000, 700, $true) | Out-Null; Start-Sleep 1; [Win]::SetForegroundWindow($w) | Out-Null; Start-Sleep 1
  "RESULT ${what}: window $w"
}
function Kept { Get-ChildItem "$env:USERPROFILE\.dittocode" -Recurse -File | Where-Object { $_.FullName -match 'recovery|crash' } | ForEach-Object { "RESULT kept: $($_.FullName) $($_.Length), holds the text: $(try { [IO.File]::ReadAllText($_.FullName).Contains('typed and never saved') } catch { 'in use' })" } }
Begin 'first start'
[System.Windows.Forms.SendKeys]::SendWait('^n'); Start-Sleep 2; [System.Windows.Forms.SendKeys]::SendWait('typed and never saved'); Start-Sleep 1; Picture 'typed'
Start-Sleep 75; Kept
Set-Content $fail 'x'; $watch = [Diagnostics.Stopwatch]::StartNew()
while ($watch.ElapsedMilliseconds -lt 110000 -and (Get-Process ditto-ide -ErrorAction SilentlyContinue)) { Start-Sleep -Milliseconds 50 }
"RESULT after the error: $((Get-Process ditto-ide -ErrorAction SilentlyContinue).Count) processes left after $($watch.ElapsedMilliseconds) ms, window $([Win]::Window())"
Picture 'failed'; Kept
Get-Process ditto-ide -ErrorAction SilentlyContinue | Stop-Process -Force
Remove-Item $fail
Begin 'second start'; "RESULT windows: $([Win]::All([Win]::Window()))"; Picture 'again'
foreach ($line in Get-Content "$PSScriptRoot\steps.txt") { $w = $line -split ' '; if ($w[0] -eq 'click') { [Win]::Move($w[1], $w[2]); [Win]::Button(2); [Win]::Button(4); Start-Sleep 2 } }
Picture 'offered'; Kept
exit 0
