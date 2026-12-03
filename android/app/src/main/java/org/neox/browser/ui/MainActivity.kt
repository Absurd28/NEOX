package org.neox.browser.ui

import android.app.SearchManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.mozilla.geckoview.GeckoView
import org.neox.browser.NeoxApp
import org.neox.browser.SearchList
import org.neox.browser.Tab

enum class Sheet { None, Tabs, Shields, Vpn, Settings }

class MainActivity : ComponentActivity() {
    private val app get() = application as NeoxApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (app.tabs.tabs.value.isEmpty()) app.tabs.open(urlFrom(intent))
        else urlFrom(intent)?.let { app.tabs.open(it) }
        setContent { NeoxTheme { Browser(app) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        urlFrom(intent)?.let { app.tabs.open(it) }
    }

    /** A link another app opened, or a web search it asked for. */
    private fun urlFrom(intent: Intent?): String? = when (intent?.action) {
        Intent.ACTION_VIEW -> intent.dataString?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        Intent.ACTION_WEB_SEARCH -> intent.getStringExtra(SearchManager.QUERY)?.takeIf { it.isNotBlank() }
            ?.let { app.search.resolve(app.store.search, it) }
        else -> null
    }
}

@Composable
fun Browser(app: NeoxApp) {
    val tabs = app.tabs
    val current by tabs.current.collectAsState()
    val all by tabs.tabs.collectAsState()
    val prompt by tabs.prompt.collectAsState()
    val message by tabs.message.collectAsState()
    var sheet by remember { mutableStateOf(Sheet.None) }
    var chosen by remember { mutableStateOf(app.store.search != null) }

    if (!chosen) {
        SearchChooser(app.search) { id -> app.engine.setSearch(id); chosen = true }
        return
    }

    val tab = current
    val canGoBack by (tab?.canGoBack ?: remember { kotlinx.coroutines.flow.MutableStateFlow(false) }).collectAsState()
    BackHandler(enabled = sheet != Sheet.None || canGoBack || (tab?.private == true)) {
        when {
            sheet != Sheet.None -> sheet = Sheet.None
            canGoBack -> tab?.session?.goBack()
            tab != null -> tabs.close(tab)
        }
    }

    Column(Modifier.fillMaxSize().background(Neox.Night).statusBarsPadding().navigationBarsPadding().imePadding()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (tab != null) {
                AndroidView(
                    factory = { GeckoView(it) },
                    update = { view ->
                        if (view.session !== tab.session) {
                            view.releaseSession()
                            view.setSession(tab.session)
                        }
                    },
                    modifier = Modifier.fillMaxSize().testTag("page"),
                )
            }
        }
        if (tab != null) AddressBar(app, tab, all.size, onSheet = { sheet = it })
    }

    when (sheet) {
        Sheet.Tabs -> TabsSheet(app, onDone = { sheet = Sheet.None })
        Sheet.Shields -> ShieldsSheet(app, onDone = { sheet = Sheet.None })
        Sheet.Vpn -> VpnSheet(app, onDone = { sheet = Sheet.None })
        Sheet.Settings -> SettingsSheet(app, onSheet = { sheet = it }, onDone = { sheet = Sheet.None })
        Sheet.None -> {}
    }
    prompt?.let { PromptDialog(it) }
    message?.let { m -> Toast(m) { tabs.clearMessage() } }
}

/** The bottom bar: progress, address box, Shields, tabs and the menu. */
@Composable
fun AddressBar(app: NeoxApp, tab: Tab, count: Int, onSheet: (Sheet) -> Unit) {
    val url by tab.url.collectAsState()
    val progress by tab.progress.collectAsState()
    val secure by tab.secure.collectAsState()
    val home by app.engine.home.collectAsState()
    val shields by app.engine.shields.collectAsState()
    val tor by app.tor.state.collectAsState()
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    var editing by remember { mutableStateOf(false) }
    val onHome = home != null && url == home
    var text by remember(url, editing) { mutableStateOf(if (editing && !onHome) url else "") }

    Surface(color = Neox.Panel, tonalElevation = 2.dp) {
        Column {
            if (progress in 1..99) {
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = if (tab.private) Neox.Private else Neox.Cyan, trackColor = Neox.Panel)
            } else Spacer(Modifier.height(2.dp))
            Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                val shown = when {
                    editing -> null
                    onHome -> null
                    else -> url.removePrefix("https://").removePrefix("http://").removeSuffix("/")
                }
                TextField(
                    value = if (editing) text else (shown ?: ""),
                    onValueChange = { text = it },
                    singleLine = true,
                    placeholder = { Text(if (tab.private) "Private search or address" else "Search or enter address",
                        color = Neox.Muted, maxLines = 1) },
                    leadingIcon = {
                        when {
                            tab.private -> Icon(Icons.Rounded.VisibilityOff, "Private tab with Tor", tint = Neox.Private)
                            secure && !onHome && !editing -> Icon(Icons.Rounded.Lock, "Secure connection", tint = Neox.Good)
                            else -> Icon(Icons.Rounded.Search, null, tint = Neox.Muted)
                        }
                    },
                    supportingText = if (tab.private && tor.state != "on") {
                        { Text(torLine(tor.state, tor.error), fontSize = 11.sp, color = Neox.Warn) }
                    } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = {
                        if (text.isNotBlank()) app.tabs.load(tab, app.search.resolve(app.store.search, text))
                        focus.clearFocus()
                    }),
                    shape = RoundedCornerShape(18.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Neox.PanelHigh, unfocusedContainerColor = Neox.PanelHigh,
                        focusedIndicatorColor = Neox.Night.copy(alpha = 0f), unfocusedIndicatorColor = Neox.Night.copy(alpha = 0f),
                    ),
                    modifier = Modifier.weight(1f).focusRequester(requester).testTag("address")
                        .onFocusChanged { editing = it.isFocused },
                )
                IconButton(onClick = { onSheet(Sheet.Shields) }, modifier = Modifier.testTag("shields")) {
                    Icon(Icons.Rounded.Shield, "Shields", tint = if (shields == true) Neox.Violet else Neox.Muted)
                }
                IconButton(onClick = { onSheet(Sheet.Tabs) }, modifier = Modifier.testTag("tabs")) {
                    Box(Modifier.size(26.dp).clip(RoundedCornerShape(8.dp))
                        .background(if (tab.private) Neox.Private.copy(alpha = .25f) else Neox.PanelHigh),
                        contentAlignment = Alignment.Center) {
                        Text(if (count > 99) "∞" else "$count", fontSize = 13.sp, color = Neox.Text)
                    }
                }
                IconButton(onClick = { onSheet(Sheet.Settings) }, modifier = Modifier.testTag("menu")) {
                    Icon(Icons.Rounded.MoreVert, "Menu", tint = Neox.Text)
                }
            }
        }
    }
}

fun torLine(state: String, error: String?): String = when (state) {
    "starting" -> "Connecting to Tor… pages wait until it's ready"
    "error" -> "Tor: ${error ?: "couldn't connect"}. Pages are held back."
    else -> "Tor is off. Pages are held back."
}

/** First run: pick a search engine. Skipping picks the default (Startpage). */
@Composable
fun SearchChooser(search: SearchList, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxSize().background(Neox.Night).statusBarsPadding().navigationBarsPadding().padding(24.dp)) {
        Spacer(Modifier.height(24.dp))
        Text("Welcome to NEOX", style = MaterialTheme.typography.headlineMedium, color = Neox.Text)
        Spacer(Modifier.height(8.dp))
        Text("Choose how you search. None of these track you; you can change it any time in Settings.",
            color = Neox.Muted)
        Spacer(Modifier.height(20.dp))
        for (e in search.engines) {
            Surface(onClick = { onPick(e.id) }, color = Neox.Panel, shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp).testTag("engine-${e.id}")) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(e.name, color = Neox.Text, style = MaterialTheme.typography.titleMedium)
                        if (e.id == search.default) {
                            Spacer(Modifier.width(8.dp))
                            Text("Default", color = Neox.Cyan, fontSize = 12.sp)
                        }
                    }
                    if (e.about.isNotBlank()) Text(e.about, color = Neox.Muted, fontSize = 13.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Spacer(Modifier.weight(1f))
        androidx.compose.material3.TextButton(onClick = { onPick(search.default) },
            modifier = Modifier.align(Alignment.End).testTag("skip")) {
            Text("Skip (use ${search.byId(search.default).name})")
        }
    }
}
