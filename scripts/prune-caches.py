#!/usr/bin/env python3
"""Deletes the caches of dev's builds that newer ones have replaced (build.yml), and lists what GitHub holds.

GitHub keeps 10 GB of a repository's caches and drops what was used longest ago, so what nothing reads again pushes out
what the next run needs. A cache goes only where a newer one of its kind is saved: a run that failed, or saved nothing,
leaves the last one in place.

  prune-caches.py <every part passed: true|false>

With GH_TOKEN (actions: write), GITHUB_REPOSITORY and GITHUB_RUN_ID set, as in a workflow.
"""
import datetime
import json
import os
import re
import subprocess
import sys

REF = "refs/heads/dev"

# Keys that say what they are for, then what they were made of: the newest of each kind replaces the others.
KINDS = [
    r"(gradle-home-v1\|[^|]+\|[^\[]+)\[",
    r"(analysis-profile)-",
    r"(analysis-(?:linux|windows|macos))-[0-9a-f]+$",
    r"(ditto-ide-native-cargo-.+)-[0-9a-f]{64}$",
    r"(ditto-ide-native-(?!cargo-).+?)-\d+\.\d+\.\d+",
    r"(konan-[^-]+-[^-]+)-[0-9a-f]{64}$",
]

# What setup-gradle takes out of a home entry to keep by its content alone: the key says nothing of whose it is. One that
# a whole run did not read is in no entry that run saved.
CONTENT = re.compile(r"gradle-(dependencies|transforms|kotlin-dsl|groovy-dsl|instrumented-jars|wrapper-zips|generated-gradle-jars)-v1-")

# Publish runs beside Build and may wait for the one before it: what was read shortly before this run began stays.
MARGIN = datetime.timedelta(hours=1)


def time(text):
    return datetime.datetime.fromisoformat(text[:19] + "+00:00")


def kind(key):
    for pattern in KINDS:
        found = re.match(pattern, key)
        if found:
            return found.group(1)
    return None


def replaced(caches, started, whole):
    """The caches to delete: [whole] where every part of the run that began at [started] passed."""
    newest, gone = {}, []
    for cache in sorted((c for c in caches if c["ref"] == REF), key=lambda c: time(c["created_at"]), reverse=True):
        of = kind(cache["key"])
        if of:
            if of in newest:
                gone.append(cache)
            newest.setdefault(of, cache)
        elif whole and CONTENT.match(cache["key"]) and time(cache["last_accessed_at"]) < started - MARGIN:
            gone.append(cache)
    return gone


def api(*arguments):
    return subprocess.run(["gh", "api", *arguments], capture_output=True, text=True)


def read(path):
    answer = api(path)
    if answer.returncode:
        sys.exit(f"{path}: {answer.stderr.strip()}")
    return json.loads(answer.stdout)


def main():
    if len(sys.argv) != 2 or sys.argv[1] not in ("true", "false"):
        sys.exit(__doc__)
    repository = os.environ["GITHUB_REPOSITORY"]
    started = time(read(f"repos/{repository}/actions/runs/{os.environ['GITHUB_RUN_ID']}")["run_started_at"])
    caches, page = [], 1
    while True:
        found = read(f"repos/{repository}/actions/caches?per_page=100&page={page}")["actions_caches"]
        caches += found
        if len(found) < 100:
            break
        page += 1
    gone = {c["id"] for c in replaced(caches, started, sys.argv[1] == "true")}
    kept = 0
    for cache in sorted(caches, key=lambda c: -c["size_in_bytes"]):
        what = "delete" if cache["id"] in gone else "keep"
        print(f"{what:6} {cache['size_in_bytes'] >> 20:5} MB  used {cache['last_accessed_at'][:19]}  {cache['ref']}  {cache['key']}")
        if cache["id"] not in gone:
            kept += cache["size_in_bytes"]
    for number in gone:
        answer = api("-X", "DELETE", f"repos/{repository}/actions/caches/{number}")
        # Gone already: GitHub dropped it, or another run's clean-up did.
        if answer.returncode and "HTTP 404" not in answer.stderr:
            sys.exit(f"cache {number} could not be deleted: {answer.stderr.strip()}")
    total = sum(c["size_in_bytes"] for c in caches)
    print(f"{len(caches)} caches, {total >> 20} MB; deleted {len(gone)}, {(total - kept) >> 20} MB; {kept >> 20} MB stay")


if __name__ == "__main__":
    main()
