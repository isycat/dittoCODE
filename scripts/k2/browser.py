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
(out / "jars.json").write_text(json.dumps(sorted(file.name for file in libs.glob("*.jar"))))
print(out)
