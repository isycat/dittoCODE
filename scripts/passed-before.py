#!/usr/bin/env python3
"""Says whether the files of a pushed commit have passed a whole Build already (build.yml), by the commits' trees.

Prints `run=<id>`, the run that passed them, or `run=`. With GH_TOKEN (actions: read), GITHUB_REPOSITORY and GITHUB_SHA
set, as in a workflow. Where GitHub does not answer, the files are built.
"""
import json
import os
import subprocess
import sys


def passed(tree, runs, tree_of):
    """The id of the one of [runs] that passed [tree]: pushes only, as a run by hand may be of one part alone."""
    for run in runs:
        if run["event"] == "push" and run["conclusion"] == "success" and tree_of(run["head_sha"]) == tree:
            return run["id"]
    return None


def read(path):
    answer = subprocess.run(["gh", "api", path], capture_output=True, text=True)
    if answer.returncode:
        print(f"{path}: {answer.stderr.strip()}", file=sys.stderr)
        return None
    return json.loads(answer.stdout)


def main():
    repository = f"repos/{os.environ['GITHUB_REPOSITORY']}"

    def tree_of(commit):
        found = read(f"{repository}/git/commits/{commit}")
        return found and found["tree"]["sha"]

    tree = tree_of(os.environ["GITHUB_SHA"])
    found = read(f"{repository}/actions/workflows/build.yml/runs?status=success&event=push&per_page=10") if tree else None
    run = passed(tree, found["workflow_runs"], tree_of) if found else None
    print(f"run={run or ''}")
    print(f"these files passed in run {run}" if run else "these files have not passed yet", file=sys.stderr)


if __name__ == "__main__":
    main()
