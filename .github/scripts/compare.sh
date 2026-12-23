# Trial on this branch alone: the program as it is built (a) against one whose link leaves out the named phases (b).
set -e
g() { ./gradlew :ditto-ide-app:singleIdeNative -I .github/scripts/task-times.init.gradle "$@"; }
made=ditto-ide-app/build/package-native/ditto-ide.exe
g; cp $made a.exe
g -Dtrial.leaveOut="$1"; cp $made b.exe
ls -l a.exe b.exe
powershell -ExecutionPolicy Bypass -File .github/scripts/bench.ps1 ./a.exe ./b.exe
