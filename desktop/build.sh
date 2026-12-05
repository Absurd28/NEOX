#!/usr/bin/env bash
# Build NEOX for one desktop target from the pinned Gecko source.
#   desktop/build.sh <target>      target: linux-x86_64, windows-x86_64, macos-arm64, macos-x86_64
# Windows and macOS are cross-compiled from Linux.
# Work files go to $NEOX_WORK (default ./build), packages to ./dist.
# NEOX_RUST_LTO=thin: thin LTO for Rust (patches/0005), for machines with too little memory for
# Gecko's fat LTO (it needs more than 25 GB of RAM and swap). Release packages use fat LTO.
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

echo "== Tor Expert Bundle $TOR_BUNDLE_VERSION (pinned by SHA-256)"
case "$TARGET" in
    linux-x86_64) torplat=linux-x86_64; torsha=$TOR_BUNDLE_LINUX_X86_64_SHA256 ;;
    windows-x86_64) torplat=windows-x86_64; torsha=$TOR_BUNDLE_WINDOWS_X86_64_SHA256 ;;
    macos-arm64) torplat=macos-aarch64; torsha=$TOR_BUNDLE_MACOS_AARCH64_SHA256 ;;
    macos-x86_64) torplat=macos-x86_64; torsha=$TOR_BUNDLE_MACOS_X86_64_SHA256 ;;
    *) echo "no Tor bundle for $TARGET" >&2; exit 2 ;;
esac
torball="$WORK/downloads/tor-expert-bundle-$torplat-$TOR_BUNDLE_VERSION.tar.gz"
if [ ! -f "$torball" ]; then
    curl -fsSL --retry 3 -o "$torball.part"         "https://archive.torproject.org/tor-package-archive/torbrowser/$TOR_BUNDLE_VERSION/tor-expert-bundle-$torplat-$TOR_BUNDLE_VERSION.tar.gz"
    mv "$torball.part" "$torball"
fi
echo "$torsha  $torball" | sha256sum -c -
# NEOX needs tor itself and its GeoIP files; the pluggable transports (bridges) are not used yet
TORDIR="$WORK/tor-$torplat"
rm -rf "$TORDIR"
mkdir -p "$TORDIR/unpacked" "$TORDIR/tor"
tar -xzf "$torball" -C "$TORDIR/unpacked"
find "$TORDIR/unpacked/tor" -maxdepth 1 -type f -exec cp -p {} "$TORDIR/tor/" \;
cp "$TORDIR/unpacked/data/geoip" "$TORDIR/unpacked/data/geoip6" "$TORDIR/tor/"
cp "$TORDIR/unpacked/docs/tor.txt" "$TORDIR/tor/LICENSE-tor.txt"
rm -rf "$TORDIR/unpacked"
ls "$TORDIR/tor"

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
[ -z "${NEOX_RUST_LTO:-}" ] || export NEOX_RUST_LTO
export MOZBUILD_STATE_PATH="${MOZBUILD_STATE_PATH:-$WORK/mozbuild}"
# the source stamp (about:buildconfig) names NEOX's own commit: it fixes the Gecko version, the
# patches and everything else this build is made from
MOZ_SOURCE_CHANGESET=$(git -C "$REPO" rev-parse HEAD 2>/dev/null || echo "v$NEOX_VERSION")
export MOZ_SOURCE_CHANGESET
if [ "${NEOX_PREPARE_ONLY:-0}" = 1 ]; then echo "prepared $SRC (NEOX_PREPARE_ONLY)"; exit 0; fi

cd "$SRC"
if [ "${NEOX_BOOTSTRAP:-1}" = 1 ]; then
    echo "== mach bootstrap"
    # NEOX_BOOTSTRAP_FLAGS=--no-system-changes on a machine that already has the system packages
    # shellcheck disable=SC2086
    ./mach --no-interactive bootstrap --application-choice browser ${NEOX_BOOTSTRAP_FLAGS:-}
fi
# Rust's standard library for the target (mach bootstrap installs only the host's)
case "$TARGET" in
    windows-x86_64) rust_target=x86_64-pc-windows-msvc ;;
    macos-arm64) rust_target=aarch64-apple-darwin ;;
    macos-x86_64) rust_target=x86_64-apple-darwin ;;
    *) rust_target= ;;
esac
if [ -n "$rust_target" ]; then
    PATH="$HOME/.cargo/bin:$PATH" rustup target add "$rust_target"
fi
echo "== build ($(nproc) cores${NEOX_JOBS:+, $NEOX_JOBS jobs})"
start=$(date +%s)
# NEOX_JOBS limits parallel jobs on machines with little memory per core
./mach build ${NEOX_JOBS:+-j"$NEOX_JOBS"}
echo "   build took $(( ($(date +%s) - start) / 60 )) minutes"
# NEOX's Tor goes next to the app's binary (dist/bin/tor; patches/0004 puts it in the package)
rm -rf obj-neox/dist/bin/tor
cp -rp "$TORDIR/tor" obj-neox/dist/bin/tor
# on macOS the build has already made the .app from dist/bin, so Tor goes into its MacOS folder too
for app in obj-neox/dist/*.app; do
    [ -d "$app/Contents/MacOS" ] || continue
    rm -rf "$app/Contents/MacOS/tor"
    cp -rp "$TORDIR/tor" "$app/Contents/MacOS/tor"
done
./mach package

echo "== package"
case "$TARGET" in
    linux-*)
        pkg=$(find obj-neox/dist -maxdepth 1 -name "neox-*.tar.*" | sort | head -1)
        repack="$WORK/repack"
        rm -rf "$repack" && mkdir -p "$repack"
        tar -xf "$pkg" -C "$repack"
        test -x "$repack/neox/tor/tor"
        out="$DIST/NEOX-$NEOX_VERSION-$TARGET.tar.xz"
        tar -C "$repack" --owner=0 --group=0 --numeric-owner -cJf "$out" neox
        rm -rf "$repack"
        ;;
    windows-*)
        # the NSIS installer (setup.exe): `mach package` has already made it from the zip, next to
        # it in dist/ (packager.mk's make-package runs makensis.mk's installer rule on Windows,
        # with an empty PKG_PATH); needs 7zz (7-Zip) on PATH
        pkg=$({ find obj-neox/dist obj-neox/dist/install/sea -maxdepth 1 -name "neox-*.installer.exe" 2>/dev/null || true; } | sort | head -1)
        [ -n "$pkg" ] || { echo "no installer in obj-neox/dist" >&2; ls -l obj-neox/dist >&2; exit 1; }
        # the app's own zip (not neox-*.xpt_artifacts.zip next to it); the listing goes to a file
        # because `unzip | grep -q` fails under pipefail when grep stops early (SIGPIPE)
        zip=obj-neox/dist/$(cat obj-neox/dist/package_name.txt)
        unzip -l "$zip" > "$WORK/win-zip-list.txt"
        grep -F "neox/tor/tor.exe" "$WORK/win-zip-list.txt" >/dev/null ||
            { echo "no neox/tor/tor.exe in $zip" >&2; exit 1; }
        cp "$pkg" "$DIST/NEOX-$NEOX_VERSION-windows-x64-setup.exe"
        ;;
    macos-*)
        pkg=$(find obj-neox/dist -maxdepth 1 -name "neox-*.dmg" | sort | head -1)
        [ -n "$pkg" ] || { echo "no .dmg in obj-neox/dist" >&2; exit 1; }
        cp "$pkg" "$DIST/NEOX-$NEOX_VERSION-$TARGET.dmg"
        ;;
esac
ls -l "$DIST"
