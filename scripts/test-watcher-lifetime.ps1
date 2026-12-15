# Tests that the install watcher ends when the Claude app it is tied to ends, and with it everything it started.
# A stand-in app (a copy of ping.exe named claude.exe) plays the Claude app; the watcher runs against a scratch
# repository, state and install directory, so the real watcher and the real install are never touched. The app ends in
# the middle of a build: a stand-in for the desktop program builds run on, which starts a ping that never ends. Nothing
# is left behind. Exit 0 passes, 1 fails.
#
#   powershell -NoProfile -ExecutionPolicy Bypass -File scripts\test-watcher-lifetime.ps1
param([string]$Scratch = 'D:\workspace\zz-scratch\watcher-lifetime-test')
$ErrorActionPreference = 'Stop'
$ok = $false
$app = $null; $watcher = $null; $kids = @()
function Descendants([int]$root) {
    $all = Get-CimInstance Win32_Process
    $found = New-Object Collections.Generic.List[int]; $queue = New-Object Collections.Generic.Queue[int]; $queue.Enqueue($root)
    while ($queue.Count) { $p = $queue.Dequeue(); foreach ($c in ($all | Where-Object ParentProcessId -eq $p)) { if ($c.CreationDate -gt ($all | Where-Object ProcessId -eq $p).CreationDate) { $found.Add($c.ProcessId); $queue.Enqueue($c.ProcessId) } } }
    $found
}
try {
    Remove-Item $Scratch -Recurse -Force -ErrorAction SilentlyContinue
    New-Item -ItemType Directory -Force "$Scratch\state", "$Scratch\install" | Out-Null
    # A scratch origin with a dev branch, and a checkout of it: the watcher sees a new head and builds it.
    git init -q --bare "$Scratch\origin.git"
    git init -q "$Scratch\checkout"
    git -C "$Scratch\checkout" remote add origin "$Scratch\origin.git"
    git -C "$Scratch\checkout" checkout -q -b dev
    git -C "$Scratch\checkout" -c user.name=test -c user.email=test@example.com commit -q --allow-empty -m scratch
    git -C "$Scratch\checkout" push -q origin dev
    New-Item -ItemType Directory -Force "$Scratch\state\ditto-watch-desktop" | Out-Null
    Add-Type -OutputType ConsoleApplication -OutputAssembly "$Scratch\state\ditto-watch-desktop\toolkit-desktop.exe" -TypeDefinition @'
public static class Desktop {
    public static void Main() {
        var start = new System.Diagnostics.ProcessStartInfo("ping.exe", "-t 127.0.0.1") { UseShellExecute = false };
        System.Diagnostics.Process.Start(start).WaitForExit();
    }
}
'@
    Copy-Item "$env:SystemRoot\System32\PING.EXE" "$Scratch\claude.exe"
    $app = Start-Process "$Scratch\claude.exe" -ArgumentList '-t', '127.0.0.1' -WindowStyle Hidden -PassThru
    $script = Join-Path $PSScriptRoot 'install-watcher.ps1'
    $watcher = Start-Process powershell -WindowStyle Hidden -PassThru -ArgumentList '-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-File', "`"$script`"",
        '-SessionPid', $app.Id, '-Checkout', "`"$Scratch\checkout`"", '-Install', "`"$Scratch\install`"", '-State', "`"$Scratch\state`"", '-Others', "''"
    # A new head is left 30 s to other builders before its build starts.
    $t = Get-Date
    do {
        Start-Sleep 1
        $log = @(Get-Content "$Scratch\state\ditto-watch.log" -ErrorAction SilentlyContinue)
        if ($watcher.HasExited) { throw "the watcher ended while the app ran: $($log -join ' | ')" }
        # Their handles are held, so a process that takes an ended one's id is not mistaken for it.
        $kids = @(Descendants $watcher.Id | ForEach-Object { Get-Process -Id $_ -ErrorAction SilentlyContinue } | ForEach-Object { $null = $_.Handle; $_ })
    } while ($kids.ProcessName -notcontains 'PING' -and ((Get-Date) - $t).TotalSeconds -lt 120)
    if (-not ($log -match "tied to the Claude app's process $($app.Id)$")) { throw "the watcher is not tied to the stand-in app: $($log -join ' | ')" }
    if ($kids.ProcessName -notcontains 'PING') { throw "no build ran within 120 s: $($log -join ' | ')" }
    "watcher $($watcher.Id) runs with $($kids.Count) child process(es) while the app $($app.Id) runs: $($kids.ProcessName -join ', ')"
    Stop-Process -Id $app.Id -Force
    $t = Get-Date
    while (-not $watcher.HasExited -and ((Get-Date) - $t).TotalSeconds -lt 60) { Start-Sleep -Milliseconds 500 }
    if (-not $watcher.HasExited) { throw 'the watcher still runs 60 s after the app ended' }
    $seconds = [int]((Get-Date) - $t).TotalSeconds
    Start-Sleep 3
    $left = @($kids | Where-Object { -not $_.HasExited })
    if ($left.Count) { throw "the watcher ended but its children still run: $($left.ProcessName -join ', ')" }
    "the watcher ended $seconds s after the app, with its $($kids.Count) child process(es)"
    $ok = $true
} catch { "FAIL: $($_.Exception.Message)" }
finally {
    foreach ($p in @($watcher, $app) + $kids) { if ($p -and -not $p.HasExited) { cmd /c "taskkill /T /F /PID $($p.Id) >nul 2>&1" } }
    Start-Sleep 1
    Remove-Item $Scratch -Recurse -Force -ErrorAction SilentlyContinue
}
if ($ok) { 'PASS' ; exit 0 } else { exit 1 }
