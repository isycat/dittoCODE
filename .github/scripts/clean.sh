# Trial on this branch alone: a wholly clean build of the program on a machine that has its compilers and libraries downloaded.
# "before": with the build scripts as they were before the change.
set -e
if [ "$1" = before ]; then
    git fetch -q --depth 1 origin d573ef7fb41bb39517c9563a5c91a87000197c52
    git checkout -q FETCH_HEAD -- ditto-ide-native ditto-ide-program-library build.gradle.kts
fi
I="-I .github/scripts/task-times.init.gradle"
./gradlew :ditto-ide-native:pinnedRust :ditto-commonmark:compileKotlinMingwX64 $I | tail -3
(cd ditto-ide-native/src/native && cargo fetch --locked)
./gradlew :ditto-ide-app:runtimeJars $I | tail -3
./gradlew :ditto-ide-app:singleIdeNative $I --dry-run | tail -3
./gradlew --stop
git clean -fdxq
S=$SECONDS
./gradlew :ditto-ide-app:singleIdeNative --no-build-cache $I
echo "CLEAN BUILD took $((SECONDS - S)) s (${1:-now})"
