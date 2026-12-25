#!/usr/bin/env bash
set -euo pipefail
id=${1:?checkpoint id}
[[ "$id" =~ ^ADM-[0-9]+-C[0-9]+$ ]]
test -z "$(git status --porcelain)"
out="$(pwd)/../$id"
mkdir -p "$out"
test ! -e "$out/$id-source.zip"
git archive --prefix=ADM-Glass/ -o "$out/$id-source.zip" HEAD
git bundle create "$out/$id.bundle" HEAD "$(git symbolic-ref HEAD)"
git bundle verify "$out/$id.bundle"
if [[ -n "${2:-}" ]]; then
    git merge-base --is-ancestor "$2" HEAD
    git bundle create "$out/$id-increment.bundle" "$2..HEAD"
    git bundle verify "$out/$id-increment.bundle"
fi
unzip -tq "$out/$id-source.zip"
(cd "$out" && find . -maxdepth 1 -type f \( -name '*.bundle' -o -name '*.zip' -o -name '*.apk' \) -printf '%f\n' | sort | xargs sha256sum >SHA256SUMS && sha256sum -c SHA256SUMS)
