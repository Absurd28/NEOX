package org.neox.browser

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.os.IBinder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.torproject.jni.TorService

/**
 * NEOX's own Tor (tor-android, in this app's process). It runs only while something needs it:
 * private tabs with Tor, or the Tor VPN. Its SOCKS port is on 127.0.0.1 and only NEOX uses it.
 */
class TorController(private val context: Context) {
    data class State(val state: String = "off", val port: Int? = null, val error: String? = null)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private val users = mutableSetOf<String>()
    private var service: TorService? = null
    private var bound = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = (binder as? TorService.LocalBinder)?.service
            refresh()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            _state.value = State("off", null, if (users.isNotEmpty()) "Tor stopped." else null)
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            when (intent.action) {
                TorService.ACTION_STATUS -> refresh(intent.getStringExtra(TorService.EXTRA_STATUS))
                TorService.ACTION_ERROR -> _state.value = State("error", null,
                    intent.getStringExtra(Intent.EXTRA_TEXT) ?: "Tor could not start.")
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(TorService.ACTION_STATUS)
            addAction(TorService.ACTION_ERROR)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun refresh(status: String? = null) {
        val s = service
        when (status ?: (if (s != null) TorService.STATUS_STARTING else TorService.STATUS_OFF)) {
            TorService.STATUS_ON -> {
                val port = s?.socksPort?.takeIf { it > 0 }
                _state.value = if (port != null) State("on", port) else State("starting")
            }
            TorService.STATUS_STARTING -> if (_state.value.state != "on") _state.value = State("starting")
            TorService.STATUS_STOPPING, TorService.STATUS_OFF -> if (users.isEmpty()) _state.value = State("off")
        }
    }

    /** Start Tor for [user] (for example "tabs" or "vpn"); it keeps running until every user stops. */
    fun start(user: String) {
        users += user
        if (bound) return
        _state.value = State("starting")
        bound = context.bindService(Intent(context, TorService::class.java), connection, Context.BIND_AUTO_CREATE)
        if (!bound) _state.value = State("error", null, "Tor could not start.")
    }

    fun stop(user: String) {
        users -= user
        if (users.isNotEmpty() || !bound) return
        context.unbindService(connection)
        bound = false
        service = null
        _state.value = State("off")
    }

    fun inUseBy(user: String) = user in users
}
