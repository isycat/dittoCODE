"""Asks the analysis on Java and the native program (image.py) the same questions of the same files, and compares the replies
byte for byte:

    python3 ditto-ide-kotlin-native/compare.py model <directory>    reads the Gradle build the files are of, once
    python3 ditto-ide-kotlin-native/compare.py [<file>...]          those files, else compare-files.txt's

JAVA_HOME is the JDK the code is analysed with. GraalVM's own is out of reach meanwhile, as on every other machine.
"""
from concurrent.futures import ThreadPoolExecutor
import os
from pathlib import Path
import platform
import subprocess
import sys

here = Path(__file__).resolve().parent
sys.dont_write_bytecode = True
sys.path.insert(0, str(here))
from graalvm import graalvm

jdk, suffix = Path(os.environ["JAVA_HOME"]), ".exe" if platform.system() == "Windows" else ""
# In the environment: a Windows command line has no room for the class path.
environment = {**os.environ, "TRIAL_JDK": str(jdk), "CLASSPATH": os.pathsep.join((here / "build/image/classpath").read_text().splitlines())}
environment.setdefault("TRIAL_PLACES", "8")
java, native = [jdk / f"bin/java{suffix}", "-Xmx2g", "ditto.ide.trial.MainKt"], [here / f"build/program/analysis{suffix}"]
if sys.argv[1:2] == ["model"]:
    raise SystemExit(subprocess.run([*map(str, java), *sys.argv[1:]], env=environment).returncode)
files = [str(Path(file).resolve()) for file in sys.argv[1:]] or [str(here.parent / line) for line in (here / "compare-files.txt").read_text().splitlines()]


def ask(program, some):
    ran = subprocess.run([*map(str, program), "check", "-", *some], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, env=environment, check=True)
    return [line.split("\t") for line in ran.stdout.decode("utf-8", "replace").splitlines()]


# Files of a directory together, as they share an environment; two programs at once.
batches = [files[at:at + 8] for at in range(0, len(files), 8)]
with ThreadPoolExecutor(2) as both:
    wanted = [line for lines in both.map(lambda some: ask(java, some), batches) for line in lines]
    modules = graalvm() / "lib/modules"
    away = modules.rename(modules.with_name("modules.away"))
    try:
        given = [line for lines in both.map(lambda some: ask(native, some), batches) for line in lines]
    finally:
        away.rename(modules)
differ = [(a, b) for a, b in zip(wanted, given) if a[:4] != b[:4]]
failed = [b for b in given if b[1] == "failed"]
print(f"{len(files)} files: {len(wanted)} replies on Java, {len(given)} natively, {len(differ)} differ, {len(failed)} failed natively;"
      f" {sum(int(a[4]) for a in wanted) / 1000:.0f} s on Java, {sum(int(b[4]) for b in given) / 1000:.0f} s natively")
for a, b in differ[:20]:
    print("  Java  ", *a, "\n  native", *b)
for one in failed[:10]:
    print("  failed", *one)
raise SystemExit(bool(differ or failed or len(wanted) != len(given)))
