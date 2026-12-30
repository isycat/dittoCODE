#!/usr/bin/env bash
# Fails unless the commit $1 is on main: a release is made of nothing else (release.yml, publish.yml).
set -euo pipefail
state=$(gh api "repos/$GITHUB_REPOSITORY/compare/$1...main" --jq .status)
if [ "$state" != ahead ] && [ "$state" != identical ]; then
    echo "::error::$1 is not on main, and releases are made of main's commits"
    exit 1
fi
