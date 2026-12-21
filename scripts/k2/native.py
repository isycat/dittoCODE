"""Fetch the host's pinned K2 native compiler into build. No system installation."""
import hashlib
from pathlib import Path
import platform
import subprocess
import tarfile
import zipfile

version = "2.5.0"
releases = {
    ("Windows", "amd64"): ("windows-x86_64", "71c27a707ee6b4ddf5aece9275b7817512bc0e84f18433dce9dbd2739b173c54"),
    ("Linux", "x86_64"): ("linux-x86_64", "ff0bcccc659b6dfd1ad7a8c9cef875271ebd1480c6a29b734cd5000e274b480d"),
    ("Darwin", "arm64"): ("macos-aarch64", "551cbc0aeb301e6028df703ad278678cd75d7c64eaace7465f2361dac820bee1"),
}
host = platform.system(), platform.machine().lower()
if host not in releases:
    raise SystemExit(f"No pinned K2 native image for {host}")
target, digest = releases[host]
build = Path(__file__).resolve().parents[2] / "build"
build.mkdir(exist_ok=True)
name = f"kotlin-compiler-graalvm-native-image-{target}-{version}"
archive = build / (name + (".zip" if host[0] == "Windows" else ".tar.gz"))
if not archive.exists():
    url = f"https://github.com/JetBrains/kotlin/releases/download/v{version}/{archive.name}"
    subprocess.run(["curl", "-fsSL", "--retry", "2", "-o", str(archive), url], check=True)
sha = hashlib.sha256()
with archive.open("rb") as stream:
    for chunk in iter(lambda: stream.read(1024 * 1024), b""):
        sha.update(chunk)
if sha.hexdigest() != digest:
    raise SystemExit("Native compiler digest mismatch")
out = build / "k2-native"
if host[0] == "Windows":
    with zipfile.ZipFile(archive) as package:
        package.extractall(out)
else:
    out.mkdir(exist_ok=True)
    subprocess.run(["tar", "-xzf", str(archive), "-C", str(out)], check=True)
print(out / name)
