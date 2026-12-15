# dittoCODE's install watcher (Windows): builds every new dev head in its own checkout, smoke-tests it, installs the
# program (ditto-ide.exe, the native dittoCODE) and records which commit is installed. docs/HANDOVER.md, section 6.
#
# Started from any Claude Code session with -Start, it runs outside that session's process tree and lives as long as
# the Claude app it was started under: it enters a kill-on-close job (14 GB; normal priority and 50% of the processor
# while she is away, Below Normal and 25% while she has used the PC in the last 10 minutes, Below Normal and 20% while
# a game runs) before it starts anything, and when the app's process ends it exits and Windows ends everything in the job.
# A build starts at once whatever she does, its packaging's class cache start (ditto-ide --off-screen --timed) with it;
# the smoke and the warm start (off screen, on a private desktop) wait only while a game or a full-screen application runs. No session's end, and nothing another program's installs stop or start, ends it.
#
#   powershell -NoProfile -ExecutionPolicy Bypass -File scripts\install-watcher.ps1 -Start
#   powershell -NoProfile -ExecutionPolicy Bypass -File scripts\install-watcher.ps1 -Check
#
# -Check prints one line, whether the installed commit is dev's head and, where not, why, and exits 1 when the install
# is behind: no watcher running, or dev's head not installed within $behindMinutes of its push.
param(
    [int]$SessionPid = 0,
    [switch]$Check,
    [switch]$Start,
    [string]$Checkout = 'D:\workspace\dittoCODE-watch',
    # Checkouts another builder of dittoCODE builds and installs from: a head one of them works on is not built here too.
    [string[]]$Others = @('D:\workspace\dittoCODE-package'),
    [string]$Install = 'D:\workspace\dittoCODE-install',
    [string]$State = 'D:\workspace\zz-scratch\installs'
)
$ErrorActionPreference = 'Stop'
$record = "$State\ditto-installed.txt"   # "<head> installed <time> from <checkout>", the installed commit
$status = "$State\ditto-watch.txt"       # the watcher's state, rewritten every turn
$log = "$State\ditto-watch.log"
$logs = "$State\ditto-watch-logs"        # one directory of build and smoke logs per head, the newest 10 kept
$behindMinutes = 20
$heartbeatSeconds = 120

function Short([string]$sha) { if ($sha.Length -ge 8) { $sha.Substring(0, 8) } else { $sha } }
function Installed { "$((Get-Content $record -ErrorAction SilentlyContinue) -split ' ' | Select-Object -First 1)".Trim() }

if ($Check) {
    $dev = Short "$((git -C $Checkout ls-remote origin refs/heads/dev) -split '\s' | Select-Object -First 1)"
    $have = Installed
    $s = Get-Item $status -ErrorAction SilentlyContinue
    $age = if ($s) { [int]((Get-Date) - $s.LastWriteTime).TotalSeconds } else { -1 }
    $line = if ($s) { "$(Get-Content $status -Raw)".Trim() } else { '' }
    $alive = $s -and $age -le $heartbeatSeconds
    if (-not $dev) { "UNKNOWN: dev's head could not be read from origin; installed $have"; exit 1 }
    if ($have -eq $dev) { "current: $have is dev's head$(if (-not $alive) { '; no watcher running' })"; exit $(if ($alive) { 0 } else { 1 }) }
    if (-not $alive) { "BEHIND: no watcher running ($(if ($s) { "last turn $age s ago" } else { 'never ran' })); dev $dev, installed $have"; exit 1 }
    $since = if ($line -match "dev $dev since (\S+)") { [datetime]$Matches[1] } else { Get-Date }
    $minutes = [int]((Get-Date) - $since).TotalMinutes
    if ($minutes -ge $behindMinutes) { "BEHIND $minutes min: dev $dev, installed $have; $line"; exit 1 }
    "building: dev $dev for $minutes min, installed $have; $line"; exit 0
}

# The Claude app this runs under: the outermost claude.exe above this process (a session's own claude.exe is below it).
if (-not $SessionPid) {
    $all = Get-CimInstance Win32_Process; $at = $all | Where-Object ProcessId -eq $PID
    while ($at) {
        if ($at.Name -eq 'claude.exe') { $SessionPid = $at.ProcessId }
        $up = $all | Where-Object ProcessId -eq $at.ParentProcessId; if ($up -and $up.CreationDate -gt $at.CreationDate) { $up = $null }; $at = $up
    }
    if (-not $SessionPid) { throw 'no claude.exe above this process: the watcher runs only under the Claude app' }
}
$session = Get-Process -Id $SessionPid; $null = $session.Handle
# One watcher per state directory: the real one's name is fixed, a test's (scripts/test-watcher-lifetime.ps1) has its own.
$mutexName = if ($State -eq 'D:\workspace\zz-scratch\installs') { 'Local\ditto-install-watcher' } else { 'Local\ditto-install-watcher-' + ($State.ToLowerInvariant().GetHashCode().ToString('x')) }
$mutex = New-Object Threading.Mutex($false, $mutexName)
if (-not $mutex.WaitOne(0)) { if ($Start) { 'a watcher already runs'; exit 0 }; throw 'a watcher already runs' }
Add-Type -Path "$PSScriptRoot\install-watcher.cs"
if ($Start) {
    $mutex.ReleaseMutex(); $mutex.Close()
    $w = [JobHost]::StartAway("powershell -NoProfile -NonInteractive -ExecutionPolicy Bypass -File `"$PSCommandPath`" -SessionPid $SessionPid", $State)
    "started watcher $w, tied to the Claude app's process $SessionPid"; exit 0
}
New-Item -ItemType Directory -Force $State, $logs, $Install | Out-Null
[JobHost]::Enter(14GB, 50, $log)
function Say([string]$t) { [JobHost]::Log($t) }
Say "watcher $PID in its job, tied to the Claude app's process $SessionPid"
[JobHost]::OutsideCpu() | Out-Null

# The game running now, empty when none: Steam's running app, a program from a game library, or exclusive full screen.
function Game {
    $app = (Get-ItemProperty 'HKCU:\Software\Valve\Steam' -ErrorAction SilentlyContinue).RunningAppID
    if ($app -and $app -ne 431960) { return "Steam app $app" } # 431960 is Wallpaper Engine
    $g = Get-Process -ErrorAction SilentlyContinue | Where-Object { $_.Name -eq 'cs2' -or $_.Path -match '\\steamapps\\common\\(?!wallpaper_engine|Steamworks Shared|SteamVR)|\\Riot Games\\(?!Riot Client)|\\XboxGames\\|\\Epic Games\\(?!Launcher|Epic Online Services|UE_|DirectXRedist)' } | Select-Object -First 1
    if ($g) { return $g.Name }
    if ([JobHost]::FullScreen() -eq 3) { return "a full-screen game ($([JobHost]::Foreground()))" }
    ''
}

# She is at the PC: a key or the mouse in the last 10 minutes. Empty when she is away, else when she last was.
$awaySeconds = 600
function AtPc { $idle = [JobHost]::IdleSeconds(); if ($idle -lt $awaySeconds) { "she used the PC $([int]$idle) s ago" } else { '' } }

# Below Normal and 20% of the processor while a game runs, or after 30 s of another full-screen application; Below
# Normal and 25% while she uses the PC; otherwise (she has been away 10 minutes) normal priority and 50%.
$script:full = 0; $script:applied = ''
function Share {
    $game = Game
    if ([JobHost]::FullScreen()) { $script:full++ } else { $script:full = 0 }
    $why = if ($game) { $game } elseif ($script:full -ge 6) { "full screen ($([JobHost]::Foreground()))" } else { '' }
    $mode = if ($why) { 'game' } elseif (AtPc) { 'using' } else { 'away' }
    if ($mode -ne $script:applied) {
        switch ($mode) {
            'game' { [JobHost]::SetShare($true, 20); Say "$why runs: Below Normal, processor cap 20%" }
            'using' { [JobHost]::SetShare($true, 25); Say 'she uses the PC: Below Normal, processor cap 25%' }
            default { [JobHost]::SetShare($false, 50); Say 'she is away: normal priority, processor cap 50%' }
        }
    }
    $script:applied = $mode
}

# What holds a start: a game, a full-screen application, under 8 GB of memory free. A running build is never ended for
# them (it goes on with the smaller share); under 3 GB for 15 s ends it.
$script:low = 0
function Held([bool]$starting) {
    $free = (Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory / 1MB
    if ($starting) {
        $why = @(); $game = Game
        if ($game) { $why += "$game runs" } elseif ([JobHost]::FullScreen()) { $why += "a full-screen application ($([JobHost]::Foreground()))" }
        if ($free -lt 8) { $why += "$([int]$free) GB of memory free" }
        return $why -join '; '
    }
    Share
    if ($free -lt 3) { $script:low++ } else { $script:low = 0 }
    if ($script:low -ge 3) { return "$([math]::Round($free, 1)) GB of memory free" }
    ''
}
# The smoke and the warm start draw dittoCODE off the screen, on a private desktop: only a game or a full-screen application holds them and ends them, and they run again once it is closed. Her use of the PC holds nothing (a new exe is installed at once); it only lowers the processor share (Share).
function Starts { $game = Game; if ($game) { return "$game runs" }; if ([JobHost]::FullScreen()) { return 'a full-screen application runs' }; '' }
function StartHeld([bool]$starting) { $why = Starts; if ($why) { return $why }; Held $starting }

# Another builder working on [dev]: a Gradle build running in one of $Others, or that checkout at [dev] with a build
# there in the last 3 minutes (between its build and its smoke). The head is then left to it; if it installs the head,
# the record says so and nothing is built here.
$script:otherBusy = @{}
function Other([string]$dev) {
    $java = @(Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object { -not [JobHost]::Ours($_.ProcessId) })
    foreach ($o in $Others) {
        if (-not (Test-Path "$o\.git")) { continue }
        if (@($java | Where-Object { "$($_.CommandLine)" -like "*--project-dir $o*" }).Count) { $script:otherBusy[$o] = Get-Date }
        $at = Short "$(git -C $o rev-parse HEAD 2>$null)".Trim()
        if ($at -eq $dev -and $script:otherBusy[$o] -and ((Get-Date) - $script:otherBusy[$o]).TotalMinutes -lt 3) { return "another builder works on $dev in $o" }
    }
    ''
}

# The status line, rewritten every turn: its age says the watcher runs, and -Check reads it.
$script:devSince = @{}; $script:doing = 'starting'
function Status([string]$dev) {
    if ($dev -and -not $script:devSince[$dev]) { $script:devSince = @{ $dev = (Get-Date -Format s) } }
    $text = "$(Get-Date -Format s) watcher $PID dev $dev since $($script:devSince[$dev]) installed $(Installed): $script:doing"
    for ($i = 0; ; $i++) { try { [IO.File]::WriteAllText($status, $text); return } catch { if ($i -ge 50) { throw }; Start-Sleep -Milliseconds 50 } }
}

# Runs one step to its end: 'ok', 'failed <code>' or 'stopped <why>'. Nothing of the step is left when it returns.
function Step([string]$name, [string]$command, [string]$out, [string]$gate, [string]$dev, [int]$minutes = 30) {
    Say "$name starts"; $script:doing = "$name since $(Get-Date -Format s)"; Status $dev
    $script:low = 0; Share
    $s = [JobHost]::Start("cmd /d /s /c `"$command > `"$out`" 2>&1`"", $Checkout)
    $until = (Get-Date).AddMinutes($minutes); $result = $null
    try {
        while (-not $s.MainEnded) {
            if ($session.HasExited) { exit 0 }
            Status $dev
            $why = & $gate $false
            # A builder that knows nothing of this one can start the same head after it: this one gives the head up.
            if (-not $why) { $why = Other $dev }
            if ($why) { $s.Terminate($why); $result = "stopped $why"; break }
            if ((Get-Date) -gt $until) { $s.Terminate("over $minutes minutes"); $result = 'failed timeout'; break }
            Start-Sleep 5
        }
        if (-not $result) { $result = if ($s.ExitCode -eq 0) { 'ok' } else { "failed $($s.ExitCode)" } }
        $wait = (Get-Date).AddSeconds(30); while ($s.Active -gt 0 -and (Get-Date) -lt $wait) { Start-Sleep 1 }
        if ($s.Active -gt 0) { $s.Terminate("$($s.Active) processes left after the step ended") }
        while ($s.Active -gt 0) { Start-Sleep 1 }
        Say "$name $result, peak memory $([math]::Round($s.PeakMemory / 1GB, 1)) GB"
    } finally { $s.Close() }
    $result
}

# Builds and smokes run on a private desktop, through the toolkit's desktop program that dittoCODE's own packaging
# takes from the host (packageIde writes it). The watcher runs its own copy, kept from its last build, so a build that
# rewrites it never meets it running.
function Desktop {
    $src = Get-Item "$Checkout\ditto-ide-app\build\tmp\packageIde\desktop\toolkit-desktop.exe" -ErrorAction SilentlyContinue
    $dst = "$State\ditto-watch-desktop\toolkit-desktop.exe"
    if ($src -and (-not (Test-Path $dst) -or (Get-FileHash $src.FullName).Hash -ne (Get-FileHash $dst).Hash)) {
        New-Item -ItemType Directory -Force (Split-Path $dst) | Out-Null
        try { Copy-Item $src.FullName $dst -Force } catch { if (-not (Test-Path $dst)) { return $null } }
    }
    $d = Get-Item $dst -ErrorAction SilentlyContinue -ErrorVariable failed
    if (-not $d) { Say "no desktop program at ${dst}: $failed" }
    $d
}

$gradle = "$Checkout\gradlew.bat --no-daemon --max-workers=8 `"-Dorg.gradle.jvmargs=-Xmx3g -XX:MaxMetaspaceSize=1536m -XX:+UseG1GC -XX:G1PeriodicGCInterval=5000 -XX:MaxHeapFreeRatio=30`" -Pkotlin.compiler.execution.strategy=in-process -Pkotlin.native.disableCompilerDaemon=true -Dorg.gradle.vfs.watch=false -I $Checkout\scripts\task-times.init.gradle --project-dir $Checkout"

# Puts a built exe in the install directory; the running one (hers may be open) is moved aside, not overwritten.
function Place-One([string]$srcPath, [string]$name) {
    $src = Get-Item $srcPath -ErrorAction SilentlyContinue; if (-not $src) { return "failed: no $name built" }
    $dst = "$Install\$name"; $cur = Get-Item $dst -ErrorAction SilentlyContinue
    if ($cur -and $cur.Length -eq $src.Length -and $cur.LastWriteTimeUtc -eq $src.LastWriteTimeUtc) { return 'in place' }
    Get-ChildItem "$dst.old*" -ErrorAction SilentlyContinue | Remove-Item -Force -ErrorAction SilentlyContinue
    if ($cur) { try { Move-Item $dst "$dst.old" -Force } catch { return "failed: the installed $name cannot be moved aside: $($_.Exception.Message)" } }
    try { Copy-Item $src.FullName $dst -Force; (Get-Item $dst).LastWriteTimeUtc = $src.LastWriteTimeUtc; 'placed' }
    catch { if ((Test-Path "$dst.old") -and -not (Test-Path $dst)) { Move-Item "$dst.old" $dst -Force }; "failed: $($_.Exception.Message)" }
}

# Right after an install the exe is started once, off screen and hidden, so its antivirus scan and its unpack happen
# now and not at her click. Waits while a game runs (the loop below starts it once it is closed);
# skipped while she has it open.
$script:warm = $null
function Warm($desktop) {
    $exe = "$Install\ditto-ide.exe"
    if (Starts) { $script:warm = $desktop; return }
    $script:warm = $null
    if (Get-CimInstance Win32_Process -Filter "Name='ditto-ide.exe'" | Where-Object { $_.ExecutablePath -eq $exe }) { Say 'warm start skipped: the exe is open'; return }
    $t = Get-Date
    # The desktop program runs it off the screen, on a private desktop.
    $p = Start-Process -FilePath $desktop.FullName -ArgumentList "`"$exe`" `"$Checkout\ditto-ide-app\src\main\kotlin\ditto\ide\app\Main.kt`"" -PassThru -WindowStyle Hidden
    $ready = $false
    while (((Get-Date) - $t).TotalSeconds -lt 60 -and -not $p.HasExited) {
        $unpacked = Get-ChildItem "$Install\apps" -Directory -Filter 'ditto-ide-*' -ErrorAction SilentlyContinue | Where-Object { $_.Name -notlike '*.partial' }
        $started = @(Get-CimInstance Win32_Process | Where-Object { $_.ExecutablePath -eq $exe -and $_.CreationDate -gt $t })
        if ($unpacked -and $started.Count -ge 2) { $ready = $true; break }
        Start-Sleep -Milliseconds 200
    }
    cmd /c "taskkill /T /F /PID $($p.Id) >nul 2>&1"
    Get-CimInstance Win32_Process | Where-Object { $_.ExecutablePath -and ($_.ExecutablePath -like "$Install\apps\*" -or $_.ExecutablePath -eq $exe) -and $_.CreationDate -gt $t } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
    Say "warm start $(if ($ready) { 'unpacked and started' } else { 'did not reach the started state in 60 s' }) after $([int]((Get-Date) - $t).TotalSeconds) s"
}

# One install of [head]: 'installed', 'stopped' (tried again at once) or 'failed'.
function Install-Head([string]$head) {
    $t0 = Get-Date
    git -C $Checkout checkout -q --detach $head; if ($LASTEXITCODE -ne 0) { Say "$head could not be checked out in $Checkout"; return 'failed' }
    $dir = "$logs\$head"; New-Item -ItemType Directory -Force $dir | Out-Null
    Get-ChildItem $logs -Directory | Sort-Object LastWriteTime -Descending | Select-Object -Skip 10 | Remove-Item -Recurse -Force -ErrorAction SilentlyContinue
    $desktop = Desktop
    if (-not $desktop) { Say "${head}: no toolkit-desktop.exe; packageIde has not run in $Checkout"; return 'failed' }
    $step = 'build'
    $r = Step "$head build" "$($desktop.FullName) $gradle :ditto-ide-app:singleIde :ditto-ide-app:singleIdeNative --build-cache --no-configuration-cache" "$dir\build-$(Get-Date -Format HHmmss).log" 'Held' $head
    # Then the smoke, once no game runs; one her return or a game ends runs again.
    if ($r -eq 'ok') {
        $step = 'smoke'
        do {
            while (($why = Starts) -and -not $session.HasExited) { Share; $script:doing = "smoke of $head waits: $why"; Status $head; Start-Sleep 10 }
            $r = Step "$head smoke" "$($desktop.FullName) $gradle :ditto-ide-app:smokeIde --no-configuration-cache" "$dir\smoke-$(Get-Date -Format HHmmss).log" 'StartHeld' $head
        } while ($r -match '^stopped .*runs' -and -not $session.HasExited)
    }
    if ($r -eq 'ok') {
        $step = 'install'
        $r = Place-One "$Checkout\ditto-ide-app\build\package-native\ditto-ide.exe" 'ditto-ide.exe'
        if ($r -notlike 'failed*') { Set-Content $record "$head installed $(Get-Date -Format s) from $Checkout"; $r = 'ok' }
    }
    $seconds = [int]((Get-Date) - $t0).TotalSeconds
    if ($r -eq 'ok') { Say "$head installed | total $seconds s"; Warm $desktop; return 'installed' }
    if ($r -like 'stopped*') { Say "$head $step $r; tried again"; return 'stopped' }
    Say "$head $step $r after $seconds s, logs in $dir"
    'failed'
}

# A head counts as handled only once its build, smoke and install all succeeded. A failed head is tried again after 1,
# 2, 4, 8, then every 10 minutes for as long as it is dev's head; a new head replaces it at once.
$retry = @{ Head = ''; Count = 0; At = [datetime]::MinValue }
$waiting = ''
$alerted = ''
while (-not $session.HasExited) {
    Share
    if ($script:warm -and -not (Starts)) { Warm $script:warm }
    try { git -C $Checkout fetch -q origin dev 2>$null } catch { Say "fetch failed, trying again: $($_.Exception.Message)" }
    $dev = Short "$(git -C $Checkout rev-parse origin/dev)".Trim()
    $have = Installed
    if ($retry.Head -and $retry.Head -ne $dev) { Say "$($retry.Head) replaced by $dev after $($retry.Count) failed attempts"; $retry = @{ Head = ''; Count = 0; At = [datetime]::MinValue } }
    if ($dev -and $dev -ne $have) {
        $why = Held $true
        if (-not $why) { $why = Other $dev }
        # A new head is left 30 s to other builders, which look every 10 s, so two never start it at once.
        Status $dev
        if (-not $why -and ((Get-Date) - [datetime]$script:devSince[$dev]).TotalSeconds -lt 30) { $why = "$dev is new: other builders have 30 s to take it" }
        if ($why) { $script:doing = "waits: $why" }
        elseif ($retry.Head -eq $dev -and (Get-Date) -lt $retry.At) { $script:doing = "attempt $($retry.Count + 1) at $($retry.At.ToString('HH:mm:ss')) after $($retry.Count) failed" }
        else {
            # Changes only in docs/ or the backlog page's scripts since the installed head: marked current, not built.
            $files = if ($have) { @(git -C $Checkout diff --name-only $have $dev 2>$null) } else { @() }
            if ($have -and $LASTEXITCODE -eq 0 -and $files.Count -gt 0 -and -not @($files | Where-Object { $_ -notmatch '^(docs/|scripts/backlog-page)' }).Count) {
                Set-Content $record "$dev installed $(Get-Date -Format s) from $Checkout (only docs and backlog page since ${have}: not rebuilt, the exe is ${have}'s)"
                Say "$dev changes only docs/ or scripts/backlog-page since the installed ${have}: marked current, not built"
            } else {
                $attempt = if ($retry.Head -eq $dev) { $retry.Count + 1 } else { 1 }
                Say "$dev attempt $attempt"
                $outcome = Install-Head $dev
                if ($outcome -eq 'installed') { $retry = @{ Head = ''; Count = 0; At = [datetime]::MinValue } }
                elseif ($outcome -eq 'failed') {
                    $wait = [int][Math]::Min(10, [Math]::Pow(2, $attempt - 1))
                    $retry = @{ Head = $dev; Count = $attempt; At = (Get-Date).AddMinutes($wait) }
                    Say "$dev attempt $attempt failed; next attempt in $wait min while it is dev's head"
                }
            }
        }
        $have = Installed
        if ($dev -ne $have -and $script:devSince[$dev] -and ((Get-Date) - [datetime]$script:devSince[$dev]).TotalMinutes -ge $behindMinutes -and $alerted -ne $dev) {
            Say "BEHIND: dev $dev not installed after $behindMinutes min (installed $have): $script:doing"; $alerted = $dev
        }
    } else { $script:doing = 'idle' }
    # A wait is written once, not again while only its numbers change.
    if ($script:doing -match '^(waits|attempt)' -and ($script:doing -replace '\d+', '') -ne ($waiting -replace '\d+', '')) { Say $script:doing }
    $waiting = $script:doing
    Status $dev
    Start-Sleep 10
}
Say 'watcher exits: the Claude app ended'
