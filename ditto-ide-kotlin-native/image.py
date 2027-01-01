"""Compiles ditto-ide's Kotlin analysis with the Kotlin compiler to a native program, for the system this runs on:
build/program/analysis. 10 GB of free memory and that system's C compiler.

    ./gradlew :ditto-ide-kotlin-native:imageClassPath && ./gradlew --stop && python3 ditto-ide-kotlin-native/image.py [library] [quick | instrument]

With `inputs`, it compiles nothing and prints a hash of all an image is made of: the same hash, the same image. With `library`, the library dittoCODE carries instead (build/program/libditto-analysis.so), whose functions are
image/ditto/ide/image/AnalysisLibrary.java's. With `quick`, in half the time, slower code, to look at answers alone. With
`instrument`, the program writes a profile as it ends (-XX:ProfilesDumpFile=<file>); build/profile/*.iprof are what the
next image is made with.
"""
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import shutil
import subprocess
import sys

here = Path(__file__).resolve().parent
sys.dont_write_bytecode = True
sys.path.insert(0, str(here))
from graalvm import graalvm

image, work, out = here / "image", here / "build/image/work", here / "build/program"
MAIN = "ditto.ide.trial.MainKt"
quick, instrument, library = (word in sys.argv[1:] for word in ("quick", "instrument", "library"))


def run(program, *arguments):
    program = graal / "bin" / (program + (".cmd" if program == "native-image" else ".exe") if windows else program)
    # Its failure says enough: the command itself is mostly the class path.
    if subprocess.run(list(map(str, (program, *arguments))), cwd=work, env={**os.environ, "JAVA_HOME": str(graal)}).returncode:
        raise SystemExit(f"{program.name} failed")


def listed(name):
    return list(map(Path, (here / "build/image/lists" / name).read_text().splitlines()))


if "inputs" in sys.argv[1:]:
    made = hashlib.sha256()
    for file in (here / "image.py", here / "graalvm.py", *sorted(p for p in image.rglob("*") if p.is_file()), *sorted((here / "build/profile").glob("*.iprof")), *listed("classpath"), *listed("settings")):
        # A jar's name without its version: the next version of dittoCODE alone makes the same image.
        made.update(re.sub(r"-\d[^-]*(-SNAPSHOT)?\.jar$", ".jar", file.name).encode())
        made.update(hashlib.sha256(file.read_bytes()).digest())
    print(made.hexdigest())
    raise SystemExit
graal, windows = graalvm(), platform.system() == "Windows"

shutil.rmtree(work, ignore_errors=True)
(work / "classes").mkdir(parents=True)
# Gradle's Tooling API loads a build's own Gradle from its distribution as it runs, which only Java can: it stays there.
found = [jar for jar in listed("classpath") if not jar.name.startswith("gradle-tooling-api")]
# com.isycat:kotlin-compiler-multiplatform: what GraalVM has to know of the Kotlin compiler.
found += listed("settings")
classpath = os.pathsep.join(map(str, (work / "classes", *found)))
run("javac", "-proc:none", "-d", work / "classes", "--add-modules", "org.graalvm.nativeimage", "-cp", classpath, *sorted((image / "ditto").rglob("*.java")))
# ktlint's classes as ditto-ide links them to this compiler, which it does as it runs on Java. First on the class path.
(work / "linker").mkdir()
run("javac", "-d", work / "linker", image / "Linked.java")
(work / "manifest").write_text("Premain-Class: Linked\n")
run("jar", "--create", "--file", work / "linker.jar", "--manifest", work / "manifest", "-C", work / "linker", ".")
run("java", f"-javaagent:{work / 'linker.jar'}", "-cp", os.pathsep.join(map(str, (work / "linker.jar", *found))), "Linked", work / "classes",
    *(jar for jar in found if jar.name.startswith("ktlint-")))
options = [
    # Else a program that needs a JDK is made where this fails, and passes for the native one.
    "--no-fallback",
    "-march=compatibility", "-cp", classpath, "--features=ditto.ide.image.KtlintFeature", "-H:+UnlockExperimentalVMOptions", "-H:+AllowJRTFileSystem", "-H:+ReportExceptionStackTraces",
    # As the compiler's own library has it: what a garbage collection finds dead at once is most of what is made.
    "-R:MinHeapSize=1g", "-R:MaxNewSize=256m",
    # As much as the program gives Java.
    "-R:MaxHeapSize=2g",
]
kind = ["--pgo-instrument"] if instrument else ["-Ob"] if quick else ["-O2"]
profiles = sorted((here / "build/profile").glob("*.iprof")) if kind == ["-O2"] else []
for profile in profiles:
    # Without the call stacks sampled: the compiler calls itself hundreds of frames deep, inlining by them was still deciding
    # after 18 minutes, and with their inner frames alone GraalVM failed. The counts of calls and branches stay.
    recorded = json.loads(profile.read_text())
    recorded["samplingProfiles"] = []
    (work / profile.name).write_text(json.dumps(recorded, separators=(",", ":")))
if profiles:
    kind.append(f"--pgo={','.join(str(work / profile.name) for profile in profiles)}")
name = "ditto-analysis" if library else "analysis"
if instrument:
    name += "-instrumented"
# Java runs in the same process, and holds functions of the same names (the JNU_ ones of its own libjava). Linux would give
# the library whichever was loaded first, and Java's know nothing of the library's strings: it is bound to its own.
LIBRARY = ["--shared", *(["-H:NativeLinkerOption=-Wl,-Bsymbolic"] if sys.platform == "linux" else [])]
# From a file: native-image is a .cmd on Windows, whose command line has no room for the class path.
(work / "options").write_text("\n".join('"' + str(option).replace("\\", "\\\\") + '"' for option in (*options, *kind, *(LIBRARY if library else [MAIN]), "-o", name)))
run("native-image", f"@{work / 'options'}")
out.mkdir(exist_ok=True)
suffix = (".dll" if windows else ".dylib" if platform.system() == "Darwin" else ".so") if library else ".exe" if windows else ""
if library and not windows:
    # As the system names a library; GraalVM names it as it is told.
    (work / (name + suffix)).rename(work / f"lib{name}{suffix}")
    name = f"lib{name}"
shutil.copy2(work / (name + suffix), out / (name + suffix))
print(out / (name + suffix), f"{(out / (name + suffix)).stat().st_size / 1e6:.1f} MB")
