# Trial on this branch alone: a wholly clean build of the program on a machine that has its compilers and libraries downloaded.
set -e
I="-I .github/scripts/task-times.init.gradle $1"
./gradlew :ditto-ide-native:pinnedRust :ditto-commonmark:compileKotlinMingwX64 :ditto-ide-app:packagingToolJars $I > /dev/null 2>&1 || ./gradlew :ditto-ide-native:pinnedRust :ditto-commonmark:compileKotlinMingwX64 $I | tail -3
(cd ditto-ide-native/src/native && cargo fetch --locked)
./gradlew --stop
git clean -fdxq -e a.exe; ls -d */build 2>/dev/null || true
while sleep 20; do powershell -Command "\$o = Get-CimInstance Win32_OperatingSystem; 'MEMORY free {0:N0} MB, commit free {1:N0} MB; ' -f (\$o.FreePhysicalMemory/1KB), (\$o.FreeVirtualMemory/1KB) + ((Get-Process | Sort-Object WorkingSet64 -Descending | Select-Object -First 5 | ForEach-Object { '{0} {1:N0}' -f \$_.Name, (\$_.WorkingSet64/1MB) }) -join ', ')"; done & W=$!
S=$SECONDS
./gradlew :ditto-ide-app:singleIdeNative --no-build-cache $I
echo "CLEAN BUILD took $((SECONDS - S)) s ($1)"
kill $W
