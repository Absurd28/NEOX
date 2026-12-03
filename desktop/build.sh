#!/usr/bin/env bash
# Build NEOX for one desktop target from the pinned Gecko source.
#   desktop/build.sh <target>      target: linux-x86_64
# Work files go to $NEOX_WORK (default ./build), packages to ./dist.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
REPO="$(dirname "$HERE")"
TARGET="${1:?usage: build.sh <target>}"
[ -f "$HERE/mozconfig.$TARGET" ] || { echo "unknown target $TARGET" >&2; exit 2; }
# shellcheck source=VERSIONS
. "$HERE/VERSIONS"
WORK="${NEOX_WORK:-$REPO/build}"
SRC="$WORK/gecko"
DIST="$REPO/dist"
mkdir -p "$WORK/downloads" "$DIST"

echo "== Gecko $GECKO_VERSION source (pinned by SHA-256)"
tarball="$WORK/downloads/firefox-$GECKO_VERSION.source.tar.xz"
if [ ! -f "$tarball" ]; then
    curl -fsSL --retry 3 -o "$tarball.part" \
        "https://archive.mozilla.org/pub/firefox/releases/$GECKO_VERSION/source/firefox-$GECKO_VERSION.source.tar.xz"
    mv "$tarball.part" "$tarball"
fi
echo "$GECKO_SHA256  $tarball" | sha256sum -c -
rm -rf "$SRC"
mkdir -p "$SRC"
tar -xJf "$tarball" -C "$SRC" --strip-components=1

echo "== NEOX branding and patches"
python3 "$HERE/branding/make_branding.py" "$SRC"
for p in "$HERE"/patches/*.patch; do
    [ -e "$p" ] || continue
    echo "   $(basename "$p")"
    patch -d "$SRC" -p1 --forward --batch < "$p"
done
cat "$HERE/mozconfig.common" "$HERE/mozconfig.$TARGET" > "$SRC/mozconfig"
export MOZCONFIG="$SRC/mozconfig"
export MOZBUILD_STATE_PATH="${MOZBUILD_STATE_PATH:-$WORK/mozbuild}"

cd "$SRC"
if [ "${NEOX_BOOTSTRAP:-1}" = 1 ]; then
    echo "== mach bootstrap"
    ./mach --no-interactive bootstrap --application-choice browser
fi
echo "== build ($(nproc) cores)"
start=$(date +%s)
./mach build
echo "   build took $(( ($(date +%s) - start) / 60 )) minutes"
./mach package

echo "== package"
case "$TARGET" in
    linux-*)
        pkg=$(ls obj-neox/dist/neox-*.tar.* | head -1)
        ext="${pkg##*.tar.}"
        out="$DIST/NEOX-$NEOX_VERSION-$TARGET.tar.$ext"
        cp "$pkg" "$out"
        ;;
esac
ls -l "$DIST"
