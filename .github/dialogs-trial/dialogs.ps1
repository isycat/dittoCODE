# Opens a file in a directory of its own, asks for each of Windows' own dialogs and says which directory each shows.
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes, System.Windows.Forms, System.Drawing
Add-Type @'
using System; using System.Collections.Generic; using System.Runtime.InteropServices; using System.Text;
public static class Win {
  delegate bool Each(IntPtr w, IntPtr l);
  [DllImport("user32.dll")] static extern bool EnumWindows(Each e, IntPtr l);
  [DllImport("user32.dll")] static extern bool IsWindowVisible(IntPtr w);
  [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetClassName(IntPtr w, StringBuilder s, int n);
  [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetWindowText(IntPtr w, StringBuilder s, int n);
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr w);
  [DllImport("user32.dll")] public static extern bool ClientToScreen(IntPtr w, ref P p);
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern void mouse_event(uint f, uint x, uint y, uint d, UIntPtr e);
  public struct P { public int X; public int Y; }
  public class W { public IntPtr Handle; public string Class; public string Title; }
  public static List<W> All() { var all = new List<W>(); EnumWindows((w, l) => { if (IsWindowVisible(w)) { var c = new StringBuilder(200); GetClassName(w, c, 200); var t = new StringBuilder(300); GetWindowText(w, t, 300); all.Add(new W { Handle = w, Class = c.ToString(), Title = t.ToString() }); } return true; }, IntPtr.Zero); return all; }
  public static void Click(IntPtr w, int x, int y) { var p = new P { X = x, Y = y }; ClientToScreen(w, ref p); SetCursorPos(p.X, p.Y); System.Threading.Thread.Sleep(300); mouse_event(2, 0, 0, 0, UIntPtr.Zero); System.Threading.Thread.Sleep(80); mouse_event(4, 0, 0, 0, UIntPtr.Zero); }
}
'@
$dir = 'C:\dialogs trial\plants\trees'
New-Item -ItemType Directory -Force $dir | Out-Null
Set-Content "$dir\Notes.txt" "Text.`n"
Set-Content "$dir\Beside.txt" "beside"
$before = [Win]::All() | ForEach-Object { $_.Handle }
Start-Process "$env:RUNNER_TEMP\program\ditto-ide.exe" -ArgumentList "`"$dir\Notes.txt`""
$main = $null
for ($i = 0; $i -lt 60 -and -not $main; $i++) { Start-Sleep 1; $main = [Win]::All() | Where-Object { $before -notcontains $_.Handle -and $_.Title -and $_.Class -ne 'ConsoleWindowClass' } | Select-Object -First 1 }
"RESULT first window after $i s: $($main.Class) '$($main.Title)'"
foreach ($second in 1..15) { Start-Sleep 1; "RESULT second ${second}: $((Get-Process ditto* | ForEach-Object { "$($_.Name) $($_.Id)" }) -join ', '); " + (([Win]::All() | Where-Object { $before -notcontains $_.Handle } | ForEach-Object { "$($_.Class) '$($_.Title)'" }) -join '; ') }
$main = [Win]::All() | Where-Object { $before -notcontains $_.Handle -and $_.Title } | Select-Object -First 1
if (-not $main) { "RESULT the window is gone" }
"windows: " + (([Win]::All() | ForEach-Object { "$($_.Class) '$($_.Title)'" }) -join '; ')

function Picture($name) {
  $b = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds; $p = New-Object System.Drawing.Bitmap $b.Width, $b.Height
  $g = [System.Drawing.Graphics]::FromImage($p); $g.CopyFromScreen(0, 0, 0, 0, $b.Size); $m = New-Object System.IO.MemoryStream
  $s = New-Object System.Drawing.Bitmap $p, ([int]($b.Width * 0.7)), ([int]($b.Height * 0.7)); $s.Save($m, [System.Drawing.Imaging.ImageFormat]::Jpeg)
  $t = [Convert]::ToBase64String($m.ToArray()); "PICTURE $name begin"; for ($i = 0; $i -lt $t.Length; $i += 4000) { "PIC " + $t.Substring($i, [Math]::Min(4000, $t.Length - $i)) }; "PICTURE $name end"
}
function Said($name) {
  $dialog = $null
  for ($i = 0; $i -lt 20 -and -not $dialog; $i++) { Start-Sleep 1; $dialog = [Win]::All() | Where-Object { $_.Class -eq '#32770' -and $before -notcontains $_.Handle -and $_.Title -notin 'System Properties', 'Performance Options' } | Select-Object -First 1 }
  if (-not $dialog) { "RESULT ${name}: no dialog came"; Picture $name; return }
  Start-Sleep 3
  $root = [System.Windows.Automation.AutomationElement]::FromHandle($dialog.Handle)
  $all = $root.FindAll([System.Windows.Automation.TreeScope]::Descendants, [System.Windows.Automation.Condition]::TrueCondition) | ForEach-Object { $_.Current }
  $address = $all | Where-Object { $_.Name -like 'Address: *' } | Select-Object -First 1
  $items = ($all | Where-Object { $_.ControlType.ProgrammaticName -eq 'ControlType.ListItem' } | ForEach-Object { $_.Name } | Select-Object -First 12) -join ', '
  "RESULT ${name}: '$($dialog.Title)' shows $($address.Name); listed: $items"
  Picture $name
  [Win]::SetForegroundWindow($dialog.Handle) | Out-Null; [System.Windows.Forms.SendKeys]::SendWait('{ESC}'); Start-Sleep 2
}
[Win]::SetForegroundWindow($main.Handle) | Out-Null; Start-Sleep 1
Picture 'start'
[System.Windows.Forms.SendKeys]::SendWait('^o'); Said 'open'
[Win]::SetForegroundWindow($main.Handle) | Out-Null; Start-Sleep 1
[System.Windows.Forms.SendKeys]::SendWait('^+s'); Said 'save-as'
[Win]::SetForegroundWindow($main.Handle) | Out-Null; Start-Sleep 1
[Win]::Click($main.Handle, 150, 20); Start-Sleep 2; Picture 'menu'; [Win]::Click($main.Handle, 220, 167); Said 'open-directory'
Get-Process ditto* | ForEach-Object { "RESULT still there: $($_.Name) $($_.Id)" }
Get-ChildItem "$env:USERPROFILE\.dittocode" -Recurse -File -ErrorAction SilentlyContinue | Where-Object { $_.FullName -match 'crash|log' } | ForEach-Object { "RESULT file $($_.FullName) $($_.Length)"; Get-Content $_.FullName -TotalCount 60 | ForEach-Object { "CRASH $_" } }
