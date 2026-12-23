"""Puts dittoCODE's page (ditto-ide-program's `webApp`, build/web) on Firebase Hosting.

    python scripts/page-deploy.py <directory> <Google Cloud project> <Hosting site>

It goes through Hosting's API as the account signed in to gcloud, which only hands over an access token: none is written
anywhere. The page is asked about on every load, so a deploy shows at once and what is unchanged is not fetched again.
"""
from concurrent.futures import ThreadPoolExecutor
import gzip
import hashlib
import json
from pathlib import Path
import subprocess
import sys
import urllib.request

API = "https://firebasehosting.googleapis.com/v1beta1"

SERVED_AS = {"headers": [
    {"glob": "**", "headers": {
        "Cache-Control": "no-cache",
        "X-Robots-Tag": "noindex, nofollow",
    }},
    {"glob": "**/*.wasm", "headers": {"Content-Type": "application/wasm"}},
    {"glob": "**/*.mjs", "headers": {"Content-Type": "text/javascript"}},
    {"glob": "licences/**", "headers": {"Content-Type": "text/plain; charset=utf-8"}},
]}


def deploy(directory, project, site):
    token = subprocess.run("gcloud auth print-access-token", shell=True, check=True, capture_output=True, text=True).stdout.strip()

    def call(method, url, body=None, raw=None):
        data = raw if raw is not None else json.dumps(body or {}).encode()
        request = urllib.request.Request(url, data=data, method=method, headers={
            "Authorization": f"Bearer {token}", "x-goog-user-project": project,
            "Content-Type": "application/octet-stream" if raw is not None else "application/json"})
        with urllib.request.urlopen(request, timeout=600) as response:
            answer = response.read()
        return json.loads(answer) if answer.strip().startswith(b"{") else {}

    # Hosting takes each file gzipped, named by the hash of those bytes, and asks only for those it does not hold.
    base = Path(directory)
    with ThreadPoolExecutor() as pool:
        paths = [file for file in base.rglob("*") if file.is_file()]
        zipped = list(pool.map(lambda file: gzip.compress(file.read_bytes(), 9, mtime=0), paths))
    held = {hashlib.sha256(data).hexdigest(): data for data in zipped}
    files = {"/" + file.relative_to(base).as_posix(): hashlib.sha256(data).hexdigest() for file, data in zip(paths, zipped)}
    if "/index.html" not in files:
        raise SystemExit(f"{base} is no page")
    version = call("POST", f"{API}/sites/{site}/versions", {"config": SERVED_AS})["name"]
    asked = call("POST", f"{API}/{version}:populateFiles", {"files": files})
    wanted = asked.get("uploadRequiredHashes", [])
    with ThreadPoolExecutor(8) as pool:
        list(pool.map(lambda name: call("POST", f"{asked['uploadUrl']}/{name}", raw=held[name]), wanted))
    call("PATCH", f"{API}/{version}?update_mask=status", {"status": "FINALIZED"})
    call("POST", f"{API}/sites/{site}/releases?versionName={version}")
    print(f"Deployed {len(files)} files ({len(wanted)} new, {sum(map(len, held.values())) / 1e6:.0f} MB in all): https://{site}.web.app")


if len(sys.argv) != 4:
    raise SystemExit(__doc__)
deploy(*sys.argv[1:])
