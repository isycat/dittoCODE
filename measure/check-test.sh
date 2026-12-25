# The PC's check scripts against a program held on purpose: what they record has to name the window and hold every thread's stack.
set -u; root=$PWD; mkdir c; cp measure/check/* c/; mv exe-new c/new; cd c; mkdir -p home-new temp-new work-new/docs; printf '# Page\n\nSome **bold** text.\n' > work-new/docs/Page.md
for f in desktop.c desktop.h; do curl -sSfO https://raw.githubusercontent.com/isycat/ditto-editor-module-host/dev/toolkit-single-native/src/native/$f; done
gcc -municode -O2 desktop.c -o toolkit-desktop.exe -luser32 -ladvapi32 || exit 1
W=$(cygpath -w "$root/scripts/install-watcher.cs"); ps() { powershell.exe -NoProfile -ExecutionPolicy Bypass -File "$@" 2>&1 | tr -d '\r' | cut -c1-600; }
check() { ps check.ps1 -Exe "$(cygpath -w "$PWD/new/ditto-ide.exe")" -Files 'work-new\docs work-new\docs\Page.md' -Side new -NoPause -Cpu 90 -Gb 6 -Watcher "$W" "$@"; }
held() { python "$root/measure/hold.py" "$1" & }
shots=$'wait 3000\nshot a\nwait 3000\nshot b\nwait 3000\nshot c\nwait 3000\nshot d\nwait 3000\nshot e'
echo "##### untouched"; check -Name plain -Steps $'wait 9000\nshot a' -Limit 90
echo "##### silent as the check looks"; held 1.2; check -Name start -Steps 'wait 1000' -Limit 120
echo "##### silent during a wait, then asked to close"; held 6; check -Name waits -Steps 'wait 25000' -Limit 120
echo "##### silent while pictures are taken"; held 7; check -Name shots -Steps "$shots" -Limit 90
echo "##### hang.ps1"; held 3; ps hang.ps1 -Side new -Times 2 -Stay 5000 -Cpu 90 -Files 'work-new\docs\Page.md' -Watcher "$W"
echo "##### starts.ps1"; held 5; ps starts.ps1 -Side new -Times 1 -Files 'work-new\docs\Page.md' -Watcher "$W"
echo "##### names in the program"; find . -iname "ditto*ide*.dll" | while read -r d; do ls -l "$d"; objdump -t "$d" | wc -l; objdump -h "$d" | grep -c debug; done
echo "##### the dumps"; cdb="/c/Program Files (x86)/Windows Kits/10/Debuggers/x64/cdb.exe"; find out -name 'stuck-1-program.dmp' | sort | while read -r d; do echo "=== $d $(stat -c %s "$d")"; "$cdb" -z "$(cygpath -w "$d")" -c '.lines -d; ~; ~0s; kn 12; qd' < /dev/null 2>&1 | grep -v NatVis | head -400 | awk '/^ *[.#]? *[0-9]+ +Id:/{n++} {l[NR]=$0} END{print "threads in the dump: " n; for(i=NR-16;i<=NR;i++)print l[i]}' | cut -c1-200; done
echo "##### left over"; tasklist | grep -i ditto; find . -newer toolkit-desktop.exe -path '*AppData*' -type f | head; ls out/*
