package org.neox.browser

import android.content.Context
import android.util.Log
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.StorageController
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController

/**
 * Gecko for NEOX: one runtime with NEOX's privacy settings, NEOX's built-in add-on (NEOX Home,
 * search, routing for Tor and the VPN) and Shields (uBlock Origin), both from the APK's assets.
 */
class Engine(
    context: Context,
    private val store: Store,
    private val search: SearchList,
    private val tor: TorController,
    private val vpn: VpnController,
) {
    val runtime: GeckoRuntime

    private val _home = MutableStateFlow<String?>(null)
    /** NEOX Home (the add-on's page); null until the add-on is installed. */
    val home: StateFlow<String?> = _home

    private val _shields = MutableStateFlow<Boolean?>(null)
    /** Whether Shields (uBlock Origin) is installed and on; null while NEOX is still checking. */
    val shields: StateFlow<Boolean?> = _shields

    private val _torTabs = MutableStateFlow(false)
    /** Private tabs go through Tor while this is on. */
    val torTabs: StateFlow<Boolean> = _torTabs

    private val _torRouted = MutableStateFlow(false)
    /** The add-on has confirmed that private tabs now go through Tor (its routing is in force). */
    val torRouted: StateFlow<Boolean> = _torRouted

    /** NEOX's Tor: "off", "starting", "on" or "error". */
    val torState: StateFlow<TorController.State> get() = tor.state

    private val _addonConnected = MutableStateFlow(false)
    val addonConnected: StateFlow<Boolean> = _addonConnected

    private var port: WebExtension.Port? = null
    private val scope = MainScope()

    init {
        val blocking = ContentBlocking.Settings.Builder()
            .antiTracking(ContentBlocking.AntiTracking.STRICT)
            .enhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.STRICT)
            .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
            .cookieBehaviorPrivateMode(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
            // Google's Safe Browsing lists need a Google key that NEOX doesn't have
            .safeBrowsing(ContentBlocking.SafeBrowsing.NONE)
            .queryParameterStrippingEnabled(true)
            .queryParameterStrippingPrivateBrowsingEnabled(true)
            .build()
        val settings = GeckoRuntimeSettings.Builder()
            .allowInsecureConnections(GeckoRuntimeSettings.HTTPS_ONLY)
            .globalPrivacyControlEnabled(true)
            // encrypted DNS (Quad9), falling back to the network's DNS if it fails
            .trustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_FIRST)
            .trustedRecursiveResolverUri("https://dns.quad9.net/dns-query")
            .contentBlocking(blocking)
            .consoleOutput(BuildConfig.DEBUG)
            .remoteDebuggingEnabled(false)
            .build()
        settings.setFingerprintingProtection(true)
        settings.setFingerprintingProtectionPrivateBrowsing(true)
        runtime = GeckoRuntime.create(context, settings)

        val extensions = runtime.webExtensionController
        extensions.ensureBuiltIn(NEOX_ADDON, NEOX_ID).accept(
            { ext -> Log.i(TAG, "NEOX add-on: ${ext?.metaData?.version}"); if (ext != null) onNeoxAddon(ext) },
            { e -> Log.e(TAG, "NEOX's add-on did not install", e) })
        extensions.ensureBuiltIn(SHIELDS_ADDON, SHIELDS_ID).accept(
            { ext ->
                Log.i(TAG, "Shields: ${ext?.id} ${ext?.metaData?.version} enabled=${ext?.metaData?.enabled} " +
                    "disabledFlags=${ext?.metaData?.disabledFlags} private=${ext?.metaData?.allowedInPrivateBrowsing}")
                _shields.value = ext?.metaData?.enabled == true
                push()
            },
            { e -> Log.e(TAG, "Shields did not install", e); _shields.value = false; push() })

        scope.launch { combine(tor.state, vpn.state, torTabs) { _, _, _ -> }.collect { push() } }
    }

    private fun onNeoxAddon(ext: WebExtension) {
        _home.value = ext.metaData.baseUrl + "home/home.html"
        ext.setMessageDelegate(object : WebExtension.MessageDelegate {
            override fun onConnect(p: WebExtension.Port) {
                Log.i(TAG, "NEOX add-on connected")
                port = p
                _addonConnected.value = true
                p.setDelegate(object : WebExtension.PortDelegate {
                    override fun onPortMessage(message: Any, port: WebExtension.Port) = onAddonMessage(message)
                    override fun onDisconnect(port: WebExtension.Port) {
                        if (this@Engine.port === port) { this@Engine.port = null; _addonConnected.value = false }
                    }
                })
                push()
            }

            override fun onMessage(nativeApp: String, message: Any, sender: WebExtension.MessageSender): GeckoResult<Any>? {
                onAddonMessage(message)
                return null
            }
        }, "neox")
    }

    private fun onAddonMessage(message: Any) {
        val m = message as? JSONObject ?: return
        when (m.optString("type")) {
            "hello" -> push()
            "applied" -> {
                val t = m.optJSONObject("tor")
                _torRouted.value = t != null && t.optBoolean("mode") && t.optString("state") == "on" && t.optInt("port") > 0
            }
            "setSearch" -> setSearch(m.optString("id"))
            "tor" -> when (m.optString("action")) {
                "start" -> torTabsOn()
                "stop" -> torTabsOff()
                else -> push()
            }
        }
    }

    fun setSearch(id: String) {
        store.search = search.byId(id).id
        push()
    }

    /** Turn Shields (uBlock Origin) on or off. */
    fun setShields(on: Boolean) {
        val c = runtime.webExtensionController
        c.list().accept({ list ->
            val ext = list?.firstOrNull { it.id == SHIELDS_ID } ?: return@accept
            val change = if (on) c.enable(ext, WebExtensionController.EnableSource.USER)
                         else c.disable(ext, WebExtensionController.EnableSource.USER)
            change.accept({ e -> _shields.value = e?.metaData?.enabled == true; push() },
                { e -> Log.w(TAG, "Shields on/off", e) })
        }, { e -> Log.w(TAG, "add-on list", e) })
    }

    /** Forget cookies, site data, cache and history (the tabs stay open). */
    fun clearData(): GeckoResult<Void> = runtime.storageController.clearData(StorageController.ClearFlags.ALL)

    fun torTabsOn() {
        _torTabs.value = true
        tor.start("tabs")
    }

    fun torTabsOff() {
        _torTabs.value = false
        tor.stop("tabs")
    }

    /** NEOX's state for the add-on: where requests go (see shared/addon/lib/route.js). */
    fun stateJson(): JSONObject {
        val t = tor.state.value
        val v = vpn.state.value
        // "only NEOX" fails closed: nothing leaves while the tunnel is down or still connecting
        val held = v.held || (v.kind != "off" && v.scope == "neox" && v.phase != "up")
        val proxy = if (v.kind == "tor" && v.phase == "up" && v.proxyPort != null)
            JSONObject().put("host", "127.0.0.1").put("port", v.proxyPort) else JSONObject.NULL
        return JSONObject()
            .put("type", "state")
            .put("search", store.search ?: JSONObject.NULL)
            .put("shields", _shields.value ?: false)
            .put("tor", JSONObject().put("mode", _torTabs.value).put("state", t.state)
                .put("port", t.port ?: JSONObject.NULL).put("error", t.error ?: JSONObject.NULL))
            .put("vpn", JSONObject().put("proxy", proxy).put("held", held).put("kind", v.kind)
                .put("scope", v.scope).put("phase", v.phase).put("name", v.name ?: JSONObject.NULL))
    }

    private fun push() {
        if (BuildConfig.DEBUG) Log.d(TAG, "state -> add-on (port ${if (port != null) "open" else "closed"}): ${stateJson()}")
        try { port?.postMessage(stateJson()) } catch (e: Exception) { Log.w(TAG, "add-on port", e) }
    }

    fun newSession(private: Boolean): GeckoSession =
        GeckoSession(GeckoSessionSettings.Builder().usePrivateMode(private).build()).also { it.open(runtime) }

    companion object {
        const val TAG = "NEOX"
        const val NEOX_ID = "neox@neox.browser"
        const val SHIELDS_ID = "uBlock0@raymondhill.net"
        const val NEOX_ADDON = "resource://android/assets/extensions/neox/"
        const val SHIELDS_ADDON = "resource://android/assets/extensions/ublock/"
    }
}
