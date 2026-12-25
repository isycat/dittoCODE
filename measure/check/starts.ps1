param([string]$Side, [int]$Times = 4, [string]$Files, [string]$Watcher = "D:\w\dittoCODE\scripts\install-watcher.cs", [switch]$There)
$ErrorActionPreference = 'Stop'; $root = $PSScriptRoot; $h = "$root\home-$Side"; $out = "$root\out\starts-$Side"
if (-not $There) {
  New-Item -ItemType Directory -Force $out | Out-Null; $q = $out -replace '\\', '/'
  $set = @{ USERPROFILE = $h; HOME = $h; HOMEDRIVE = 'D:'; HOMEPATH = $h.Substring(2); APPDATA = "$h\AppData\Roaming"; LOCALAPPDATA = "$h\AppData\Local"; TEMP = "$root\temp-$Side"; TMP = "$root\temp-$Side"; JAVA_TOOL_OPTIONS = "-Duser.home=$h -Xlog:class+load:file=$q/cds-%p.txt -Xlog:cds*=warning,aot*=warning:file=$q/warn-%p.txt"; CARGO_HOME = "$root\cargo"; RUSTUP_HOME = "$root\rustup"; GRADLE_USER_HOME = "$h\.gradle"; GRADLE_RO_DEP_CACHE = "$env:USERPROFILE\.gradle\caches"; KONAN_DATA_DIR = "$root\konan" }
  foreach ($k in $set.Keys) { [Environment]::SetEnvironmentVariable($k, $set[$k]) }
  $a = @('powershell.exe', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-Command', "`"& '$PSCommandPath' -There -Side $Side -Times $Times -Files '$Files' -Watcher '$Watcher'`"")
  $p = Start-Process "$root\toolkit-desktop.exe" -ArgumentList $a -WorkingDirectory $root -PassThru -WindowStyle Hidden -RedirectStandardOutput "$out\out.txt" -RedirectStandardError "$out\err.txt"
  if (-not $p.WaitForExit(170000)) { 'not done'; Stop-Process -Id $p.Id -Force }
  Get-Content "$out\out.txt", "$out\err.txt" | ? { $_ -notmatch 'JAVA_TOOL' }; return
}
Add-Type -Path $Watcher; [JobHost]::Enter(6GB, 25, "$out\job.log")
Add-Type -Path "$root\Check.cs", "$root\Stuck.cs" -ReferencedAssemblies System.Drawing; [void][Win]::SetProcessDpiAwarenessContext([IntPtr](-4))
function Colours($b) { $seen = @{}; for ($y = 20; $y -lt $b.Height; $y += 37) { for ($x = 20; $x -lt $b.Width; $x += 41) { $seen[$b.GetPixel($x, $y).ToArgb()] = 1 } }; $seen.Count }
foreach ($i in 1..$Times) {
  $s = New-Object Diagnostics.ProcessStartInfo "$root\$Side\ditto-ide.exe", "--timed $Files"; $s.UseShellExecute = $false; $s.RedirectStandardOutput = $true; $s.WorkingDirectory = $root
  $w = [Diagnostics.Stopwatch]::StartNew(); $l = [Diagnostics.Process]::Start($s); $said = $l.StandardOutput.ReadToEndAsync()
  $p = [Win]::Child($l.Id, 15000); if (-not $p) { "start ${i}: no program"; [Stuck]::Record("no program", $null, $l, [IntPtr]::Zero, $out); continue }; [Stuck]::Watch($p, $l, 5000, $out)
  $window = -1; while ($w.ElapsedMilliseconds -lt 15000) { [Win]::H = [Win]::Of($p); if ([Win]::H -ne [IntPtr]::Zero) { $window = $w.ElapsedMilliseconds; break }; Start-Sleep -Milliseconds 2 }
  $c = @(); $end = $w.ElapsedMilliseconds + 5000; while ($w.ElapsedMilliseconds -lt $end) { $b = [Win]::Frame(); $n = Colours $b; if ($c.Count -eq 0) { $b.Save("$out\$i-first.png") }; $c += $n; $b.Dispose(); Start-Sleep -Milliseconds 60 }
  Start-Sleep 7; $ans = [Win]::Answers(); $b = [Win]::Frame(); $b.Save("$out\$i-end.png"); $b.Dispose()
  $title = $p.Id; [Win]::Close(); $ok = $p.WaitForExit(15000); [void]$l.WaitForExit(5000)
  $f = if ($said.Wait(2000) -and $said.Result -match 'composed (\d+) ms') { $Matches[1] } else { '?' }
  "start ${i}: pid $title first frame $f ms, window $window ms, pictures $($c.Count) colours least $(($c | measure -Min).Minimum) first $($c[0]), answers $ans, closed $ok, exit $(if ($ok) { $p.ExitCode })/$(if ($l.HasExited) { $l.ExitCode })"
  if (-not $ok) { [Stuck]::Record("start $i did not close", $p, $l, [Win]::H, $out); Stop-Process -Id $p.Id -Force; 'killed' }
}
