#!/usr/bin/env python3
"""All-or-nothing publishing: the checks the Publish workflow runs around the upload (docs/HANDOVER.md, section 5).

  expected <expected-file> <manifest>     the build's publications are exactly the ones the repository promises
  absent   <manifest> <repo-url>          no promised artifact has the version yet (the repository refuses a second upload)
  stage    <manifest> <stage-dir>         every promised artifact is staged, whole, with every file its metadata names
  keeps    <manifest> <stage-dir> <repo> <allowed>
                                          nothing the last releases offered is gone: no capability (test fixtures), file kind
                                          (sources) or target, unless <allowed> names it with its reason: "artifact feature"
                                          for a loss on purpose, "artifact feature moved-to other" for what now is the other
                                          artifact (which must be staged and, for a file, hold every class the old one held)
  upload   <manifest> <stage-dir> <repo>  puts the checked stage on the repository as it is, every file at once (32 at a
                                          time), then each artifact's maven-metadata.xml with the version added to the list
                                          the repository holds, as Gradle's upload would: the bytes checked are the ones sent
  remote   <manifest> <stage-dir> <repo>  the repository serves every artifact at the version, byte for byte as staged

The manifest is written by `./gradlew publicationManifest` (group:artifact:version per publication) and the stage by
`./gradlew publishAllPublicationsToStageRepository`: nothing is uploaded before `expected` and `stage` have passed.
Any failure exits 1 with every problem listed. Standard library only.
"""
import hashlib, json, os, re, sys, time, urllib.error, urllib.request, zipfile

ARCHIVES = (".jar", ".klib", ".aar", ".zip")


def read_manifest(path):
    return sorted({l.strip() for l in open(path, encoding="utf-8") if l.strip()})


def each(function, items, threads=16):
    """function over items on sixteen threads (the checks make hundreds of requests), the results in order."""
    from concurrent.futures import ThreadPoolExecutor
    with ThreadPoolExecutor(threads) as pool:
        return list(pool.map(function, items))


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
            if status == 404:
                break
        except OSError:
            status = 0
        if attempt + 1 < tries:
            time.sleep(10)
    return status, b""


def absent(manifest, repo):
    token = os.environ.get("ISYCAT_REPO_MASTER_TOKEN", "")
    def one(coord):
        group, artifact, version = split(coord)
        status, body = fetch(f"{repo}/{group.replace('.', '/')}/{artifact}/maven-metadata.xml", token, 3)
        if status == 404:
            return []
        if status != 200:
            return [f"{coord}: the repository answered {status} for its metadata"]
        if f"<version>{version}</version>" in body.decode("utf-8", "replace"):
            return [f"{coord}: already published, the repository refuses a second upload: take a new version"]
        return []
    problems = [p for found in each(one, read_manifest(manifest)) for p in found]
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
    # A -metadata.jar is Kotlin's placeholder for an Apple target's shared sources: empty where it has none (0.7.1 too).
    if name.endswith(ARCHIVES) and not name.endswith(("-sources.jar", "-javadoc.jar", "-metadata.jar")):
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
    # A Gradle plugin's marker (<id>.gradle.plugin) is its pom alone, as every release of it has been.
    if artifact.endswith(".gradle.plugin"):
        return problems, []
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


RELEASES_COMPARED = 4


def version_key(v):
    return tuple(int(p) if p.isdigit() else -1 for p in re.split(r"[.\-]", v))


def features(load, names, artifact, version):
    """What a release offers its users, by name and independent of how its modules are split: each capability (test
    fixtures), each kind of file (sources, test fixtures, klib) and each target of the module and of the modules its
    metadata redirects to."""
    found = set()

    def visit(art):
        # Every file the version holds, whether its metadata names it or not (the JDK parameter names are a plain classifier).
        for n in names(art):
            if n.startswith(f"{art}-{version}") and not n.endswith((".md5", ".sha1", ".sha256", ".sha512", ".pom", ".module")):
                found.add("file:" + n.removeprefix(f"{art}-{version}"))
        meta = load(art)
        if meta is None:
            return
        for variant in meta.get("variants", []):
            for cap in variant.get("capabilities", []):
                if cap["name"] != art:
                    found.add("capability:" + cap["name"].removeprefix(art))
            for f in variant.get("files", []):
                found.add("file:" + f["url"].removeprefix(f"{art}-{version}"))
            for at in [variant["available-at"]] if variant.get("available-at") else []:
                found.add("target:" + at["module"].removeprefix(artifact))
                visit(at["module"])

    visit(artifact)
    return found


def moved_checks(artifact, gone, old, target, staged, version, stage_dir, path, repo, token):
    """A feature that moved to another artifact: that artifact is staged and, for a file, holds every class the old file held."""
    if target not in staged:
        return [f"{artifact}: {old} had {gone}, which moved to {target}, and {target} is not among the artifacts built"]
    if not gone.startswith("file:"):
        return []
    import io
    status, body = fetch(f"{repo}/{path}/{artifact}/{old}/{artifact}-{old}{gone[5:]}", token, 3)
    if status != 200:
        return []
    with zipfile.ZipFile(io.BytesIO(body)) as z:
        before = {n for n in z.namelist() if not n.endswith("/") and not n.startswith("META-INF/")}
    jar = os.path.join(stage_dir, path, target, version, f"{target}-{version}.jar")
    if not os.path.isfile(jar):
        return [f"{target}: {version} has no jar to hold what {artifact} {old} had as {gone[5:]}"]
    with zipfile.ZipFile(jar) as z:
        now = set(z.namelist())
    lost = sorted(before - now)
    return [f"{target}: lacks {len(lost)} of the {len(before)} files {artifact} {old} had as {gone[5:]}, among them {', '.join(lost[:5])}"] if lost else []


def keeps(manifest, stage_dir, repo, allowed_file):
    token = os.environ.get("ISYCAT_REPO_MASTER_TOKEN", "")
    allowed, moved = set(), {}
    for line in open(allowed_file, encoding="utf-8"):
        line = line.split("#")[0].split()
        if len(line) == 2:
            allowed.add(tuple(line))
        elif len(line) == 4 and line[2] == "moved-to":
            moved[(line[0], line[1])] = line[3]
        elif line:
            sys.exit(f"{allowed_file}: not 'artifact feature' or 'artifact feature moved-to other': {' '.join(line)}")
    staged = {split(c)[1] for c in read_manifest(manifest)}
    def one(coord):
        problems = []
        group, artifact, version = split(coord)
        path = f"{group.replace('.', '/')}"
        status, body = fetch(f"{repo}/{path}/{artifact}/maven-metadata.xml", token, 3)
        if status != 200:
            return []
        older = sorted((v for v in re.findall(r"<version>([^<]+)</version>", body.decode("utf-8", "replace")) if v != version), key=version_key)
        def ours_load(art):
            module = os.path.join(stage_dir, path, art, version, f"{art}-{version}.module")
            return json.load(open(module, encoding="utf-8")) if os.path.isfile(module) else None
        def staged_names(art):
            d = os.path.join(stage_dir, path, art, version)
            return os.listdir(d) if os.path.isdir(d) else []
        ours = features(ours_load, staged_names, artifact, version)
        for old in older[-RELEASES_COMPARED:]:
            def load(art, old=old):
                st, text = fetch(f"{repo}/{path}/{art}/{old}/{art}-{old}.module", token, 3)
                return json.loads(text) if st == 200 else None
            def old_names(art, old=old):
                st, page = fetch(f"{repo}/{path}/{art}/{old}/", token, 3)
                return re.findall(r'href="([^"/][^"]*)"', page.decode("utf-8", "replace")) if st == 200 else []
            for gone in sorted(features(load, old_names, artifact, old) - ours):
                if (artifact, gone) in moved:
                    problems += moved_checks(artifact, gone, old, moved[(artifact, gone)], staged, version, stage_dir, path, repo, token)
                elif (artifact, gone) not in allowed:
                    problems.append(f"{artifact}: {old} had {gone}, {version} has not (if intended, name it in {allowed_file} with the reason)")
        return problems

    problems = [p for found in each(one, read_manifest(manifest)) for p in found]
    finish(sorted(set(problems)), f"keeps: nothing the last {RELEASES_COMPARED} releases offered is lost, but what {allowed_file} allows")


CHECKSUMS = {".md5": hashlib.md5, ".sha1": hashlib.sha1, ".sha256": hashlib.sha256, ".sha512": hashlib.sha512}


def put(url, body, token):
    """PUT body to url; None when stored, else the problem. A refusal (4xx) is final; a failure of the network or the
    server (5xx, 429) is tried again, four times in all, as a busy router or registry answers so for a moment."""
    for attempt in range(4):
        req = urllib.request.Request(url, data=body, method="PUT")
        req.add_header("Authorization", "Bearer " + token)
        req.add_header("Content-Type", "application/octet-stream")
        try:
            with urllib.request.urlopen(req, timeout=120) as r:
                r.read()
                return None
        except urllib.error.HTTPError as e:
            status = e.code
            if 400 <= status < 500 and status != 429:
                return f"{url}: refused ({status})"
        except OSError as e:
            status = str(e)
        time.sleep(2 << attempt)
    return f"{url}: failed four times (last: {status})"


def merged_metadata(held, staged, version):
    """The artifact's maven-metadata.xml as the repository holds it (None where it holds none), with the staged version
    added and made the latest (and the release, for a release), as Gradle's upload writes it."""
    import xml.etree.ElementTree as ET
    new = ET.fromstring(staged)
    if held is None:
        return staged
    root = ET.fromstring(held)
    versioning = root.find("versioning")
    if versioning is None:
        versioning = ET.SubElement(root, "versioning")
    versions = versioning.find("versions")
    if versions is None:
        versions = ET.SubElement(versioning, "versions")
    if version not in [v.text for v in versions.findall("version")]:
        ET.SubElement(versions, "version").text = version
    def set_field(name, value):
        node = versioning.find(name)
        if node is None:
            node = ET.Element(name)
            versioning.insert(0, node)
        node.text = value
    if not version.endswith("-SNAPSHOT"):
        set_field("release", version)
    set_field("latest", version)
    updated = versioning.find("lastUpdated")
    if updated is None:
        updated = ET.SubElement(versioning, "lastUpdated")
    updated.text = new.findtext("versioning/lastUpdated") or time.strftime("%Y%m%d%H%M%S", time.gmtime())
    ET.indent(root, "  ")
    return b'<?xml version="1.0" encoding="UTF-8"?>\n' + ET.tostring(root, encoding="utf-8") + b"\n"


def upload(manifest, stage_dir, repo):
    token = os.environ.get("ISYCAT_REPO_MASTER_TOKEN", "")
    if not token:
        sys.exit("upload: ISYCAT_REPO_MASTER_TOKEN is not set")
    coords = read_manifest(manifest)
    started = time.time()
    # Every file of every version directory (a SNAPSHOT's own maven-metadata.xml after its files), then the artifacts'
    # metadata: a version is listed only once all of it is there.
    files, version_metadata = [], []
    for coord in coords:
        for name in sorted(os.listdir(os.path.join(stage_dir, directory(coord)))):
            (version_metadata if name.startswith("maven-metadata.xml") else files).append(f"{directory(coord)}/{name}")
    def send(path):
        with open(os.path.join(stage_dir, path), "rb") as f:
            return put(f"{repo}/{path}", f.read(), token)
    for batch in (files, version_metadata):
        problems = [p for p in each(send, batch, 32) if p]
        if problems:
            print(f"FAILED: {len(problems)} file(s) not stored; stopped before any maven-metadata.xml lists the version:")
            for p in problems:
                print("  - " + p)
            sys.exit(1)
    def metadata(coord):
        group, artifact, version = split(coord)
        path = f"{group.replace('.', '/')}/{artifact}/maven-metadata.xml"
        status, held = fetch(f"{repo}/{path}", token, 3)
        if status not in (200, 404):
            return [f"{coord}: the repository answered {status} for its metadata"]
        with open(os.path.join(stage_dir, path), "rb") as f:
            body = merged_metadata(held if status == 200 else None, f.read(), version)
        sent = [put(f"{repo}/{path}", body, token)]
        sent += [put(f"{repo}/{path}{ext}", digest(body).hexdigest().encode(), token) for ext, digest in CHECKSUMS.items()]
        return [p for p in sent if p]
    problems = [p for found in each(metadata, coords, 32) for p in found]
    finish(problems, f"upload: {len(files) + len(version_metadata)} files of {len(coords)} artifacts and their metadata stored in {time.time() - started:.0f} s ({repo})")


def remote(manifest, stage_dir, repo):
    token = os.environ.get("ISYCAT_REPO_MASTER_TOKEN", "")
    def one(coord):
        problems = []
        group, artifact, version = split(coord)
        status, body = fetch(f"{repo}/{group.replace('.', '/')}/{artifact}/maven-metadata.xml", token, 9)
        if status != 200 or f"<version>{version}</version>" not in body.decode("utf-8", "replace"):
            problems.append(f"{coord}: maven-metadata.xml on {repo} does not list {version} (answered {status})")
            return problems
        base = os.path.join(stage_dir, directory(coord))
        for name in sorted(os.listdir(base)):
            if name.endswith((".md5", ".sha1", ".sha256", ".sha512")) or name == "maven-metadata.xml":
                continue
            status, served = fetch(f"{repo}/{directory(coord)}/{name}", token, 9)
            if status != 200:
                problems.append(f"{coord} {name}: the repository answered {status}")
            elif hashlib.sha256(served).hexdigest() != sha256(os.path.join(base, name)):
                problems.append(f"{coord} {name}: the repository serves other bytes than were staged")
        return problems

    problems = [p for found in each(one, read_manifest(manifest)) for p in found]
    finish(problems, f"remote: the repository serves all {len(read_manifest(manifest))} artifacts at their version, byte for byte as staged ({repo})")


if __name__ == "__main__":
    commands = {"expected": (expected, 2), "absent": (absent, 2), "stage": (stage, 2), "upload": (upload, 3), "remote": (remote, 3), "keeps": (keeps, 4)}
    if len(sys.argv) < 2 or sys.argv[1] not in commands or len(sys.argv) != commands[sys.argv[1]][1] + 2:
        sys.exit(__doc__)
    commands[sys.argv[1]][0](*sys.argv[2:])
