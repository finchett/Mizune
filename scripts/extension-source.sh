#!/bin/sh
# Zips the source the extension is built from, for Firefox Add-ons' reviewers, who rebuild
# the add-on from it (extension/BUILD.md says how). It's the repository as committed, so
# commit first.
set -eu
cd "$(dirname "$0")/.."
if [ -n "$(git status --porcelain)" ]; then
  echo "There are uncommitted changes, which the zip wouldn't have. Commit them first." >&2
  exit 1
fi
version=$(sed -n 's/^appVersion=//p' gradle.properties)
mkdir -p extension/dist
out="extension/dist/mizune-$version-source.zip"
git archive --format=zip -o "$out" HEAD
echo "$out"
