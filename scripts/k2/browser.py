"""Stage local K2 assets after :ditto-ide:browserK2. No source upload or runtime CDN."""
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import tarfile

root = Path(__file__).resolve().parents[2]
libs = root / "ditto-ide/build/browser-k2-libs"
out = root / "build/browser-k2"
archive = root / "build/k2-jdk.tar.bz2"
url = "https://repo.prefix.dev/emscripten-forge-4x/emscripten-wasm32/openjdk21-21.0.10-h6887a1b_1.tar.bz2"
digest = "765a6267cc29e3d5e5256c6cbba57d4489df72ef51e175c4ce8eab7d925c864c"

if not (libs / "stdlib.klib").is_file():
    raise SystemExit("Run :ditto-ide:browserK2 first")
out.mkdir(parents=True, exist_ok=True)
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
for file in libs.iterdir():
    shutil.copyfile(file, out / file.name)
shutil.copyfile(Path(__file__).with_name("browser.js"), out / "browser.js")
(out / "jars.json").write_text(json.dumps(sorted(file.name for file in libs.glob("*.jar"))))
print(out)
