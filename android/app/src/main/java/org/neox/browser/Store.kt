package org.neox.browser

import android.content.Context
import java.io.File
import java.util.UUID

/** What NEOX remembers: the chosen search engine, VPN settings and the user's WireGuard configs. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("neox", Context.MODE_PRIVATE)
    private val wgDir = File(context.noBackupFilesDir, "wireguard").apply { mkdirs() }

    var search: String?
        get() = prefs.getString("search", null)
        set(v) = prefs.edit().putString("search", v).apply()

    /** "neox" (only NEOX goes through the VPN) or "phone" (the whole phone). */
    var vpnScope: String
        get() = prefs.getString("vpnScope", "neox") ?: "neox"
        set(v) = prefs.edit().putString("vpnScope", v).apply()

    /** Minutes between hops to the next WireGuard config; 0 = no hopping. */
    var hopMinutes: Int
        get() = prefs.getInt("hopMinutes", 0)
        set(v) = prefs.edit().putInt("hopMinutes", v.coerceIn(0, 240)).apply()

    /** The VPN dropped while "only NEOX" was on: keep holding pages back until the user turns it off. */
    var vpnHeld: Boolean
        get() = prefs.getBoolean("vpnHeld", false)
        set(v) = prefs.edit().putBoolean("vpnHeld", v).apply()

    data class WgConfig(val id: String, val name: String, val text: String)

    fun wireguardConfigs(): List<WgConfig> =
        (wgDir.listFiles { f -> f.name.endsWith(".conf") } ?: emptyArray())
            .sortedBy { it.lastModified() }
            .map { f ->
                val id = f.name.removeSuffix(".conf")
                WgConfig(id, prefs.getString("wgName.$id", id) ?: id, f.readText())
            }

    fun addWireguard(name: String, text: String): WgConfig {
        val id = UUID.randomUUID().toString().substring(0, 8)
        File(wgDir, "$id.conf").writeText(text)
        prefs.edit().putString("wgName.$id", name.ifBlank { "WireGuard $id" }).apply()
        return WgConfig(id, name, text)
    }

    fun removeWireguard(id: String) {
        File(wgDir, "$id.conf").delete()
        prefs.edit().remove("wgName.$id").apply()
    }
}
