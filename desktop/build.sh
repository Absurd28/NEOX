#!/usr/bin/env bash
# Build NEOX for one desktop target from the pinned Gecko source.
#   desktop/build.sh <target>      target: linux-x86_64
# Work files go to $NEOX_WORK (default ./build), packages to ./dist.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
REPO="$(dirname "$HERE")"
TARGET="${1:?usage: build.sh <target>}"
[ -f "$HERE/mozconfig.$TARGET" ] || { echo "unknown target $TARGET" >&2; exit 2; }
# shellcheck source=SCRIPTDIR/VERSIONS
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

echo "== Shields: uBlock Origin $UBO_VERSION (pinned by SHA-256)"
ubo="$WORK/downloads/uBlock0_$UBO_VERSION.firefox.signed.xpi"
if [ ! -f "$ubo" ]; then
    curl -fsSL --retry 3 -o "$ubo.part"         "https://github.com/gorhill/uBlock/releases/download/$UBO_VERSION/uBlock0_$UBO_VERSION.firefox.signed.xpi"
    mv "$ubo.part" "$ubo"
fi
echo "$UBO_SHA256  $ubo" | sha256sum -c -
mkdir -p "$SRC/browser/app/distribution/extensions"
cp "$ubo" "$SRC/browser/app/distribution/extensions/uBlock0@raymondhill.net.xpi"

echo "== NEOX's files, branding, search engines and prefs"
cp -r "$HERE/gecko/." "$SRC/"
python3 "$REPO/shared/tools/build_addon.py" "$HERE/addon" "$SRC/browser/extensions/neox/extension"
python3 "$REPO/shared/tools/make_search_config.py" "$REPO/shared/search.json"     "$SRC/services/settings/dumps/main/search-config-v2.json"
python3 "$REPO/shared/tools/filter_search_icons.py" "$REPO/shared/search.json" "$SRC"
python3 "$HERE/branding/make_branding.py" "$SRC"
python3 "$HERE/branding/rebrand_strings.py" "$SRC"
sed "s/@NEOX_VERSION@/$NEOX_VERSION/" "$HERE/neox/prefs.js" >> "$SRC/browser/branding/neox/pref/firefox-branding.js"

echo "== NEOX patches"
for p in "$HERE"/patches/*.patch; do
    [ -e "$p" ] || continue
    echo "   $(basename "$p")"
    patch -d "$SRC" -p1 --forward --batch < "$p"
done
cat "$HERE/mozconfig.common" "$HERE/mozconfig.$TARGET" > "$SRC/mozconfig"
export MOZCONFIG="$SRC/mozconfig"
export MOZBUILD_STATE_PATH="${MOZBUILD_STATE_PATH:-$WORK/mozbuild}"
# the source stamp (about:buildconfig) names NEOX's own commit: it fixes the Gecko version, the
# patches and everything else this build is made from
MOZ_SOURCE_CHANGESET=$(git -C "$REPO" rev-parse HEAD 2>/dev/null || echo "v$NEOX_VERSION")
export MOZ_SOURCE_CHANGESET
if [ "${NEOX_PREPARE_ONLY:-0}" = 1 ]; then echo "prepared $SRC (NEOX_PREPARE_ONLY)"; exit 0; fi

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
        pkg=$(find obj-neox/dist -maxdepth 1 -name "neox-*.tar.*" | sort | head -1)
        ext="${pkg##*.tar.}"
        out="$DIST/NEOX-$NEOX_VERSION-$TARGET.tar.$ext"
        cp "$pkg" "$out"
        ;;
esac
ls -l "$DIST"
