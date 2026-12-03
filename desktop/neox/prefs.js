// NEOX's defaults (desktop). build.sh appends this file to NEOX's branding prefs, so these are
// the app's own defaults: the user can still change them, and nothing says "managed by your
// organization". tests/check_prefs.py checks every name exists in the pinned Gecko source.

pref("neox.version", "@NEOX_VERSION@");

// ---- privacy: HTTPS-only, strict tracking protection, third-party cookies, fingerprinting, GPC
pref("dom.security.https_only_mode", true);
pref("dom.security.https_only_mode_ever_enabled", true);
pref("browser.contentblocking.category", "strict");
pref("network.cookie.cookieBehavior", 5);
pref("privacy.trackingprotection.enabled", true);
pref("privacy.trackingprotection.socialtracking.enabled", true);
pref("privacy.fingerprintingProtection", true);
pref("privacy.fingerprintingProtection.pbmode", true);
pref("privacy.globalprivacycontrol.enabled", true);
pref("privacy.globalprivacycontrol.functionality.enabled", true);
pref("privacy.query_stripping.enabled", true);
pref("privacy.query_stripping.enabled.pbmode", true);

// ---- no guessing ahead: no prefetching, prediction or speculative connections
pref("network.dns.disablePrefetch", true);
pref("network.prefetch-next", false);
pref("network.http.speculative-parallel-limit", 0);
pref("browser.urlbar.speculativeConnect.enabled", false);
pref("browser.places.speculativeConnect.enabled", false);

// ---- encrypted DNS (Quad9), falling back to the system's DNS if it fails
pref("network.trr.mode", 2);
pref("network.trr.uri", "https://dns.quad9.net/dns-query");
pref("network.trr.custom_uri", "https://dns.quad9.net/dns-query");

// ---- Tor and VPN routing never falls back around the proxy; WebRTC stays behind it
pref("network.proxy.failover_direct", false);
pref("media.peerconnection.ice.default_address_only", true);
pref("media.peerconnection.ice.proxy_only_if_behind_proxy", true);

// ---- no telemetry, studies, experiments or usage reports
pref("datareporting.healthreport.uploadEnabled", false);
pref("datareporting.policy.dataSubmissionEnabled", false);
pref("datareporting.usage.uploadEnabled", false);
pref("toolkit.telemetry.enabled", false);
pref("toolkit.telemetry.unified", false);
pref("toolkit.telemetry.archive.enabled", false);
pref("toolkit.telemetry.bhrPing.enabled", false);
pref("toolkit.telemetry.firstShutdownPing.enabled", false);
pref("toolkit.telemetry.newProfilePing.enabled", false);
pref("toolkit.telemetry.shutdownPingSender.enabled", false);
pref("toolkit.telemetry.updatePing.enabled", false);
pref("app.shield.optoutstudies.enabled", false);
pref("app.normandy.enabled", false);
pref("app.normandy.api_url", "");
pref("browser.discovery.enabled", false);
pref("browser.newtabpage.activity-stream.telemetry", false);
pref("nimbus.rollouts.enabled", false);

// ---- Safe Browsing: Google's lists need a Google key that NEOX doesn't have, so they are off
pref("browser.safebrowsing.malware.enabled", false);
pref("browser.safebrowsing.phishing.enabled", false);
pref("browser.safebrowsing.blockedURIs.enabled", false);
pref("browser.safebrowsing.downloads.enabled", false);
pref("browser.safebrowsing.downloads.remote.enabled", false);

// ---- no Mozilla accounts, sponsored content or promotions
pref("identity.fxaccounts.enabled", false);
pref("browser.newtabpage.activity-stream.showSponsored", false);
pref("browser.newtabpage.activity-stream.showSponsoredTopSites", false);
pref("browser.urlbar.suggest.quicksuggest.sponsored", false);
pref("browser.urlbar.suggest.quicksuggest.nonsponsored", false);
pref("browser.urlbar.quicksuggest.enabled", false);
pref("browser.urlbar.suggest.trending", false);
pref("browser.urlbar.trending.featureGate", false);
pref("browser.vpn_promo.enabled", false);
pref("browser.preferences.moreFromMozilla", false);
pref("browser.aboutwelcome.enabled", false);
pref("browser.newtabpage.activity-stream.asrouter.userprefs.cfr.addons", false);
pref("browser.newtabpage.activity-stream.asrouter.userprefs.cfr.features", false);
pref("extensions.getAddons.showPane", false);
pref("extensions.htmlaboutaddons.recommendations.enabled", false);
pref("signon.firefoxRelay.feature", "disabled");
pref("browser.shell.checkDefaultBrowser", false);

// ---- no calls home to Mozilla's connectivity checks
pref("network.captive-portal-service.enabled", false);
pref("network.connectivity-service.enabled", false);

// ---- search: NEOX's own engines (search-config-v2.json), no suggestions sent while typing
pref("browser.search.suggest.enabled", false);
pref("browser.search.separatePrivateDefault.ui.enabled", false);

// ---- NEOX's look: vertical tabs in the sidebar, compact, dark
pref("sidebar.revamp", true);
pref("sidebar.verticalTabs", true);
pref("browser.compactmode.show", true);
pref("browser.toolbars.bookmarks.visibility", "never");
pref("extensions.activeThemeID", "firefox-compact-dark@mozilla.org");
pref("browser.startup.page", 3);
