package org.neox.browser.ui

import android.app.Activity
import android.widget.Toast as AndroidToast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.neox.browser.BuildConfig
import org.neox.browser.NeoxApp
import org.neox.browser.PagePrompt
import org.neox.browser.VpnController

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NeoxSheet(title: String, onDone: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDone, containerColor = Neox.Panel) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = Neox.Text)
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun Note(text: String, color: androidx.compose.ui.graphics.Color = Neox.Muted) =
    Text(text, color = color, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))

// ---------------------------------------------------------------------------------------- tabs

@Composable
fun TabsSheet(app: NeoxApp, onDone: () -> Unit) {
    val tabs = app.tabs
    val all by tabs.tabs.collectAsState()
    val current by tabs.current.collectAsState()
    val home by app.engine.home.collectAsState()
    NeoxSheet("Tabs", onDone) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { tabs.open(null); onDone() }, modifier = Modifier.testTag("new-tab")) {
                Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(6.dp)); Text("New tab")
            }
            OutlinedButton(onClick = { app.engine.torTabsOn(); tabs.open(null, private = true); onDone() },
                modifier = Modifier.testTag("new-private-tab")) {
                Icon(Icons.Rounded.VisibilityOff, null, tint = Neox.Private); Spacer(Modifier.width(6.dp))
                Text("Private tab with Tor")
            }
        }
        Note("Private tabs go through Tor and keep no history, cookies or cache after you close them.")
        LazyColumn(Modifier.padding(top = 8.dp)) {
            items(all, key = { it.id }) { t ->
                val title by t.title.collectAsState()
                val url by t.url.collectAsState()
                Surface(onClick = { tabs.select(t); onDone() }, shape = RoundedCornerShape(14.dp),
                    color = if (t == current) Neox.PanelHigh else Neox.Panel,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (t.private) Icon(Icons.Rounded.VisibilityOff, "Private", tint = Neox.Private,
                            modifier = Modifier.padding(end = 8.dp))
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            Text(title.ifBlank { if (url == home) "NEOX Home" else url },
                                color = Neox.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(url, color = Neox.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = {
                            tabs.close(t)
                            if (tabs.tabs.value.isEmpty()) tabs.open(null)
                        }) { Icon(Icons.Rounded.Close, "Close tab", tint = Neox.Muted) }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------- Shields

@Composable
fun ShieldsSheet(app: NeoxApp, onDone: () -> Unit) {
    val shields by app.engine.shields.collectAsState()
    NeoxSheet("Shields", onDone) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Block trackers and ads", color = Neox.Text)
                Note(when (shields) {
                    null -> "Checking…"
                    true -> "On: uBlock Origin blocks ads, trackers and known bad sites."
                    false -> "Off: pages load everything they ask for."
                })
            }
            Switch(checked = shields == true, enabled = shields != null,
                onCheckedChange = { app.engine.setShields(it) }, modifier = Modifier.testTag("shields-switch"))
        }
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Neox.Line)
        Text("Always on in NEOX", color = Neox.Text)
        Note("• HTTPS-only: pages load over encrypted connections or NEOX asks first\n" +
            "• Strict tracking protection and isolated third-party cookies\n" +
            "• Fingerprinting protection\n" +
            "• Global Privacy Control: sites are told not to sell or share your data\n" +
            "• Tracking parameters removed from links\n" +
            "• Encrypted DNS (Quad9)")
    }
}

// ----------------------------------------------------------------------------------------- VPN

@Composable
fun VpnSheet(app: NeoxApp, onDone: () -> Unit) {
    val vpn = app.vpn
    val store = app.store
    val state by vpn.state.collectAsState()
    val context = LocalContext.current
    var configs by remember { mutableStateOf(store.wireguardConfigs()) }
    var scope by remember { mutableStateOf(store.vpnScope) }
    var hop by remember { mutableIntStateOf(store.hopMinutes) }
    var pending by remember { mutableStateOf<String?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val id = pending
        pending = null
        if (r.resultCode == Activity.RESULT_OK && id != null) vpn.connectWireguard(id)
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val text = context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
            VpnController.parse(text, false, context.packageName)          // throws if it isn't a valid config
            val name = uri.lastPathSegment?.substringAfterLast('/')?.removeSuffix(".conf") ?: "WireGuard"
            store.addWireguard(name, text)
            configs = store.wireguardConfigs()
            importError = null
        } catch (e: Exception) {
            importError = "That file isn't a WireGuard config: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    fun connect(id: String) {
        val ask = vpn.permissionIntent()
        if (ask == null) vpn.connectWireguard(id) else { pending = id; permission.launch(ask) }
    }

    NeoxSheet("VPN", onDone) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            val (line, color) = when {
                state.held -> "Pages are held back: the VPN dropped. Turn it off to browse without it." to Neox.Bad
                state.phase == "up" -> "Connected: ${state.name ?: state.kind}" to Neox.Good
                state.phase == "connecting" -> "Connecting to ${state.name ?: state.kind}…" to Neox.Warn
                state.phase == "error" -> "Error: ${state.error}" to Neox.Bad
                else -> "Off" to Neox.Muted
            }
            Text(line, color = color, modifier = Modifier.testTag("vpn-state"))
            if (state.kind != "off" || state.held) {
                Button(onClick = { vpn.disconnect() }, modifier = Modifier.padding(top = 8.dp).testTag("vpn-off")) {
                    Text("Turn the VPN off")
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Neox.Line)

            Text("What goes through the VPN", color = Neox.Text)
            val off = state.kind == "off"
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = scope == "neox", enabled = off, onClick = { scope = "neox"; store.vpnScope = "neox" })
                Text("Only NEOX (with a kill switch)", color = Neox.Text)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = scope == "phone", enabled = off, onClick = { scope = "phone"; store.vpnScope = "phone" })
                Text("The whole phone (WireGuard only)", color = Neox.Text)
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Neox.Line)

            Text("Tor", color = Neox.Text)
            Note("NEOX's pages go through the Tor network. Only NEOX; slower, but hides where you are.")
            OutlinedButton(onClick = { vpn.connectTor() }, enabled = off, modifier = Modifier.testTag("vpn-tor")) {
                Text("Connect through Tor")
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Neox.Line)

            Text("WireGuard", color = Neox.Text)
            Note("Import the .conf file from your VPN provider or your own server. It stays on this phone.")
            for (c in configs) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(c.name, color = Neox.Text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = { connect(c.id) }, enabled = off) { Text("Connect") }
                    IconButton(onClick = { store.removeWireguard(c.id); configs = store.wireguardConfigs() }, enabled = off) {
                        Icon(Icons.Rounded.Delete, "Remove ${c.name}", tint = Neox.Muted)
                    }
                }
            }
            OutlinedButton(onClick = { importer.launch(arrayOf("*/*")) }, modifier = Modifier.testTag("vpn-import")) {
                Text("Import a WireGuard config")
            }
            importError?.let { Note(it, Neox.Bad) }
            if (configs.size > 1) {
                Spacer(Modifier.height(8.dp))
                Text("Hop to the next config", color = Neox.Text)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (m in listOf(0, 5, 15, 30, 60)) {
                        FilterChip(selected = hop == m, enabled = off, onClick = { hop = m; store.hopMinutes = m },
                            label = { Text(if (m == 0) "Never" else "$m min") })
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------ settings

@Composable
fun SettingsSheet(app: NeoxApp, onSheet: (Sheet) -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    var search by remember { mutableStateOf(app.store.search ?: app.search.default) }
    NeoxSheet("NEOX", onDone) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onSheet(Sheet.Vpn) }, modifier = Modifier.testTag("open-vpn")) { Text("VPN") }
                OutlinedButton(onClick = { onSheet(Sheet.Shields) }) { Text("Shields") }
                OutlinedButton(onClick = {
                    app.engine.clearData().accept({
                        AndroidToast.makeText(context, "Cookies, site data, cache and history cleared.", AndroidToast.LENGTH_SHORT).show()
                    }, { _ -> })
                }) { Text("Clear data") }
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Neox.Line)
            Text("Search engine", color = Neox.Text)
            for (e in app.search.engines) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = search == e.id, onClick = { search = e.id; app.engine.setSearch(e.id) },
                        modifier = Modifier.testTag("search-${e.id}"))
                    Text(e.name, color = Neox.Text)
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Neox.Line)
            Text("About NEOX ${BuildConfig.VERSION_NAME}", color = Neox.Text)
            Note("NEOX's own interface and privacy features on the Gecko engine (Mozilla, MPL-2.0).\n" +
                "Shields: uBlock Origin (GPL-3.0). Tor: tor-android (BSD-3-Clause). " +
                "WireGuard (Apache-2.0). NEOX itself: MPL-2.0.")
        }
    }
}

// ------------------------------------------------------------------------------ page questions

@Composable
fun PromptDialog(p: PagePrompt) {
    when (p) {
        is PagePrompt.Alert -> AlertDialog(onDismissRequest = p.respond,
            title = p.title?.takeIf { it.isNotBlank() }?.let { { Text(it) } },
            text = { Text(p.message ?: "") },
            confirmButton = { TextButton(onClick = p.respond) { Text("OK") } })
        is PagePrompt.Confirm -> AlertDialog(onDismissRequest = { p.respond(false) },
            title = p.title?.takeIf { it.isNotBlank() }?.let { { Text(it) } },
            text = { Text(p.message ?: "") },
            confirmButton = { TextButton(onClick = { p.respond(true) }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { p.respond(false) }) { Text("Cancel") } })
        is PagePrompt.Text -> {
            var value by remember(p) { mutableStateOf(p.value ?: "") }
            AlertDialog(onDismissRequest = { p.respond(null) },
                title = p.title?.takeIf { it.isNotBlank() }?.let { { Text(it) } },
                text = {
                    Column {
                        p.message?.let { Text(it) }
                        OutlinedTextField(value = value, onValueChange = { value = it }, singleLine = true)
                    }
                },
                confirmButton = { TextButton(onClick = { p.respond(value) }) { Text("OK") } },
                dismissButton = { TextButton(onClick = { p.respond(null) }) { Text("Cancel") } })
        }
        is PagePrompt.Choose -> AlertDialog(onDismissRequest = { p.respond(null) },
            title = p.title?.takeIf { it.isNotBlank() }?.let { { Text(it) } },
            text = {
                LazyColumn {
                    items(p.options) { (id, label) ->
                        TextButton(onClick = { p.respond(id) }, modifier = Modifier.fillMaxWidth()) { Text(label) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { p.respond(null) }) { Text("Cancel") } })
    }
}

/** A short note from NEOX (a download finished, a page crashed). */
@Composable
fun Toast(message: String, onShown: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(message) {
        AndroidToast.makeText(context, message, AndroidToast.LENGTH_SHORT).show()
        onShown()
    }
}
