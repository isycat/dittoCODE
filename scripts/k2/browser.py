"""Stage local K2 assets after :ditto-ide:browserK2. No source upload or runtime CDN.

    python browser.py [<directory with the jars and stdlib.klib> <directory to stage them in>]
"""
import gzip
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
import tempfile

root = Path(__file__).resolve().parents[2]
libs, out = map(Path, sys.argv[1:] or (root / "ditto-ide/build/browser-k2-libs", root / "build/browser-k2"))
archive = out.with_name("k2-jdk.tar.bz2")
url = "https://repo.prefix.dev/emscripten-forge-4x/emscripten-wasm32/openjdk21-21.0.10-h6887a1b_1.tar.bz2"
digest = "765a6267cc29e3d5e5256c6cbba57d4489df72ef51e175c4ce8eab7d925c864c"

# What the compiler loads classes from, found with -XX:DumpLoadedClassList. Of java.desktop it needs javax.swing.Icon.
MODULES = "java.base,java.desktop,java.logging,java.management,jdk.management,jdk.unsupported,jdk.zipfs"


def tool(name):
    """A tool of the JDK 21 the build uses: JAVA_HOME's, or the one on the PATH."""
    home = os.environ.get("JAVA_HOME")
    return shutil.which(name, path=str(Path(home) / "bin")) if home else shutil.which(name)


def trim():
    """Leaves in the runtime's class library only the modules the compiler uses: under half the download."""
    listing, data = out / "openjdk21-jre.json", out / "openjdk21-jre.data.gz"
    index, held = json.loads(listing.read_text()), gzip.decompress(data.read_bytes())
    packed, files = bytearray(), []
    with tempfile.TemporaryDirectory() as scratch:
        scratch = Path(scratch)
        for file in index["files"]:
            content = held[file["o"]:file["o"] + file["s"]]
            if file["p"].startswith(("lib/fonts/", "lib/ct.sym")):
                continue
            if file["p"] == "lib/modules":
                (scratch / "modules").write_bytes(content)
                subprocess.run([tool("jimage"), "extract", "--dir", str(scratch / "classes"), str(scratch / "modules")], check=True)
                # The classes jlink would generate are in this image already.
                subprocess.run([tool("jlink"), "--module-path", str(scratch / "classes"), "--add-modules", MODULES,
                                "--disable-plugin", "generate-jli-classes", "--compress=zip-6", "--output", str(scratch / "image")], check=True)
                content = (scratch / "image/lib/modules").read_bytes()
            files.append({**file, "o": len(packed), "s": len(content)})
            packed += content
    listing.write_text(json.dumps({**index, "size": len(packed), "files": files}))
    data.write_bytes(gzip.compress(bytes(packed), 9, mtime=0))


def classes_loaded(jars):
    """The compiler's classes in the order this JVM loads them for a check, a completion and a description."""
    source = [["Main.kt", "package p\nfun twice(n: Int) = n * 2\nval all = listOf(twice(1)).fi"]]
    word = source[0][1].rindex("fi")
    requests = [["check", source], ["complete", source, 0, word, word + 2], ["describe", source, 0, source[0][1].rindex("twice")]]
    with tempfile.TemporaryDirectory() as scratch:
        loaded = Path(scratch) / "loaded"
        answers = subprocess.run(
            [tool("java"), "-Xshare:off", f"-XX:DumpLoadedClassList={loaded}", "-Djava.awt.headless=true",
             "-cp", os.pathsep.join(str(libs / jar) for jar in jars), "ditto.ide.code.kotlin.BrowserK2", str(libs / "stdlib.klib")],
            input="".join(json.dumps(request) + "\n" for request in requests), stdout=subprocess.PIPE, text=True, check=True, timeout=120).stdout
        if '"filter"' not in answers:
            raise SystemExit(f"The compiler did not answer as it should: {answers[:500]}")
        names = [line.split()[0].replace("/", ".") for line in loaded.read_text().splitlines() if line[:1] not in "#@"]
    # The JDK's own come from its image, and those made as the program runs are nowhere to be read.
    return [name for name in dict.fromkeys(names) if not name.startswith(("java.", "javax.", "jdk.", "sun.")) and "$$Lambda" not in name]


if not (libs / "stdlib.klib").is_file():
    raise SystemExit(f"{libs} has no stdlib.klib: run :ditto-ide:browserK2 first")
shutil.rmtree(out, ignore_errors=True)
out.mkdir(parents=True)
if not archive.exists():
    subprocess.run(["curl", "-fsSL", "--retry", "2", "-o", str(archive), url], check=True)
with archive.open("rb") as stream:
    if hashlib.file_digest(stream, "sha256").hexdigest() != digest:
        raise SystemExit("OpenJDK Wasm digest mismatch")
with tarfile.open(archive) as package:
    for name in ("openjdk21-web.js", "openjdk21.js", "openjdk21.wasm", "openjdk21-jre.json", "openjdk21-jre.data.gz"):
        with package.extractfile("share/openjdk21-wasm/" + name) as src, (out / name).open("wb") as dst:
            shutil.copyfileobj(src, dst)
    # Its licences, and the recipe and patches it was built with: what sharing it asks for.
    for entry in package.getmembers():
        for held, name in (("info/licenses/", "licences/openjdk/"), ("info/recipe/", "licences/openjdk/source/")):
            if entry.isfile() and entry.name.startswith(held) and ".." not in Path(entry.name).parts:
                target = out / name / entry.name.removeprefix(held)
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(package.extractfile(entry).read())
trim()
for file in libs.iterdir():
    shutil.copyfile(file, out / file.name)
shutil.copyfile(Path(__file__).with_name("browser.js"), out / "browser.js")
jars = sorted(file.name for file in libs.glob("*.jar"))
(out / "jars.json").write_text(json.dumps(jars))
(out / "classes.txt").write_text("\n".join(classes_loaded(jars)))
print(out)
