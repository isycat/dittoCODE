#!/bin/bash
# Builds dittoCODE's Windows program (ditto-ide.exe) in a Linux cloud container, as one file, and stages it for the local machine in
# parts under 25 MB (the copy tool's limit) with a manifest of SHA-256 sums: /mnt/project-files/ditto-ide-win/<commit>/.
# The PC joins the parts (copy /b), checks the sums, trains the class cache and smoke-tests it (the JVM that does is Windows'),
# then installs it. Nothing is built on the local machine; the class cache is the one thing made there.
#
# Needs, once per container: the K/N setup (scripts in the engine repository's cloud-native-setup.sh), the cloud environment's
# network allowing download-cdn.jetbrains.com (the mingw toolchain). The Windows DLL's link takes a 5 GB compiler heap: it
# runs as its own process (kotlin.native.disableCompilerDaemon) which ends with the link, and Gradle's own heap is 1 GB.
set -euo pipefail
cd "$(dirname "$0")/.."
commit=$(git rev-parse --short=8 HEAD)
stage=/mnt/project-files/ditto-ide-win/$commit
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
