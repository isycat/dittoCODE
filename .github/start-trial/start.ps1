# Starts the two programs in turn, six times each after one start apart: when each shows its window, when Preferences shows
# after its key, and how far its middle is from the middle of the window it opens from.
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
  public static string All() { var all = new StringBuilder(); EnumWindows((w, l) => { if (IsWindowVisible(w) || Class(w).StartsWith("Compose")) { var t = new StringBuilder(200); GetWindowText(w, t, 200); R r; GetWindowRect(w, out r); all.Append(Class(w) + " '" + t + "' " + (IsWindowVisible(w) ? "seen " : "hidden ") + r + "; "); } return true; }, IntPtr.Zero); return all.ToString(); }
  public static uint Process(IntPtr w) { uint p; GetWindowThreadProcessId(w, out p); return p; }
  static string Class(IntPtr w) { var s = new StringBuilder(200); GetClassName(w, s, 200); return s.ToString(); }
  [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr w, out R r);
  [DllImport("user32.dll")] public static extern bool MoveWindow(IntPtr w, int x, int y, int cx, int cy, bool b);
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr w);
  [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
  [DllImport("user32.dll")] public static extern bool PostMessage(IntPtr w, uint m, IntPtr a, IntPtr b);
  public struct R { public int L, T, Rt, B; public override string ToString() { return L + "," + T + " to " + Rt + "," + B; } }
  // The program's own window (Compose's class, no other program here has it), or with [other] that, one more of its process; large enough to be one.
  public static IntPtr Of(IntPtr other) { IntPtr f = IntPtr.Zero; EnumWindows((w, l) => { R r; if ((other == IntPtr.Zero ? Class(w) == "ComposeNativeWindow" : w != other && Process(w) == Process(other) && !Class(w).Contains("ConsoleWindow")) && IsWindowVisible(w) && GetWindowRect(w, out r) && r.Rt - r.L > 200 && r.B - r.T > 100) { f = w; return false; } return true; }, IntPtr.Zero); return f; }
  public static IntPtr Wait(IntPtr other, int ms) { var end = DateTime.UtcNow.AddMilliseconds(ms); while (DateTime.UtcNow < end) { var w = Of(other); if (w != IntPtr.Zero) return w; System.Threading.Thread.Sleep(2); } return IntPtr.Zero; }
}
'@
$dir = 'C:\start trial'; New-Item -ItemType Directory -Force $dir | Out-Null; Set-Content "$dir\Notes.txt" "Text.`n"
function Picture($name) {
  $b = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds; $p = New-Object System.Drawing.Bitmap $b.Width, $b.Height
  $g = [System.Drawing.Graphics]::FromImage($p); $g.CopyFromScreen(0, 0, 0, 0, $b.Size); $m = New-Object System.IO.MemoryStream
  $s = New-Object System.Drawing.Bitmap $p, ([int]($b.Width * 0.7)), ([int]($b.Height * 0.7)); $s.Save($m, [System.Drawing.Imaging.ImageFormat]::Jpeg)
  $t = [Convert]::ToBase64String($m.ToArray()); "PICTURE $name begin"; for ($i = 0; $i -lt $t.Length; $i += 4000) { "PIC " + $t.Substring($i, [Math]::Min(4000, $t.Length - $i)) }; "PICTURE $name end"
}
function Once($which, $count) {
  $watch = [Diagnostics.Stopwatch]::StartNew()
  Start-Process "$env:RUNNER_TEMP\$which\ditto-ide.exe" -ArgumentList "`"$dir\Notes.txt`""
  $main = [Win]::Wait([IntPtr]::Zero, 60000); $shown = $watch.ElapsedMilliseconds
  if ($main -eq [IntPtr]::Zero) { "RESULT $which ${count}: no window; processes: $((Get-Process ditto* | ForEach-Object { $_.Name }) -join ', ')"; Picture "$which-$count"; return }
  if ($count -eq 0) { foreach ($second in 1..20) { Start-Sleep 1; "RESULT $which second ${second}: $((Get-Process ditto* | ForEach-Object { "$($_.Name) $($_.Id)" }) -join ', '); window $([Win]::Of([IntPtr]::Zero))" } }
  Start-Sleep 5
  [Win]::MoveWindow($main, 0, 0, 900, 700, $true) | Out-Null; Start-Sleep 1
  [Win]::SetForegroundWindow($main) | Out-Null; Start-Sleep 1
  $front = [Win]::GetForegroundWindow() -eq $main
  $watch.Restart(); [System.Windows.Forms.SendKeys]::SendWait('^,')
  $dialog = [Win]::Wait($main, 8000); $opened = $watch.ElapsedMilliseconds
  $m = New-Object Win+R; $d = New-Object Win+R; [Win]::GetWindowRect($main, [ref]$m) | Out-Null
  if ($dialog -eq [IntPtr]::Zero) { "RESULT $which ${count}: window after $shown ms; no Preferences (in front: $front): $([Win]::All())"; Picture "$which-$count" }
  else {
    Start-Sleep 1; [Win]::GetWindowRect($dialog, [ref]$d) | Out-Null
    "RESULT $which ${count}: window after $shown ms, Preferences after $opened ms; window $m, Preferences $d; middles apart $((($d.L + $d.Rt) - ($m.L + $m.Rt)) / 2), $((($d.T + $d.B) - ($m.T + $m.B)) / 2)"
    if ($count -eq 6) { Picture "$which-$count" }
  }
  # Closed as by its own buttons: one that is killed says so at the next start.
  if ($dialog -ne [IntPtr]::Zero) { [Win]::PostMessage($dialog, 0x10, [IntPtr]::Zero, [IntPtr]::Zero) | Out-Null; Start-Sleep 1 }
  [Win]::PostMessage($main, 0x10, [IntPtr]::Zero, [IntPtr]::Zero) | Out-Null
  for ($i = 0; $i -lt 100 -and [Win]::Of([IntPtr]::Zero) -ne [IntPtr]::Zero; $i++) { Start-Sleep -Milliseconds 100 }
  if ([Win]::Of([IntPtr]::Zero) -ne [IntPtr]::Zero) { "RESULT $which ${count}: did not close"; Picture "$which-$count-open"; Get-Process ditto-ide* | Stop-Process -Force }
  Start-Sleep 3
}
"screen: $([System.Windows.Forms.Screen]::PrimaryScreen.Bounds)"
foreach ($count in 0..6) { foreach ($which in 'after', 'before') { try { Once $which $count } catch { "RESULT $which ${count}: $_ at $($_.InvocationInfo.ScriptLineNumber)"; Get-Process ditto* | Stop-Process -Force } } }
Get-ChildItem "$env:USERPROFILE\.dittocode\crashes" -Recurse -File -ErrorAction SilentlyContinue | ForEach-Object { "RESULT crash $($_.FullName)"; Get-Content $_.FullName -TotalCount 40 | ForEach-Object { "CRASH $_" } }
