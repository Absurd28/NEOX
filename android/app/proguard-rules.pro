# GeckoView, tor-android and WireGuard ship their own consumer rules.
# NEOX's own classes are reached through the manifest only, which R8 already keeps.
-dontwarn org.mozilla.geckoview.**
