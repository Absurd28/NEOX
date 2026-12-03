# NEOX

NEOX is a private web browser for Windows, macOS, Linux and Android, from the
[AIRUX](https://airux-os.pages.dev) project.

NEOX has its own interface and privacy features, built on **Gecko**, Mozilla's open-source web engine
(MPL-2.0). It is not Chromium-based and has no Google or Mozilla account, sync, telemetry or
sponsored content.

> Status: work in progress toward 0.1.0. Nothing is released yet.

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

## Licence

NEOX is under the Mozilla Public License 2.0 (`LICENSE`). Gecko is © Mozilla and contributors,
under MPL-2.0 and the licences listed in its `about:license` page. NEOX is not affiliated with or
endorsed by Mozilla. "Firefox" and "Mozilla" are trademarks of the Mozilla Foundation; NEOX does not
use them as its name.
