# Trial on this branch alone: a wholly clean build of Windows' program on a Linux machine, its compilers and libraries downloaded before.
set -e
I="-I .github/scripts/task-times.init.gradle -Pditto.windowsLink=true -Dditto.package.os=Windows $1"
./gradlew :ditto-ide-native:pinnedRust :ditto-commonmark:compileKotlinMingwX64 $I | tail -3
(cd ditto-ide-native/src/native && cargo fetch --locked)
./gradlew --stop
git clean -fdxq
S=$SECONDS
./gradlew :ditto-ide-app:singleIdeNative --no-build-cache $I
echo "CLEAN BUILD took $((SECONDS - S)) s ($1)"
