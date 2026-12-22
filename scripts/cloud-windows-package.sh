#!/bin/bash
# Builds dittoCODE's Windows program (ditto-ide.exe) in a Linux cloud container, as one file, and stages it for the local machine in
# parts under 25 MB with a manifest of SHA-256 sums: ${OUT_DIR:-build/ditto-ide-win}/<commit>/.
# The PC joins the parts (copy /b), checks the sums, smoke-tests it and installs it. Nothing is built on the local machine but
# the class cache (ditto-ide.aot), which only Windows' JVM makes: the first exe makes it there from its unpacked app
# directory, and this script, run again on the same build with -Pditto.classCache=<file>, packs it in.
#
# Needs, once per container: the K/N setup (scripts in the engine repository's cloud-native-setup.sh), the cloud environment's
# network allowing download-cdn.jetbrains.com (the mingw toolchain). The Windows DLL's link takes a 5 GB compiler heap: it
# runs as its own process (kotlin.native.disableCompilerDaemon) which ends with the link, and Gradle's own heap is 1 GB.
set -euo pipefail
cd "$(dirname "$0")/.."
commit=$(git rev-parse --short=8 HEAD)
stage=${OUT_DIR:-build/ditto-ide-win}/$commit
./gradlew --no-configuration-cache \
  -Dditto.package.os=Windows -Pditto.windowsLink=true \
  -Pkotlin.native.disableCompilerDaemon=true "-Pkotlin.native.jvmArgs=-Xmx5g -XX:MaxMetaspaceSize=1g" \
  "-Dorg.gradle.jvmargs=-Xmx1g -XX:MaxMetaspaceSize=1g" \
  :ditto-ide-app:singleIdeNative "$@"
exe=ditto-ide-app/build/package-native/ditto-ide.exe
file "$exe" | grep -q "PE32+" || { echo "not a Windows program: $exe"; exit 1; }
rm -rf "$stage"; mkdir -p "$stage"
split -b 24M -d -a 2 "$exe" "$stage/ditto-ide.exe.part"
( cd "$stage" && sha256sum ditto-ide.exe.part* > parts.sha256 )
sha256sum "$exe" | sed "s|  .*|  ditto-ide.exe|" > "$stage/exe.sha256"
echo "$commit" > "$stage/commit.txt"
echo "staged $(ls "$stage" | wc -l) files for $commit in $stage ($(du -sh "$stage" | cut -f1))"
