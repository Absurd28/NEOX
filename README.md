# NEOX

NEOX is a private web browser for Windows, macOS, Linux and Android, from the
[AIRUX](https://bytedock.pages.dev/download/) project.

NEOX has its own interface and privacy features, built on **Gecko**, Mozilla's open-source web engine
(MPL-2.0). It is not Chromium-based and has no Google or Mozilla account, sync, telemetry or
sponsored content.

**Download NEOX 0.1.0** from [ByteDock](https://bytedock.pages.dev/software/neox/) (Windows, macOS,
Linux) and [for Android](https://bytedock.pages.dev/apps/neox-android/), or from the
[GitHub release](https://github.com/Absurd28/NEOX/releases/tag/v0.1.0). Check each file against
`SHA256SUMS`. The builds are not signed by Microsoft or Apple yet, so Windows SmartScreen and macOS
Gatekeeper warn the first time; the download pages say what to click.

## What is in NEOX 0.1

- **Shields:** uBlock Origin blocks ads and trackers.
- **Strict privacy by default:**
  - HTTPS-only.
  - Third-party cookies blocked.
  - Fingerprinting protection.
  - Global Privacy Control.
- **Your choice of search:** on first launch you pick Startpage, Brave Search, Mojeek, Qwant or
  Ecosia. You can change it later.
- **Private window with Tor**, on every system.
- **NEOX VPN:**
  - On Linux (.deb): Riseup, Tor or your own WireGuard, for NEOX only or the whole computer, with
    country hopping.
  - On Android: your own WireGuard, or Tor.

## Building

Desktop builds come from a pinned Gecko ESR source (`desktop/VERSIONS`), with NEOX's branding
(`desktop/branding`) and patches (`desktop/patches`) applied:

```sh
desktop/build.sh linux-x86_64
```

A full build takes hours and needs about 30 GB of disk. CI builds every target; see
`.github/workflows/`.

The Android app (`android/`, Kotlin and Jetpack Compose on GeckoView) builds with Gradle. It needs
JDK 17 or newer, the Android SDK with platform 37.2, and Python 3 (it packs NEOX's add-on from
`shared/`):

```sh
cd android
./gradlew testDebugUnitTest assembleDebug
```

## Companion hook

NEOX has no assistant built in. A companion (such as AIRA) can connect through the hook described in
[docs/COMPANION.md](docs/COMPANION.md), once you allow it in NEOX's panel. On desktop, from NEOX
0.1.1, an allowed companion can open pages, search, read the page you're on, click and go back, in
normal windows only, never private ones. NEOX works fully without one.

## What NEOX ships with

| Part | From | Licence |
| --- | --- | --- |
| Gecko (desktop: Firefox ESR source; Android: GeckoView) | Mozilla | MPL-2.0 and others (`about:license`) |
| Shields | uBlock Origin, Raymond Hill | GPL-3.0 |
| Tor (desktop) | Tor Expert Bundle, The Tor Project | BSD-3-Clause (and its libraries' licences) |
| Tor (Android) | tor-android, Guardian Project | BSD-3-Clause |
| WireGuard (Android) | wireguard-android tunnel library | Apache-2.0 |

## Licence

NEOX is under the Mozilla Public License 2.0 (`LICENSE`). Gecko is © Mozilla and contributors,
under MPL-2.0 and the licences listed in its `about:license` page. NEOX is not affiliated with or
endorsed by Mozilla. "Firefox" and "Mozilla" are trademarks of the Mozilla Foundation; NEOX does not
use them as its name.
