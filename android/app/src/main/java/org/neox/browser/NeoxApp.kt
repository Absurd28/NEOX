package org.neox.browser

import android.app.Application

/**
 * NEOX's application. Gecko also starts its content processes from this APK, and they create an
 * Application too, so nothing heavy happens here: the engine, Tor and the VPN start on first use,
 * which is always in the main process (the activity and NEOX's services).
 */
class NeoxApp : Application() {
    val store by lazy { Store(this) }
    val search by lazy { SearchList.fromAssets(this) }
    val tor by lazy { TorController(this) }
    val vpn by lazy { VpnController(this, store, tor) }
    val engine by lazy { Engine(this, store, search, tor, vpn) }
    val downloads by lazy { Downloads(this) }
    // tabs live as long as the app, so rotating the phone or leaving NEOX keeps them
    val tabs by lazy { Tabs(engine, downloads) }
}
