#!/usr/bin/env python3
"""Builds dittoCODE's backlog page (https://claude.ai/artifact/WkL2n8QqLq7HM8e2QLgFJV) from docs/backlog.md.

    python3 scripts/backlog-page.py [--rev origin/dev] [--out <dir>]

Reads docs/backlog.md as `--rev` has it (git fetch origin dev first), with each row's last change from git blame, and
writes <out>/backlog-page.html, the page to publish to the artifact. <out> defaults to /mnt/project-files/dittocode.
Every backlog push runs it and republishes the page.
"""
import argparse
import datetime
import json
import os
import re
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))


def git(repo, *args):
    return subprocess.run(["git", "-C", repo, *args], check=True, capture_output=True, text=True).stdout


def rows_with_changes(repo, rev):
    """The rows of the YAML block of docs/backlog.md at rev, each with the time its lines last changed."""
    text = git(repo, "show", f"{rev}:docs/backlog.md")
    lines = text.split("\n")
    start = lines.index("```yaml")
    end = lines.index("```", start + 1)
    rows = read_rows(lines[start + 1:end])

    # committer time of every line (1-based in blame), from one blame of the file
    times = {}
    current = None
    line_no = None
    for line in git(repo, "blame", "--line-porcelain", rev, "--", "docs/backlog.md").split("\n"):
        m = re.match(r"^[0-9a-f]{40} \d+ (\d+)", line)
        if m:
            line_no = int(m.group(1))
        elif line.startswith("committer-time "):
            current = int(line.split()[1])
        elif line.startswith("\t") and line_no is not None:
            times[line_no] = current
    # each row's span of lines: from its "- id:" line to the next row's
    starts = [i + 1 for i in range(start + 1, end) if lines[i].startswith("- id:")]
    spans = list(zip(starts, starts[1:] + [end + 1]))
    if len(spans) != len(rows):
        sys.exit(f"{repo}: {len(rows)} rows read but {len(spans)} '- id:' lines")
    for row, (a, b) in zip(rows, spans):
        changed = max(times.get(n, 0) for n in range(a, b))
        row["changed"] = datetime.datetime.fromtimestamp(changed, datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    return rows


def read_rows(lines):
    """The rows of a backlog's YAML block, in the subset they are written in: a row "- key: value", its other fields
    "  key: value", a value plain (read as text whatever it holds, so "owner: x; launcher: y" is one value) or in single
    quotes, carried on over lines indented four, and lists ("  key:" then "  - item" lines). Anything else fails."""
    rows, row, key, buf, items = [], None, None, None, None

    def scalar(parts):
        while parts and parts[-1] == "":
            parts.pop()
        text = ""
        for i, part in enumerate(parts):
            text = part if i == 0 else text + ("\n" if part == "" else ("" if text.endswith("\n") else " ") + part)
        if text.startswith("'"):
            if len(text) < 2 or not text.endswith("'"):
                raise ValueError("a quote not closed: " + text[:60])
            return text[1:-1].replace("''", "'")
        if re.fullmatch(r"-?\d+", text):
            return int(text)
        return text

    def flush():
        nonlocal key, buf
        if buf is not None:
            row[key] = scalar(buf)
        key, buf = None, None

    def begin(k, v):
        nonlocal key, buf, items
        items = None
        if v is None or v == "":
            items = []
            row[k] = items
        else:
            key, buf = k, [v]

    for line in lines:
        if line.strip() == "":
            if buf is not None:
                buf.append("")
            continue
        if line.startswith("#"):
            # a YAML comment
            flush()
            continue
        m = re.fullmatch(r"- ([A-Za-z_][A-Za-z0-9_-]*):(?: (.*))?", line)
        if m:
            flush()
            row = {}
            rows.append(row)
            begin(m.group(1), m.group(2))
            continue
        if row is None:
            raise ValueError("a line before the first row: " + line[:60])
        m = re.fullmatch(r"  ([A-Za-z_][A-Za-z0-9_-]*):(?: (.*))?", line)
        if m:
            flush()
            begin(m.group(1), m.group(2))
            continue
        m = re.fullmatch(r"  - (.*)", line)
        if m and items is not None:
            items.append(scalar([m.group(1)]))
            continue
        if re.match(r"    \S", line) and buf is not None:
            buf.append(line.strip())
            continue
        raise ValueError("a line not read: " + line[:60])
    flush()
    return rows


def first_commit(*values):
    for v in values:
        if v:
            m = re.search(r"\b[0-9a-f]{7,40}\b", str(v))
            if m:
                return m.group(0)[:9]
    return None


def state_of(row):
    """Her states (12-10): in progress, pushed, built; with open, queued, blocked and paused for work not started.
    built = the row names the commit installed on the local machine (field `built` or `installed`); pushed = on dev, waiting for
    her installs (field `waiting`, or a `landed` commit on a row not done). A done row with neither was closed before
    12-10, when no installed commit was recorded: done."""
    status = str(row.get("status") or "open").split(" ")[0]  # "done (commits)" as some dittoCODE rows write it
    if status == "dropped":
        return "dropped", None
    built = row.get("built") or row.get("installed")
    if status == "done":
        if built:
            return "built", first_commit(built)
        return "done", first_commit(row.get("commit"), row.get("landed"), row.get("done"))
    if built:
        return "built", first_commit(built)
    if row.get("waiting") or row.get("landed"):
        return "pushed", first_commit(row.get("landed"), row.get("waiting"))
    if row.get("paused"):
        return "paused", None
    return status, None


def plain(value):
    if isinstance(value, (list, tuple)):
        return [plain(v) for v in value]
    if isinstance(value, (datetime.date, datetime.datetime)):
        return value.isoformat()
    if isinstance(value, str):
        return re.sub(r"\s+", " ", value).strip()
    return value


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--rev", default="origin/dev")
    ap.add_argument("--out", default="/mnt/project-files/dittocode")
    args = ap.parse_args()
    repo = os.path.dirname(HERE)

    head = git(repo, "rev-parse", args.rev).strip()
    tasks = []
    for row in rows_with_changes(repo, args.rev):
        row = {k: plain(v) for k, v in row.items()}
        row["state"], row["stateCommit"] = state_of(row)
        row.setdefault("priority", "P3")
        tasks.append(row)

    data = {
        "built": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "dittocode": head,
        "tasks": tasks,
    }
    as_json = json.dumps(data, ensure_ascii=False, separators=(",", ":"))
    os.makedirs(args.out, exist_ok=True)
    template = open(os.path.join(HERE, "backlog-page.html")).read()
    page = template.replace("/*DATA*/null", as_json.replace("<", "\\u003c"))
    with open(os.path.join(args.out, "backlog-page.html"), "w") as f:
        f.write(page)
    counts = {}
    for t in tasks:
        counts[t["state"]] = counts.get(t["state"], 0) + 1
    print(f"{len(tasks)} rows (dittoCODE {head[:9]}): {counts}")

if __name__ == "__main__":
    main()
