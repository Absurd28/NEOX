package org.neox.browser

import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * NEOX VPN on Android.
 *
 *  - WireGuard: the user's own .conf files, through Android's VPN (GoBackend). "Only NEOX" limits
 *    the tunnel to this app (IncludedApplications); "whole phone" carries everything. Hopping moves
 *    to the next config every few minutes.
 *  - Tor: NEOX's pages go through NEOX's own Tor (only NEOX; Android's VPN isn't used).
 *
 * Kill switch for "only NEOX": if the tunnel or Tor drops while it is on, NEOX holds pages back
 * (the add-on sends them to a dead proxy) until the user turns the VPN off.
 */
class VpnController(private val context: Context, private val store: Store, private val tor: TorController) {
    data class State(
        val kind: String = "off",            // off | wireguard | tor
        val scope: String = "neox",          // neox | phone
        val phase: String = "off",           // off | connecting | up | error
        val name: String? = null,            // the WireGuard config in use
        val error: String? = null,
        val held: Boolean = false,
        val proxyPort: Int? = null,          // Tor's SOCKS port while the Tor VPN is up
        val hopMinutes: Int = 0,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val backend by lazy { GoBackend(context.applicationContext) }
    private val _state = MutableStateFlow(State(held = store.vpnHeld))
    val state: StateFlow<State> = _state
    private var hopJob: Job? = null
    private var torWatch: Job? = null
    private var expectDown = false

    private val tunnel = object : Tunnel {
        override fun getName() = "neox"
        override fun onStateChange(newState: Tunnel.State) {
            scope.launch {
                if (newState == Tunnel.State.DOWN && !expectDown && _state.value.kind == "wireguard") {
                    dropped("The WireGuard tunnel went down.")
                }
            }
        }
    }

    /** Android asks once whether NEOX may set up a VPN; null means it already may. */
    fun permissionIntent(): Intent? = VpnService.prepare(context)

    private fun dropped(why: String) {
        val hold = _state.value.scope == "neox"
        store.vpnHeld = hold
        _state.value = _state.value.copy(phase = "error", error = why, held = hold, proxyPort = null)
    }

    fun connectWireguard(configId: String) {
        val configs = store.wireguardConfigs()
        val first = configs.firstOrNull { it.id == configId } ?: return
        stopTorVpn()
        _state.value = State("wireguard", store.vpnScope, "connecting", first.name, held = store.vpnHeld,
            hopMinutes = store.hopMinutes)
        scope.launch {
            val ok = bringUp(first)
            if (ok && store.hopMinutes > 0 && configs.size > 1) startHopping(configs.map { it.id }, first.id)
        }
    }

    private suspend fun bringUp(c: Store.WgConfig): Boolean = withContext(Dispatchers.IO) {
        try {
            val cfg = parse(c.text, store.vpnScope == "neox", context.packageName)
            expectDown = true
            backend.setState(tunnel, Tunnel.State.UP, cfg)
            expectDown = false
            store.vpnHeld = false
            withContext(Dispatchers.Main) {
                _state.value = _state.value.copy(phase = "up", name = c.name, error = null, held = false)
            }
            true
        } catch (e: Exception) {
            expectDown = false
            withContext(Dispatchers.Main) { dropped(e.message ?: e.javaClass.simpleName) }
            false
        }
    }

    private fun startHopping(ids: List<String>, current: String) {
        hopJob?.cancel()
        hopJob = scope.launch {
            var i = ids.indexOf(current)
            while (true) {
                delay(store.hopMinutes * 60_000L)
                if (_state.value.kind != "wireguard") return@launch
                i = (i + 1) % ids.size
                val next = store.wireguardConfigs().firstOrNull { it.id == ids[i] } ?: continue
                // pages wait while the tunnel moves, so nothing leaves outside it
                _state.value = _state.value.copy(phase = "connecting", held = _state.value.scope == "neox")
                bringUp(next)
            }
        }
    }

    fun connectTor() {
        disconnectWireguard()
        _state.value = State("tor", "neox", "connecting", "Tor", held = store.vpnHeld)
        tor.start("vpn")
        torWatch?.cancel()
        torWatch = scope.launch {
            tor.state.collectLatest { t ->
                if (_state.value.kind != "tor") return@collectLatest
                when (t.state) {
                    "on" -> {
                        store.vpnHeld = false
                        _state.value = _state.value.copy(phase = "up", proxyPort = t.port, held = false, error = null)
                    }
                    "error", "off" -> if (_state.value.phase == "up" || t.state == "error") dropped(t.error ?: "Tor stopped.")
                }
            }
        }
    }

    private fun stopTorVpn() {
        torWatch?.cancel()
        torWatch = null
        if (tor.inUseBy("vpn")) tor.stop("vpn")
    }

    private fun disconnectWireguard() {
        hopJob?.cancel()
        hopJob = null
        if (_state.value.kind == "wireguard") {
            expectDown = true
            scope.launch(Dispatchers.IO) {
                try { backend.setState(tunnel, Tunnel.State.DOWN, null) } catch (_: Exception) {}
                expectDown = false
            }
        }
    }

    /** Turn the VPN off; this also releases the kill switch. */
    fun disconnect() {
        disconnectWireguard()
        stopTorVpn()
        store.vpnHeld = false
        _state.value = State(scope = store.vpnScope, hopMinutes = store.hopMinutes)
    }

    companion object {
        /** Parse a WireGuard config; for "only NEOX", limit it to this app. Throws if it is not valid. */
        fun parse(text: String, onlyThisApp: Boolean, packageName: String): Config {
            val lines = text.lines().filterNot {
                val k = it.substringBefore("=").trim().lowercase()
                onlyThisApp && (k == "includedapplications" || k == "excludedapplications")
            }.toMutableList()
            if (onlyThisApp) {
                val at = lines.indexOfFirst { it.trim().equals("[Interface]", ignoreCase = true) }
                require(at >= 0) { "This file has no [Interface] section." }
                lines.add(at + 1, "IncludedApplications = $packageName")
            }
            return Config.parse(lines.joinToString("\n").byteInputStream())
        }
    }
}
