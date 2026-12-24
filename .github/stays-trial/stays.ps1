# Starts each program anew, as on a machine that never had it, and says whether its window came, was still there after
# ten seconds and answered; where not, how the process ended and what Windows noted.
Add-Type @'
using System; using System.Runtime.InteropServices; using System.Text;
public static class Win {
  delegate bool Each(IntPtr w, IntPtr l);
  [DllImport("user32.dll")] static extern bool EnumWindows(Each e, IntPtr l);
  [DllImport("user32.dll")] static extern bool IsWindowVisible(IntPtr w);
  [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetClassName(IntPtr w, StringBuilder s, int n);
  [DllImport("user32.dll")] static extern IntPtr SendMessageTimeout(IntPtr w, uint m, IntPtr a, IntPtr b, uint f, uint ms, out IntPtr r);
  // Whether [w]'s thread answers within three seconds.
  public static bool Answers(IntPtr w) { IntPtr r; return SendMessageTimeout(w, 0, IntPtr.Zero, IntPtr.Zero, 0, 3000, out r) != IntPtr.Zero; }
  [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetWindowText(IntPtr w, StringBuilder s, int n);
  public static string Title(IntPtr w) { var s = new StringBuilder(200); GetWindowText(w, s, 200); return s.ToString(); }
  [DllImport("user32.dll")] public static extern bool PostMessage(IntPtr w, uint m, IntPtr a, IntPtr b);
  public static IntPtr Of() { IntPtr f = IntPtr.Zero; EnumWindows((w, l) => { var s = new StringBuilder(200); GetClassName(w, s, 200); if (s.ToString() == "ComposeNativeWindow" && IsWindowVisible(w)) { f = w; return false; } return true; }, IntPtr.Zero); return f; }
}
'@
$dir = 'C:\stays trial\plants'; New-Item -ItemType Directory -Force $dir | Out-Null; Set-Content "$dir\Notes.txt" "Text.`n"
foreach ($count in 1..5) { foreach ($which in 'after', 'before') {
  $since = Get-Date
  $process = Start-Process "$env:RUNNER_TEMP\$which\ditto-ide.exe" -ArgumentList "`"$dir\Notes.txt`"" -PassThru; $process.Handle | Out-Null
  $came = -1; $gone = -1; $watch = [Diagnostics.Stopwatch]::StartNew()
  while ($watch.ElapsedMilliseconds -lt 30000) {
    $there = [Win]::Of() -ne [IntPtr]::Zero
    if ($there -and $came -lt 0) { $came = $watch.ElapsedMilliseconds }
    if (-not $there -and $came -ge 0) { $gone = $watch.ElapsedMilliseconds; break }
    if ($came -ge 0 -and $watch.ElapsedMilliseconds - $came -gt 10000) { break }
    Start-Sleep -Milliseconds 20
  }
  $well = $came -ge 0 -and $gone -lt 0
  # A window that is there but frozen: its thread answers nothing, or it never got as far as naming what it opened.
  $answers = $well -and [Win]::Answers([Win]::Of()); $title = [Win]::Title([Win]::Of())
  if ($well -and (-not $answers -or $title -notlike 'plants*')) { "RESULT $which ${count}: FROZEN, answers: $answers, title '$title'" }
  "RESULT $which ${count}: $(if ($well) { 'stays' } else { 'MISSING' }), window after $came ms, gone after $gone ms"
  if (-not $well) {
    "RESULT $which ${count}: processes $((Get-Process ditto* | ForEach-Object { "$($_.Name) $($_.Id)" }) -join ', '); started one ended: $($process.HasExited) $($process.ExitCode)"
    Get-WinEvent -FilterHashtable @{ LogName = 'Application'; StartTime = $since } -ErrorAction SilentlyContinue | Select-Object -First 6 | ForEach-Object { "RESULT noted: $($_.ProviderName) $($_.Message -replace '\s+', ' ')" }
    Get-ChildItem "$env:USERPROFILE\.dittocode\crashes" -Recurse -File -ErrorAction SilentlyContinue | ForEach-Object { "RESULT file $($_.FullName) $($_.Length)"; Get-Content $_.FullName -TotalCount 80 -ErrorAction SilentlyContinue | ForEach-Object { "CRASH " + ($_ -replace '[^\x20-\x7e]', ' ') } }
  }
  $window = [Win]::Of(); if ($window -ne [IntPtr]::Zero) { [Win]::PostMessage($window, 0x10, [IntPtr]::Zero, [IntPtr]::Zero) | Out-Null }
  for ($i = 0; $i -lt 50 -and (Get-Process ditto-ide -ErrorAction SilentlyContinue); $i++) { Start-Sleep -Milliseconds 100 }
  Get-Process ditto-ide -ErrorAction SilentlyContinue | ForEach-Object { "RESULT $which ${count}: $($_.Id) still ran 5 s after its window was closed"; Stop-Process -Id $_.Id -Force }
  Start-Sleep 1
  Remove-Item "$env:USERPROFILE\.dittocode" -Recurse -Force -ErrorAction SilentlyContinue
} }
exit 0
