# Starts one exe many times and says which starts did not answer; a minidump of each such start is kept.
param([string]$Side='new',[int]$Times=12,[string]$Files,[string]$Tag='hang',[int]$Cpu=25,[int]$Limit=100,[int]$Stay=700,[string]$Watcher="D:\w\dittoCODE\scripts\install-watcher.cs",[switch]$There)
$ErrorActionPreference='Stop'; $root=$PSScriptRoot; $h="$root\home-$Side"; $out="$root\out\$Tag-$Side"
if(-not $There){ New-Item -ItemType Directory -Force $out|Out-Null
 $set=@{ USERPROFILE=$h; HOME=$h; HOMEDRIVE='D:'; HOMEPATH=$h.Substring(2); APPDATA="$h\AppData\Roaming"; LOCALAPPDATA="$h\AppData\Local"; TEMP="$root\temp-$Side"; TMP="$root\temp-$Side"; JAVA_TOOL_OPTIONS="-Duser.home=$h"; KONAN_DATA_DIR="$root\konan"; CARGO_HOME="$root\cargo"; RUSTUP_HOME="$root\rustup"; GRADLE_USER_HOME="$h\.gradle"; GRADLE_RO_DEP_CACHE="$env:USERPROFILE\.gradle\caches" }
 foreach($k in $set.Keys){[Environment]::SetEnvironmentVariable($k,$set[$k])}
 $c="& '$PSCommandPath' -There -Side $Side -Times $Times -Files '$Files' -Tag '$Tag' -Cpu $Cpu -Stay $Stay -Watcher '$Watcher'"
 $p=Start-Process "$root\toolkit-desktop.exe" -ArgumentList 'powershell.exe','-NoProfile','-ExecutionPolicy','Bypass','-Command',"`"$c`"" -WorkingDirectory $root -PassThru -WindowStyle Hidden -RedirectStandardOutput "$out\out.txt" -RedirectStandardError "$out\err.txt"
 if(-not $p.WaitForExit($Limit*1000)){"not done after $Limit s"; Stop-Process -Id $p.Id -Force}
 Get-Content "$out\out.txt","$out\err.txt"; return }
Add-Type -Path $Watcher; [JobHost]::Enter(6GB,$Cpu,"$out\job.log")
Add-Type -Path "$root\Check.cs","$root\Stuck.cs" -ReferencedAssemblies System.Drawing; [void][Win]::SetProcessDpiAwarenessContext([IntPtr](-4))
foreach($i in 1..$Times){
 $s=New-Object Diagnostics.ProcessStartInfo "$root\$Side\ditto-ide.exe",$Files; $s.UseShellExecute=$false; $s.WorkingDirectory=$root
 $w=[Diagnostics.Stopwatch]::StartNew(); $l=[Diagnostics.Process]::Start($s); $p=[Win]::Child($l.Id,10000); if(-not $p){"$i no program";continue}
 $win=-1; while($w.ElapsedMilliseconds -lt 8000 -and -not $p.HasExited){ [Win]::H=[Win]::Of($p); if([Win]::H -ne [IntPtr]::Zero){$win=$w.ElapsedMilliseconds;break}; Start-Sleep -Milliseconds 5 }
 $worst=0; $bad=$false
 while($win -ge 0 -and $w.ElapsedMilliseconds -lt $win+$Stay){ $t=$w.ElapsedMilliseconds; $ok=[Win]::Answers(); $d=$w.ElapsedMilliseconds-$t; if($d -gt $worst){$worst=$d}; if(-not $ok){$bad=$true;break}; Start-Sleep -Milliseconds 15 }
 if($bad -or $win -lt 0){ "$i HUNG window $win after $worst ms, exited $($p.HasExited)"; [Stuck]::Record("start $i no answer",$p,$l,[Win]::H,$out); $t=0; while($t -lt 6 -and -not [Win]::Answers()){$t++}; "   answers again: $([Win]::Answers()) at $($w.ElapsedMilliseconds) ms"; [Stuck]::Record("start $i later",$p,$l,[Win]::H,$out) }
 [Win]::Close(); if($p.WaitForExit(8000)){"$i ok window $win ms, slowest answer $worst ms, exit $($p.ExitCode)"}else{"$i did not close; killed"; [Stuck]::Record("start $i did not close",$p,$l,[Win]::H,$out); Stop-Process -Id $p.Id -Force}
}
