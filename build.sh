#!/usr/bin/env bash
# Builds the client mod with gathering: mcb-builder at the one commit named in BUILDER_COMMIT, plus the files here.
#
#   ./build.sh          the jar: build/mcb-client-<version>.jar
#   ./build.sh test     the jar, then the checks and tests of both repositories on the joined tree
#   ./build.sh tree     only the joined tree, in a new folder build/joined.<number>
#
# Where mcb-builder comes from: $MCB_BUILDER (a path or a URL), else ../mcb-builder if it has that commit, else GitHub.
# The files here only add to the builder: a file that would replace one of the builder's stops the build. What gathering
# needs changed in the builder is a commit there (a hook, a setting), and BUILDER_COMMIT moves to it.
#
# Needs what mcb-builder needs: bash, git, curl, unzip, sha1sum, python3 and a JDK 25. The first build downloads the game
# and the libraries into .deps/ (or $DEPS), checked against pinned SHA-1s.
set -euo pipefail
cd "$(dirname "$0")"; ROOT=$PWD
what=${1:-jar}; case $what in jar|test|tree) ;; *) sed -n '2,7s/^# \?//p' "$0"; exit 2;; esac
C=$(tr -d '[:space:]' < BUILDER_COMMIT)
[[ $C =~ ^[0-9a-f]{40}$ ]] || { echo "BUILDER_COMMIT must hold one full commit id, not '$C'" >&2; exit 1; }
URL=https://github.com/Owlhours/mcb-builder.git
has() { git -C "$1" cat-file -e "$C^{commit}" 2>/dev/null; }
if [ -n "${MCB_BUILDER:-}" ]; then FROM=$MCB_BUILDER; elif has ../mcb-builder; then FROM=$ROOT/../mcb-builder; else FROM=$URL; fi
mkdir -p build; k=1; while [ -e build/joined.$k ]; do k=$((k + 1)); done; J=build/joined.$k
if [ -d "$FROM" ]; then
    has "$FROM" || { echo "$FROM does not have commit $C" >&2; exit 1; }
    git clone -q --no-checkout "$FROM" "$J"
else
    git init -q "$J"; git -C "$J" fetch -q --depth 1 "$FROM" "$C" || { echo "$FROM does not have commit $C" >&2; exit 1; }
fi
git -C "$J" -c advice.detachedHead=false checkout -q "$C"
[ "$(git -C "$J" rev-parse HEAD)" = "$C" ] || { echo "the builder is not at $C" >&2; exit 1; }
n=0
while IFS= read -r -d '' f; do
    if [ -e "$J/$f" ]; then echo "$f is a file of mcb-builder: change it there" >&2; exit 1; fi
    mkdir -p "$J/$(dirname "$f")"; cp -p "$f" "$J/$f"; n=$((n + 1))
done < <(find adapter client core docs tools -type f -print0)
echo "joined in $J: mcb-builder ${C:0:8} + $n files"
[ "$what" != tree ] || exit 0
export DEPS=${DEPS:-$ROOT/.deps}
(cd "$J" && bash client/build.sh)
cp "$J"/client/build/mcb-client-*.jar build/
if [ "$what" = test ]; then
    cd "$J"; git add -A   # (the checks read what git tracks)
    for t in tools/check-*.sh tools/test.sh tools/test-client.sh tools/test-client-knot.sh; do echo "== $t"; bash "$t"; done
    cd "$ROOT"
fi
echo "built $(ls build/mcb-client-*.jar)"
