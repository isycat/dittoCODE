# Tests that the install watcher ends when the Claude app it is tied to ends, and with it everything it started.
# A stand-in app (a copy of ping.exe named claude.exe) plays the Claude app; the watcher runs against a scratch
# repository, state and install directory, so the real watcher and the real install are never touched. Nothing is
# left behind. Exit 0 passes, 1 fails.
#
#   powershell -NoProfile -ExecutionPolicy Bypass -File scripts\test-watcher-lifetime.ps1
param([string]$Scratch = 'D:\w\zz-scratch\watcher-lifetime-test')
$ErrorActionPreference = 'Stop'
$ok = $false
$app = $null; $watcher = $null
function Descendants([int]$root) {
    $all = Get-CimInstance Win32_Process
    $found = New-Object Collections.Generic.List[int]; $queue = New-Object Collections.Generic.Queue[int]; $queue.Enqueue($root)
    while ($queue.Count) { $p = $queue.Dequeue(); foreach ($c in ($all | Where-Object ParentProcessId -eq $p)) { if ($c.CreationDate -gt ($all | Where-Object ProcessId -eq $p).CreationDate) { $found.Add($c.ProcessId); $queue.Enqueue($c.ProcessId) } } }
    $found
}
try {
    Remove-Item $Scratch -Recurse -Force -ErrorAction SilentlyContinue
    New-Item -ItemType Directory -Force "$Scratch\state", "$Scratch\install" | Out-Null
    # A scratch origin with a dev branch, and a checkout of it: the watcher sees a head and fails to build it (no Gradle there), as a broken head would.
    git init -q --bare "$Scratch\origin.git"
    git clone -q "$Scratch\origin.git" "$Scratch\checkout" 2>$null
    git -C "$Scratch\checkout" checkout -q -b dev
    git -C "$Scratch\checkout" -c user.name=test -c user.email=test@example.com commit -q --allow-empty -m scratch
    git -C "$Scratch\checkout" push -q origin dev
    Copy-Item "$env:SystemRoot\System32\PING.EXE" "$Scratch\claude.exe"
    $app = Start-Process "$Scratch\claude.exe" -ArgumentList '-t', '127.0.0.1' -WindowStyle Hidden -PassThru
    $script = Join-Path $PSScriptRoot 'install-watcher.ps1'
    $watcher = Start-Process powershell -WindowStyle Hidden -PassThru -ArgumentList '-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-File', "`"$script`"",
        '-SessionPid', $app.Id, '-Checkout', "`"$Scratch\checkout`"", '-Install', "`"$Scratch\install`"", '-State', "`"$Scratch\state`"", '-Others', "''"
    Start-Sleep 25
    $log = Get-Content "$Scratch\state\ditto-watch.log" -ErrorAction SilentlyContinue
    if ($watcher.HasExited) { throw "the watcher ended while the app ran: $($log -join ' | ')" }
    if (-not ($log -match "tied to the Claude app's process $($app.Id)")) { throw "the watcher is not tied to the stand-in app: $($log -join ' | ')" }
    $kids = @(Descendants $watcher.Id)
    "watcher $($watcher.Id) runs with $($kids.Count) child process(es) while the app $($app.Id) runs"
    Stop-Process -Id $app.Id -Force
    $t = Get-Date
    while (-not $watcher.HasExited -and ((Get-Date) - $t).TotalSeconds -lt 60) { Start-Sleep -Milliseconds 500 }
    if (-not $watcher.HasExited) { throw 'the watcher still runs 60 s after the app ended' }
    Start-Sleep 3
    $left = @($kids | Where-Object { Get-Process -Id $_ -ErrorAction SilentlyContinue })
    if ($left.Count) { throw "the watcher ended but its children still run: $($left -join ', ')" }
    "the watcher ended $([int]((Get-Date) - $t).TotalSeconds) s after the app, with its $($kids.Count) child process(es)"
    $ok = $true
} catch { "FAIL: $($_.Exception.Message)" }
finally {
    foreach ($p in @($watcher, $app)) { if ($p -and -not $p.HasExited) { cmd /c "taskkill /T /F /PID $($p.Id) >nul 2>&1" } }
    Start-Sleep 1
    Remove-Item $Scratch -Recurse -Force -ErrorAction SilentlyContinue
}
if ($ok) { 'PASS' ; exit 0 } else { exit 1 }
