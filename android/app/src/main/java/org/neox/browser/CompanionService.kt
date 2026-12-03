package org.neox.browser

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import org.json.JSONArray
import org.json.JSONObject

/**
 * The companion hook (docs/COMPANION.md). A companion app signed with NEOX's key binds with the
 * action org.neox.browser.COMPANION and sends Messages whose data Bundle holds "json". NEOX 0.1
 * answers hello and replies "not-available" to page commands. With no companion, this never runs.
 */
class CompanionService : Service() {
    private val messenger = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            val reply = msg.replyTo ?: return
            val request = msg.data?.getString(KEY)
            val answer = handle(request, BuildConfig.VERSION_NAME)
            try {
                reply.send(Message.obtain(null, msg.what).apply { data = Bundle().apply { putString(KEY, answer.toString()) } })
            } catch (_: RemoteException) {
                // the companion went away; nothing to do
            }
        }
    })

    override fun onBind(intent: Intent): IBinder? =
        if (intent.action == ACTION) messenger.binder else null

    companion object {
        const val ACTION = "org.neox.browser.COMPANION"
        const val KEY = "json"
        const val PROTOCOL = 1
        val COMMANDS = listOf("open", "search", "read", "click", "back")

        /** Same answers as shared/addon/lib/companion.js. */
        fun handle(request: String?, version: String): JSONObject {
            val m = try { JSONObject(request ?: "") } catch (_: Exception) {
                return JSONObject().put("ok", false).put("error", "bad-message")
            }
            val type = m.optString("type")
            return when {
                type == "hello" -> JSONObject().put("ok", true).put("neox", version).put("protocol", PROTOCOL)
                    .put("commands", JSONArray())
                type in COMMANDS -> JSONObject().put("ok", false).put("error", "not-available")
                    .put("detail", "NEOX $version does not run companion commands yet.")
                else -> JSONObject().put("ok", false).put("error", "unknown-command")
            }
        }
    }
}
