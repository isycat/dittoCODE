# One start of an exe on a private desktop, in a job that ends with this script. Steps are a text file, one a line.
param([string]$Exe, [string]$Files, [string]$Name, [string]$Steps, [switch]$There, [switch]$NoPause, [string]$Java, [int]$Limit = 170, [string]$Side = "new", [int]$Cpu = 50, [int]$Gb = 12, [string]$Watcher = "D:\w\dittoCODE\scripts\install-watcher.cs")
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot; $out = "$root\out\$Name"; $h = "$root\home-$Side"
if (-not $There) {
  New-Item -ItemType Directory -Force $out | Out-Null
  if ($Name -like 'pla*-*') { git -C "$root\work-$Side\dittoCODE" checkout -q -- . }
  $Steps | Out-File "$out\steps.txt" -Encoding utf8
  $set = @{ USERPROFILE = $h; HOME = $h; HOMEDRIVE = 'D:'; HOMEPATH = $h.Substring(2); APPDATA = "$h\AppData\Roaming"; LOCALAPPDATA = "$h\AppData\Local"; TEMP = "$root\temp-$Side"; TMP = "$root\temp-$Side"
    JAVA_TOOL_OPTIONS = "-Duser.home=$h $Java"; KONAN_DATA_DIR = "$root\konan"; CARGO_HOME = "$root\cargo"; RUSTUP_HOME = "$root\rustup"; GRADLE_USER_HOME = "$h\.gradle"; GRADLE_RO_DEP_CACHE = "$env:USERPROFILE\.gradle\caches" }
  $was = @{}; foreach ($k in $set.Keys) { $was[$k] = [Environment]::GetEnvironmentVariable($k); [Environment]::SetEnvironmentVariable($k, $set[$k]) }
  try {
    $command = "& '$PSCommandPath' -There -Side $Side -Exe '$Exe' -Files '$Files' -Name '$Name' -Cpu $Cpu -Gb $Gb -Watcher '$Watcher'$(if ($NoPause) { ' -NoPause' })"
    $p = Start-Process -FilePath "$root\toolkit-desktop.exe" -ArgumentList 'powershell.exe', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-Command', "`"$command`"" -WorkingDirectory $root -PassThru -WindowStyle Hidden -RedirectStandardOutput "$out\out.txt" -RedirectStandardError "$out\err.txt"
    if (-not $p.WaitForExit($Limit * 1000)) { "not done after $Limit s"; if (Test-Path "$out\pid.txt") { Add-Type -Path "$root\Stuck.cs"; $q = Get-Process -Id ([int](Get-Content "$out\pid.txt")) -ErrorAction SilentlyContinue; if ($q) { [Stuck]::Record('the check was not done', $q, $null, [IntPtr]::Zero, (New-Item -ItemType Directory -Force "$out\late").FullName) } }; Stop-Process -Id $p.Id -Force }
  } finally { foreach ($k in $was.Keys) { [Environment]::SetEnvironmentVariable($k, $was[$k]) } }
  Get-Content "$out\out.txt", "$out\err.txt"
  return
}
Add-Type -Path $Watcher
[JobHost]::Enter($Gb * 1GB, $Cpu, "$out\job.log")
Add-Type -Path "$root\Check.cs", "$root\Typing.cs", "$root\Stuck.cs" -ReferencedAssemblies System.Drawing
[void][Win]::SetProcessDpiAwarenessContext([IntPtr](-4))
function Daemons { @(Get-CimInstance Win32_Process -Filter "Name='java.exe'" | ? { $_.CommandLine -like "*home-$Side*GradleDaemon*" }).Count }
# Private MB of the program, of the java.exe of this side's scratch home, and of everything else under the program, at one moment.
function Mem($p) {
  $all = @(Get-CimInstance Win32_Process -Property ProcessId, ParentProcessId, Name, CommandLine, PrivatePageCount)
  $ws = @{}; foreach ($q in Get-CimInstance Win32_PerfRawData_PerfProc_Process -Property IDProcess, WorkingSetPrivate) { $ws[[int]$q.IDProcess] = $q.WorkingSetPrivate }
  $ids = @{ [int]$p.Id = 1 }; do { $n = $ids.Count; foreach ($q in $all) { if ($ids[[int]$q.ParentProcessId]) { $ids[[int]$q.ProcessId] = 1 } } } while ($ids.Count -gt $n)
  $said = @(); $sum = 0; $wsum = 0
  foreach ($q in $all) { $daemon = $q.Name -eq 'java.exe' -and $q.CommandLine -like "*home-$Side*"; if ($daemon -or $ids[[int]$q.ProcessId]) { $m = [math]::Round($q.PrivatePageCount / 1MB); $sum += $m; $x = [math]::Round($ws[[int]$q.ProcessId] / 1MB); $wsum += $x; $said += "$($q.Name -replace '\.exe')$(if ($daemon) { if ($q.CommandLine -like '*GradleDaemon*') { '(daemon)' } else { '(other)' } }) $m/$x" } }
  $g = 0; try { foreach ($k in (Get-Counter "\GPU Process Memory(pid_$($p.Id)_*)\Dedicated Usage" -ErrorAction Stop).CounterSamples) { $g += $k.CookedValue } } catch { $g = -1MB }
  "mem at $([math]::Round([Win]::Clock.ElapsedMilliseconds / 1000)) s: $sum/$wsum MB ($($said -join ', ')), graphics $([math]::Round($g / 1MB)) MB"
}
$keys = @{ Back = 8; Tab = 9; Enter = 13; Esc = 27; Space = 32; PgUp = 33; PgDn = 34; End = 35; Home = 36; Left = 37; Up = 38; Right = 39; Down = 40; Del = 46; F12 = 123; F1 = 112; F2 = 113; F4 = 115 }
foreach ($try in 1..5) {
  $start = New-Object Diagnostics.ProcessStartInfo $Exe, "--timed $Files"; $start.UseShellExecute = $false; $start.RedirectStandardOutput = $true; $start.WorkingDirectory = $root
  [Win]::Clock = [Diagnostics.Stopwatch]::StartNew()
  $launcher = [Diagnostics.Process]::Start($start); $said = $launcher.StandardOutput.ReadToEndAsync()
  $p = [Win]::Child($launcher.Id, 20000); if (-not $p) { "start ${try}: no program"; [Stuck]::Record('no program', $null, $launcher, [IntPtr]::Zero, $out); if (-not $launcher.HasExited) { Stop-Process -Id $launcher.Id -Force }; continue }; $p.Id | Out-File "$out\pid.txt"
  $child = [Win]::Clock.ElapsedMilliseconds
  if ($env:ORDER) { [Win]::Order($p, 1500); Stop-Process -Id $p.Id -Force; break }
  $paused = $(if ($NoPause) { Start-Sleep 2; 0 } else { [Win]::Pause($p, 'ComposeNativeWindow', 15000) })
  foreach ($i in 1..100) { [Win]::H = [Win]::Of($p); if ([Win]::H -ne [IntPtr]::Zero) { break }; Start-Sleep -Milliseconds 20 }
  if ($paused -lt 0 -or [Win]::H -eq [IntPtr]::Zero -or -not [Win]::Answers()) { "start ${try}: not usable (paused $paused)"; [Stuck]::Record('not usable', $p, $launcher, [Win]::H, $out); [Win]::Resume(); Start-Sleep 2; [Win]::H = [Win]::Of($p); if ([Win]::H -ne [IntPtr]::Zero) { [Win]::Close() }; if (-not $p.WaitForExit(6000)) { [Stuck]::Record('did not close', $p, $launcher, [Win]::H, $out); Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue; "killed" }; continue }
  [Stuck]::Watch($p, $launcher, 5000, $out)
  "start ${try}: program after $child ms, window after $([Win]::Clock.ElapsedMilliseconds) ms, dpi $([Win]::GetDpiForWindow([Win]::H))"
  foreach ($line in Get-Content "$out\steps.txt" -Encoding utf8) {
    if (-not $line.Trim()) { continue }
    if ($p.HasExited) { "GONE before '$line': exit code $($p.ExitCode), ended $($p.ExitTime.ToString('HH:mm:ss.fff')) after $([int]($p.ExitTime - $p.StartTime).TotalSeconds) s"; break }
    $kind, $at = $line.Split(' ', 2)
    switch ($kind) {
      'shot' { $b = [Win]::Frame(); $b.Save("$out\$at.png"); $b.Dispose() }
      'wait' { Start-Sleep -Milliseconds ([int]$at) }
      'watch' { $v = $at.Split(' '); "watch $($v[0]): " + [Win]::Watch("$out\$($v[0])", [int]$v[1], 400, 300, $false) }
      'until' { $v = $at.Split(' '); "until $($v[0]): " + [Win]::Watch("$out\$($v[0])", [int]$v[1], 400, 300, $true) }
      'click' { $v = $at.Split(' '); [Win]::Click([int]$v[0], [int]$v[1], [int]$v[2]); Start-Sleep -Milliseconds 500 }
      'press' { $v = $at.Split(' '); [Win]::Press([int]$v[0], [int]$v[1], [int]$v[2]); Start-Sleep -Milliseconds 500 }
      'rclick' { $v = $at.Split(' '); [Win]::RightClick([int]$v[0], [int]$v[1]); Start-Sleep -Milliseconds 600 }
      'over' { $v = $at.Split(' '); [Win]::Over([int]$v[0], [int]$v[1]) }
      'wheel' { $v = $at.Split(' '); [Win]::Wheel([int]$v[0], [int]$v[1], [int]$v[2]) }
      'key' { $mods = 0; $parts = $at.Split('+'); foreach ($m in $parts[0..($parts.Count - 1)]) { if ($m -eq 'Ctrl') { $mods += 1 } elseif ($m -eq 'Shift') { $mods += 2 } elseif ($m -eq 'Alt') { $mods += 4 } }
        $k = $parts[-1]; [Win]::Key($(if ($keys[$k]) { $keys[$k] } else { [int][char]$k }), $mods); Start-Sleep -Milliseconds 120 }
      'type' { [Win]::Type($at) }
      'back' { [Win]::Back(1300, 900, 1); Start-Sleep -Milliseconds 900 }
      'forward' { [Win]::Back(1300, 900, 2); Start-Sleep -Milliseconds 900 }
      'threads' { [Win]::Threads($p) }
      'probe' { $q = $at.Split(' '); $f = $q[1].Split(',') | % { [int]$_ }; [Typing]::Probe((New-Object Drawing.Rectangle $f), "$out\$($q[0]).png") }
      'time' { $q = $at.Split(' '); $f = $q[1].Split(',') | % { [int]$_ }; $g = $(if ($q[2]) { $q[2].Split(',') | % { [int]$_ } } else { 0, 0, 0, 0 }); [Typing]::Time([int]$q[0], (New-Object Drawing.Rectangle $f), (New-Object Drawing.Rectangle $g)) }
      'pictures' { $q = $at.Split(' '); $f = $q[1].Split(',') | % { [int]$_ }; [Typing]::Pictures([int]$q[0], (New-Object Drawing.Rectangle $f), "$out\frames") }
      'memory' { [Win]::Memory($p.Id) }
      'size' { $q = $at.Split(' '); [Win]::Size([int]$q[0], [int]$q[1]) }
      'resize' { $q = $at.Split(' '); [Win]::Resize([int]$q[1], "$out\$($q[0])") }
      'daemons' { 'daemons open: ' + (Daemons) }
      'drag' { $v = $at.Split(' '); [Win]::Drag([int]$v[0], [int]$v[1], [int]$v[2], [int]$v[3]) }
      'children' { [Win]::Children() }
      'dragunder' { $v = $at.Split(' '); [Win]::DragUnder([int]$v[0], [int]$v[1], [int]$v[2], [int]$v[3]) }
      'clickunder' { $v = $at.Split(' '); [Win]::ClickUnder([int]$v[0], [int]$v[1]) }
      'slowdrag' { $v = $at.Split(' '); [Win]::SlowDragUnder([int]$v[0], [int]$v[1], [int]$v[2], [int]$v[3]) }
      'framed' { [Win]::WithFrame("$out\$at.png") }
      'mem' { Mem $p }
      'at' { $v = [int]$at * 1000 - [Win]::Clock.ElapsedMilliseconds; if ($v -gt 0) { Start-Sleep -Milliseconds $v } }
      'keys' { $v = $at.Split(' '); $ms = [int]$v[0]; $i = 0; $took = @(); foreach ($ch in $v[2].ToUpper().ToCharArray()) { $i++; $t0 = [Win]::Clock.ElapsedMilliseconds; [Win]::Key([int]$ch, 0); if ($ms -ge 500) { Start-Sleep -Milliseconds 250; $b = [Win]::Frame(); $b.Save("$out\$($v[1])-$i.png"); $b.Dispose() }; $left = $ms - ([Win]::Clock.ElapsedMilliseconds - $t0); if ($left -gt 0) { Start-Sleep -Milliseconds $left }; $took += [Win]::Clock.ElapsedMilliseconds - $t0 }; "keys $($v[1]): $($took -join ' ') ms"; Start-Sleep -Milliseconds 500; $b = [Win]::Frame(); $b.Save("$out\$($v[1])-end.png"); $b.Dispose() }
      'hint' { $q = $at.Split(' '); $f = $q[1].Split(',') | % { [int]$_ }; $vk = 0; $ch = [char]0; if ($q[2].Length -gt 1) { $vk = $keys[$q[2]] } else { $ch = [char]$q[2] }; [Win]::Hint($q[0], (New-Object Drawing.Rectangle $f), $vk, $ch, 9000, 1200, $out) }
      'dialog' { [Win]::Dialog($p, 6000); $b = [Win]::Frame(); $b.Save("$out\$at.png"); $b.Dispose() }
      'cancel' { [Win]::Cancel(); Start-Sleep -Milliseconds 800; [Win]::ToMain() }
      'main' { [Win]::ToMain() }
      'close' { [Win]::Close() }
      'say' { "$at $(Get-Date -f HH:mm:ss.fff) (at $([Win]::Clock.ElapsedMilliseconds) ms, answers $([Win]::Answers()))" }
      default { "unknown step $line" }
    }
  }
  if ($p.HasExited) { "ended by itself" } else { [Win]::Resume(); Start-Sleep -Milliseconds 1500; [Win]::Close(); if ($p.WaitForExit(8000)) { 'closed'; foreach ($k in 1..20) { $d = Daemons; if (-not $d) { break }; Start-Sleep -Milliseconds 500 }; "daemons after closing: $d (after $($k * 0.5) s)" } else { "did not close in 8 s, answers $([Win]::Answers())"; [Stuck]::Record('did not close', $p, $launcher, [Win]::H, $out); $b = [Win]::Frame(); $b.Save("$out\unclosed.png"); $b.Dispose(); [Win]::Dialog($p, 1000); $b = [Win]::Frame(); $b.Save("$out\unclosed-dialog.png"); $b.Dispose(); if ($p.WaitForExit(20000)) { "closed after $([int]($p.ExitTime - $p.StartTime).TotalSeconds) s of running" } else { 'still open after 30 s, killed'; [Stuck]::Record('still open', $p, $launcher, [Win]::H, $out); Stop-Process -Id $p.Id -Force } } }
  if ($launcher.WaitForExit(5000)) { "launcher exit code $($launcher.ExitCode)"; if ($said.Wait(2000)) { "output: " + $said.Result.Trim() } }
  break
}
