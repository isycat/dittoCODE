# Trial on this branch alone: the processor time and first frame of two programs, in turn.
param([string]$a, [string]$b, [int]$runs = 12)
$files = @("README.md", (Get-ChildItem -Recurse -Filter *.md | Where-Object { $_.FullName -notmatch '\\(build|node_modules|target)\\' } | Sort-Object Length -Descending | Select-Object -First 1).FullName)
$env:JAVA_TOOL_OPTIONS = "-Dditto.ide.gradle.read=false"
foreach ($file in $files) {
    $got = @{ a = @(); b = @() }; $frame = @{ a = @(); b = @() }
    for ($i = 0; $i -le $runs; $i++) {
        foreach ($n in $(if ($i % 2) { "a", "b" } else { "b", "a" })) {
            $env:USERPROFILE = "$env:RUNNER_TEMP\home-$n"; New-Item -ItemType Directory -Force $env:USERPROFILE | Out-Null
            $exe = if ($n -eq "a") { $a } else { $b }
            $p = Start-Process -FilePath $exe -ArgumentList "--timed", "--quit-after", "6", "`"$((Resolve-Path $file).Path)`"" -PassThru -RedirectStandardError "$env:RUNNER_TEMP\err.txt" -RedirectStandardOutput "$env:RUNNER_TEMP\out.txt"
            $null = $p.Handle; $p.WaitForExit()
            if ($i -eq 0) { continue }
            $got[$n] += $p.TotalProcessorTime.TotalSeconds
            $m = [regex]::Match((Get-Content -Raw "$env:RUNNER_TEMP\out.txt", "$env:RUNNER_TEMP\err.txt") -join " ", "first frame composed (\d+) ms"); if ($m.Success) { $frame[$n] += [int]$m.Groups[1].Value }
        }
    }
    foreach ($n in "a", "b") {
        $s = $got[$n] | Sort-Object; $f = $frame[$n] | Sort-Object
        "BENCH $([IO.Path]::GetFileName($file)) $n cpu median {0:N2} min {1:N2} max {2:N2}; first frame median {3} min {4} max {5}; runs {6}" -f $s[[int]($s.Count / 2)], $s[0], $s[-1], $f[[int]($f.Count / 2)], $f[0], $f[-1], $s.Count
    }
}
