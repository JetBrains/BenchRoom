#!/bin/sh
# commit.sh <readme file> <message>: makes the file the repository's README in a new commit on main, pushes it, and
# prints the commit's hash.
set -eu
cd /srv/work
cp "$1" README.md
git add README.md
git commit -q -m "$2"
git push -q origin HEAD:main
chown -R git:git /srv/git 2>/dev/null || true
git rev-parse HEAD
