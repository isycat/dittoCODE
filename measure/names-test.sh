# The names tool against the debugger: every place in ditto-ide.dll that cdb finds on a stack has to be among those the tool names.
set -u; root=$PWD; mkdir c; cp measure/check/* c/; mv exe-new c/new; cd c; mkdir -p home-new temp-new work-new/docs; printf '# Page\n' > work-new/docs/Page.md
for f in desktop.c desktop.h; do curl -sSfO https://raw.githubusercontent.com/isycat/ditto-editor-module-host/dev/toolkit-single-native/src/native/$f; done
gcc -municode -O2 desktop.c -o toolkit-desktop.exe -luser32 -ladvapi32 || exit 1
python "$root/measure/hold.py" 5 & powershell.exe -NoProfile -ExecutionPolicy Bypass -File starts.ps1 -Side new -Times 1 -Files 'work-new\docs\Page.md' -Watcher "$(cygpath -w "$root/scripts/install-watcher.cs")" | grep -a "STUCK\|start 1"
d=out/starts-new/stuck-1-program.dmp; dll=$(ls new/apps/*/ditto-ide.dll); python names.py $d "$dll" > named.txt
"/c/Program Files (x86)/Windows Kits/10/Debuggers/x64/cdb.exe" -z "$(cygpath -w $d)" -c 'lm m ditto_ide; ~*kn 60; qd' < /dev/null > cdb.txt 2>&1
python - <<'P'
import re
t = open("cdb.txt", errors="replace").read().replace("`", ""); base = int(re.search(r"^([0-9a-f]{16}) [0-9a-f]{16}\s+ditto_ide\s", t, re.M)[1], 16)
seen = set(); 
for l in t.splitlines():
    m = re.match(r"\s*[0-9a-f]+ [0-9a-f]{16} ([0-9a-f]{16})\s", l)
    if m and base <= int(m[1], 16) < base + (60 << 20): seen.add(int(m[1], 16) - base)
named = {int(m, 16) for m in re.findall(r"^  ([0-9a-f]+) ", open("named.txt").read(), re.M)}
print("the debugger's places in the library", len(seen), "named by the tool", len(seen & named), "the tool's in all", len(named), "missing", [hex(x) for x in seen - named][:10])
P
head -90 named.txt | cut -c1-220; grep -c "^thread" named.txt
