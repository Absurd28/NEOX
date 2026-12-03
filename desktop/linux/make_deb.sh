#!/bin/bash
# Make neox-browser_<version>_amd64.deb from NEOX's Linux build (the .tar.xz build.sh makes), with
# NEOX VPN (neox-vpnd and the org.neox.vpn helper). Runs on Debian 13 or Ubuntu 24.04 and needs
# dpkg-dev; the runtime libraries come from dpkg-shlibdeps, so the libraries NEOX links against must
# be installed where this runs (CI installs them first).
#
#   make_deb.sh <NEOX-...-linux-x86_64.tar.xz> <out dir>
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
DESKTOP=$(dirname "$HERE")
# shellcheck source=SCRIPTDIR/../VERSIONS
. "$DESKTOP/VERSIONS"
TARBALL=$(readlink -f "$1")
OUT=$(mkdir -p "$2" && cd "$2" && pwd)
VERSION="$NEOX_VERSION"
PKG=neox-browser

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
STAGE="$WORK/stage"
install -d "$STAGE/usr/lib" "$STAGE/usr/bin" "$STAGE/usr/sbin" "$STAGE/usr/share/applications" \
    "$STAGE/usr/share/doc/$PKG" "$STAGE/usr/lib/neox-vpn" "$STAGE/usr/lib/systemd/system" \
    "$STAGE/usr/share/polkit-1/actions" "$STAGE/usr/lib/mozilla/native-messaging-hosts"

echo "== NEOX from $(basename "$TARBALL")"
tar -xf "$TARBALL" -C "$STAGE/usr/lib"
[ -x "$STAGE/usr/lib/neox/neox" ] || { echo "the tarball has no neox/neox" >&2; exit 1; }
# the tarball's own Tor is for other distributions; the .deb uses Debian's tor, which gets updates
rm -rf "$STAGE/usr/lib/neox/tor"
ln -s ../lib/neox/neox "$STAGE/usr/bin/neox"
install -m644 "$HERE/neox.desktop" "$STAGE/usr/share/applications/neox.desktop"
for s in 16 32 48 64 128; do
    icon="$STAGE/usr/lib/neox/browser/chrome/icons/default/default$s.png"
    [ -f "$icon" ] || { echo "missing icon $icon" >&2; exit 1; }
    install -Dm644 "$icon" "$STAGE/usr/share/icons/hicolor/${s}x${s}/apps/neox.png"
done
install -Dm644 "$DESKTOP/branding/neox.svg" "$STAGE/usr/share/icons/hicolor/scalable/apps/neox.svg"

echo "== NEOX VPN"
V="$DESKTOP/vpn"
( cd "$V" && tar --exclude=__pycache__ --exclude='*.pyc' -cf - neox_vpn ) | tar -xf - -C "$STAGE/usr/lib/neox-vpn"
install -m755 "$V/neox-vpn-up" "$V/packaging/neox-vpn-host" "$STAGE/usr/lib/neox-vpn/"
install -m755 "$V/packaging/neox-vpnd" "$STAGE/usr/sbin/"
install -m644 "$V/packaging/neox-vpnd.service" "$STAGE/usr/lib/systemd/system/"
install -m644 "$V/packaging/org.neox.vpn.policy" "$STAGE/usr/share/polkit-1/actions/"
install -m644 "$V/packaging/org.neox.vpn.json" "$STAGE/usr/lib/mozilla/native-messaging-hosts/"
install -m644 "$V/packaging/README.vpn" "$STAGE/usr/share/doc/$PKG/"
find "$STAGE/usr/lib/neox-vpn/neox_vpn" -type f -exec chmod 644 {} +
python3 -I -B -c "import sys; sys.path.insert(0, sys.argv[1]); import neox_vpn.daemon, neox_vpn.host, neox_vpn.upscript" \
    "$STAGE/usr/lib/neox-vpn"

cat > "$STAGE/usr/share/doc/$PKG/copyright" <<EOF
NEOX $VERSION: NEOX's own interface and privacy features on the Gecko engine (Mozilla, MPL-2.0).
Source: https://github.com/Absurd28/NEOX

NEOX and Gecko: Mozilla Public License 2.0, see /usr/lib/neox/LICENSE or
https://www.mozilla.org/MPL/2.0/
Shields is uBlock Origin $UBO_VERSION by Raymond Hill, GPL-3.0:
https://github.com/gorhill/uBlock
EOF

echo "== runtime libraries"
mkdir -p "$WORK/shlib/debian"
printf 'Source: %s\n\nPackage: %s\nArchitecture: amd64\n' "$PKG" "$PKG" > "$WORK/shlib/debian/control"
mapfile -t elves < <(find "$STAGE/usr/lib/neox" -type f \( -name '*.so' -o -perm -u+x \) -exec sh -c \
    'head -c4 "$1" | grep -q "^.ELF" && echo "$1"' _ {} \;)
shlibs=$(cd "$WORK/shlib" && dpkg-shlibdeps -O --ignore-missing-info -l"$STAGE/usr/lib/neox" \
    "${elves[@]}" 2>"$WORK/shlibdeps.log" | sed -n 's/^shlibs:Depends=//p') || {
    cat "$WORK/shlibdeps.log" >&2; exit 1; }
grep -v "no dependency information\|binaries to analyze should already be" "$WORK/shlibdeps.log" >&2 || true
[ -n "$shlibs" ] || { echo "dpkg-shlibdeps found no libraries" >&2; exit 1; }
echo "$shlibs"

install -d "$STAGE/DEBIAN"
install -m755 "$HERE/deb/postinst" "$HERE/deb/prerm" "$HERE/deb/postrm" "$STAGE/DEBIAN/"
cat > "$STAGE/DEBIAN/control" <<EOF
Package: $PKG
Version: $VERSION
Section: web
Priority: optional
Architecture: amd64
Maintainer: Aryan Mitra <146466851+Absurd28@users.noreply.github.com>
Depends: $shlibs, python3 (>= 3.11), tor, tor-geoipdb, openvpn, wireguard-tools, nftables, iproute2,
 curl, polkitd | policykit-1
Recommends: network-manager-openvpn
Conflicts: neox
Provides: www-browser, gnome-www-browser
Installed-Size: $(du -sk "$STAGE" | cut -f1)
Homepage: https://github.com/Absurd28/NEOX
Description: NEOX, a private web browser
 NEOX's own interface and privacy features on the Gecko engine (Mozilla, MPL-2.0): NEOX Home,
 a choice of private search engines (Startpage, Brave Search, Mojeek, Qwant, Ecosia), Shields
 (uBlock Origin), HTTPS-only, strict tracking and fingerprinting protection, Global Privacy
 Control, no telemetry or accounts, private windows with Tor, and NEOX VPN: a free VPN (Riseup,
 Tor or your own WireGuard) for NEOX alone or the whole computer.
EOF

deb="$OUT/${PKG}_${VERSION}_amd64.deb"
dpkg-deb --root-owner-group --build -Zxz "$STAGE" "$deb" >/dev/null
ls -la "$deb"
