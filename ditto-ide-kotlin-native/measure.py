"""Times a start with a Kotlin file, edits in it and its use counts, on Java as the program ships it (the pinned Java 25, its
options, a class cache trained on a start with CodeView.kt) and natively, in turns:

    pip install psutil && python3 ditto-ide-kotlin-native/measure.py <runs> <file>

JAVA_HOME is the JDK the code is analysed with. Memory is what is the process' own, in MB.
"""
import os
from pathlib import Path
import platform
import statistics
import subprocess
import sys
import time

import psutil

here = Path(__file__).resolve().parent
sys.dont_write_bytecode = True
sys.path.insert(0, str(here))
from graalvm import tool

windows, linux = platform.system() == "Windows", platform.system() == "Linux"
JAVA = "https://github.com/adoptium/temurin25-binaries/releases/download/jdk-25.0.5%2B8/OpenJDK25U-jdk_"
JAVAS = {
    "Linux": ("x64_linux_hotspot_25.0.5_8.tar.gz", "68982529869257d0ee6b824ec5aa270ff8b118bb438670da0b97ebdab178d7fb"),
    "Windows": ("x64_windows_hotspot_25.0.5_8.zip", "636bdc13dc649ddc7d5921c5c7d23cca6e44fd19d662b45cc9c02135a6c96c42"),
}
name, digest = JAVAS[platform.system()]
java = tool("java", JAVA + name, digest) / ("bin/java.exe" if windows else "bin/java")
suffix = ".exe" if windows else ""
MAIN = "ditto.ide.trial.MainKt"
# ideJavaOptions of ditto-ide-app/build.gradle.kts, less those of its window.
options = ["-Xmx2g", "-XX:InitialHeapSize=1g", "-XX:MinHeapSize=64m", "-XX:+UseG1GC", "-XX:G1PeriodicGCInterval=5000",
           "-XX:MinHeapFreeRatio=5", "-XX:MaxHeapFreeRatio=10", "-XX:+UseCompactObjectHeaders", "-XX:+UnlockDiagnosticVMOptions",
           "-XX:ArchiveRelocationMode=0", *(["-XX:+UnlockExperimentalVMOptions", "-XX:TrimNativeHeapInterval=5000"] if linux else [])]
# Named in the environment: a Windows command line has no room for the class path.
environment = {k: v for k, v in os.environ.items() if k not in ("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS")}
environment.update(TRIAL_JDK=os.environ["JAVA_HOME"], CLASSPATH=os.pathsep.join((here / "build/image/lists/classpath").read_text().splitlines()))
cache = here / "build/analysis.aot"
programs = {"Java": [java, *options, f"-XX:AOTCache={cache}", MAIN], "native": [here / f"build/program/analysis{suffix}"]}
runs, file = int(sys.argv[1]), str(Path(sys.argv[2]).resolve())


def bench(program, hints):
    """Each step's name, its time in ms (the first's from the process' start) and the process' own memory after it."""
    start = time.perf_counter()
    process = subprocess.Popen([*map(str, program), "bench", file, "5"], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, env={**environment, "TRIAL_HINTS": str(hints)}, text=True)
    own, found = psutil.Process(process.pid), []
    for line in process.stdout:
        what, took, *_ = line.rstrip("\n").split("\t")
        at = (time.perf_counter() - start) * 1000
        found.append((what, at if what.startswith("first") else float(took), own.memory_full_info().uss / 1e6 if process.poll() is None else 0))
    assert process.wait() == 0, program
    return found


if not cache.exists():
    trained = here.parent / "ditto-ide/src/commonMain/kotlin/ditto/ide/code/CodeView.kt"
    subprocess.run([*map(str, (java, *options, f"-XX:AOTCacheOutput={cache}", MAIN)), "bench", str(trained), "2"], env=environment, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True)
print(f"class cache {cache.stat().st_size / 1e6:.0f} MB, native program {programs['native'][0].stat().st_size / 1e6:.0f} MB")
results = {kind: [] for kind in programs}
for _ in range(runs):
    for kind, program in programs.items():
        results[kind].append(bench(program, here / f"build/hints-{kind}.txt"))
    java_hints, native_hints = ((here / f"build/hints-{kind}.txt").read_text(encoding="utf-8").splitlines() for kind in programs)
    if java_hints != native_hints:
        print("HINTS DIFFER", *[line for line in java_hints if line not in native_hints][:12], "--", *[line for line in native_hints if line not in java_hints][:12], sep="\n  ")
print(f"{'':44}" + "".join(f"{kind + ' ms':>12}{'own MB':>9}" for kind in programs))
for step in range(len(results["Java"][0])):
    row = f"{results['Java'][0][step][0]:44}"
    for kind in programs:
        row += "".join(f"{statistics.median(run[step][of] for run in results[kind]):{width}.0f}" for of, width in ((1, 12), (2, 9)))
    print(row)
for kind in programs:
    print(kind, sorted({run[1][0] for run in results[kind]}), [[round(step[1]) for step in run] for run in results[kind]])
if any([s[0] for s in results["Java"][0]] != [s[0] for s in run] for kind in programs for run in results[kind]):
    print("THE ANSWERS DIFFER", [[s[0] for s in results[kind][0]] for kind in programs])
