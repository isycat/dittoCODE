# Trial on this branch alone: a wholly clean build of Windows' program on a Linux machine, its compilers and libraries downloaded before.
set -e
if [ "$1" = before ]; then
    git fetch -q --depth 1 origin d573ef7fb41bb39517c9563a5c91a87000197c52 2>/dev/null || git fetch -q --depth 1 origin dev
    git checkout -q FETCH_HEAD -- ditto-ide-native ditto-ide-program-library build.gradle.kts; git log --oneline -1 FETCH_HEAD; shift; W=before
fi
I="-I .github/scripts/task-times.init.gradle -Pditto.windowsLink=true -Dditto.package.os=Windows $1"
./gradlew :ditto-ide-native:pinnedRust :ditto-commonmark:compileKotlinMingwX64 $I | tail -3
(cd ditto-ide-native/src/native && cargo fetch --locked)
# Every library resolved and downloaded: the build is what is timed.
./gradlew :ditto-ide-app:runtimeJars $I | tail -3
./gradlew :ditto-ide-app:singleIdeNative $I --dry-run | tail -3
./gradlew --stop
git clean -fdxq
S=$SECONDS
./gradlew :ditto-ide-app:singleIdeNative --no-build-cache $I
echo "CLEAN BUILD took $((SECONDS - S)) s (${W:-now} $1)"
