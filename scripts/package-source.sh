#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tag="${1:?Expected a release tag}"
[[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]]
mkdir -p "${2:?Expected an output directory}"
out="$(cd "$2" && pwd)"
file="Normagram-$tag-source.zip"
git archive --format=zip --prefix="Normagram-$tag/" HEAD README.md docs scripts sources .gitignore >"$out/$file"
(cd "$out" && shasum -a 256 "$file" >SHA256SUMS)
