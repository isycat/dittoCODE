#!/usr/bin/env python3
"""All-or-nothing publishing: the checks the Publish workflow runs around the upload (docs/HANDOVER.md, section 5).

  expected <expected-file> <manifest>     the build's publications are exactly the ones the repository promises
  absent   <manifest> <repo-url>          no promised artifact has the version yet (the repository refuses a second upload)
  stage    <manifest> <stage-dir>         every promised artifact is staged, whole, with every file its metadata names
  remote   <manifest> <stage-dir> <repo>  the repository serves every artifact at the version, byte for byte as staged

The manifest is written by `./gradlew publicationManifest` (group:artifact:version per publication) and the stage by
`./gradlew publishAllPublicationsToStageRepository`: nothing is uploaded before `expected` and `stage` have passed.
Any failure exits 1 with every problem listed. Standard library only.
"""
import hashlib, json, os, re, sys, time, urllib.error, urllib.request, zipfile

ARCHIVES = (".jar", ".klib", ".aar", ".zip")


def read_manifest(path):
    return sorted({l.strip() for l in open(path, encoding="utf-8") if l.strip()})


def split(coord):
    group, artifact, version = coord.split(":")
    return group, artifact, version


def finish(problems, ok):
    if problems:
        print(f"FAILED: {len(problems)} problem(s), nothing may be published:")
        for p in problems:
            print("  - " + p)
        sys.exit(1)
    print(ok)


def expected(expected_file, manifest):
    want = {l.strip() for l in open(expected_file, encoding="utf-8") if l.strip() and not l.startswith("#")}
    have = {split(c)[1] for c in read_manifest(manifest)}
    problems = [f"promised but not built: {a}" for a in sorted(want - have)]
    problems += [f"built but not promised (add it to {expected_file}): {a}" for a in sorted(have - want)]
    finish(problems, f"expected: all {len(want)} promised artifacts are built")


def directory(coord):
    group, artifact, version = split(coord)
    return f"{group.replace('.', '/')}/{artifact}/{version}"


def fetch(url, token, tries=1):
    for attempt in range(tries):
        req = urllib.request.Request(url)
        if token:
            req.add_header("Authorization", "Bearer " + token)
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                return r.status, r.read()
        except urllib.error.HTTPError as e:
            status = e.code
        except OSError:
            status = 0
        if attempt + 1 < tries:
            time.sleep(10)
    return status, b""


def absent(manifest, repo):
    token = os.environ.get("ISYCAT_REPO_MASTER_TOKEN", "")
    problems = []
    for coord in read_manifest(manifest):
        group, artifact, version = split(coord)
        status, body = fetch(f"{repo}/{group.replace('.', '/')}/{artifact}/maven-metadata.xml", token, 3)
        if status == 404:
            continue
        if status != 200:
            problems.append(f"{coord}: the repository answered {status} for its metadata")
        elif f"<version>{version}</version>" in body.decode("utf-8", "replace"):
            problems.append(f"{coord}: already published, the repository refuses a second upload: take a new version")
    finish(problems, f"absent: no artifact has the version yet ({repo})")


def real_entries(path):
    """Entries of an archive other than directories and META-INF."""
    with zipfile.ZipFile(path) as z:
        return [n for n in z.namelist() if not n.endswith("/") and not n.startswith("META-INF/")]


def check_file(path, label, problems):
    if not os.path.isfile(path):
        problems.append(f"{label}: missing")
        return False
    if os.path.getsize(path) == 0:
        problems.append(f"{label}: empty")
        return False
    name = os.path.basename(path)
    if name.endswith(ARCHIVES) and "-sources." not in name and "-javadoc." not in name:
        try:
            if not real_entries(path):
                problems.append(f"{label}: an archive with nothing in it")
                return False
        except zipfile.BadZipFile:
            problems.append(f"{label}: not a readable archive")
            return False
    return True


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def staged_files(stage, coord):
    """The files the module metadata names (the module's own directory, or a redirect's), checked on the way."""
    problems = []
    _, artifact, version = split(coord)
    base = os.path.join(stage, directory(coord))
    pom = os.path.join(base, f"{artifact}-{version}.pom")
    module = os.path.join(base, f"{artifact}-{version}.module")
    check_file(pom, f"{coord} pom", problems)
    named = []
    if check_file(module, f"{coord} module metadata", problems):
        meta = json.load(open(module, encoding="utf-8"))
        redirect = False
        for variant in meta.get("variants", []):
            if variant.get("available-at"):
                redirect = True
            for f in variant.get("files", []):
                named.append(f)
        if not redirect and not any("-sources" not in f["url"] and "-javadoc" not in f["url"] for f in named):
            problems.append(f"{coord}: its metadata names no file to use")
        named = list({f["url"]: f for f in named}.values())
        for f in named:
            path = os.path.normpath(os.path.join(base, f["url"]))
            if check_file(path, f"{coord} {f['url']}", problems) and sha256(path) != f.get("sha256", sha256(path)):
                problems.append(f"{coord} {f['url']}: differs from the checksum its metadata names")
    return problems, named


def stage(manifest, stage_dir):
    problems, count = [], 0
    for coord in read_manifest(manifest):
        p, named = staged_files(stage_dir, coord)
        problems += p
        count += len(named)
    finish(problems, f"stage: {len(read_manifest(manifest))} artifacts staged whole, {count} files named by their metadata all present")


def remote(manifest, stage_dir, repo):
    token = os.environ.get("ISYCAT_REPO_MASTER_TOKEN", "")
    problems = []
    for coord in read_manifest(manifest):
        group, artifact, version = split(coord)
        status, body = fetch(f"{repo}/{group.replace('.', '/')}/{artifact}/maven-metadata.xml", token, 9)
        if status != 200 or f"<version>{version}</version>" not in body.decode("utf-8", "replace"):
            problems.append(f"{coord}: maven-metadata.xml on {repo} does not list {version} (answered {status})")
            continue
        base = os.path.join(stage_dir, directory(coord))
        for name in sorted(os.listdir(base)):
            if name.endswith((".md5", ".sha1", ".sha256", ".sha512")) or name == "maven-metadata.xml":
                continue
            status, served = fetch(f"{repo}/{directory(coord)}/{name}", token, 9)
            if status != 200:
                problems.append(f"{coord} {name}: the repository answered {status}")
            elif hashlib.sha256(served).hexdigest() != sha256(os.path.join(base, name)):
                problems.append(f"{coord} {name}: the repository serves other bytes than were staged")
    finish(problems, f"remote: the repository serves all {len(read_manifest(manifest))} artifacts at their version, byte for byte as staged ({repo})")


if __name__ == "__main__":
    commands = {"expected": (expected, 2), "absent": (absent, 2), "stage": (stage, 2), "remote": (remote, 3)}
    if len(sys.argv) < 2 or sys.argv[1] not in commands or len(sys.argv) != commands[sys.argv[1]][1] + 2:
        sys.exit(__doc__)
    commands[sys.argv[1]][0](*sys.argv[2:])
