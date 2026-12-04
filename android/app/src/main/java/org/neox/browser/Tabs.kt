package org.neox.browser

import android.util.Base64
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse

/** One tab: a GeckoSession and what NEOX shows about it. Private tabs keep nothing after closing. */
class Tab(val id: Long, val session: GeckoSession, val private: Boolean) {
    val url = MutableStateFlow("")
    val title = MutableStateFlow("")
    val progress = MutableStateFlow(0)
    val canGoBack = MutableStateFlow(false)
    val canGoForward = MutableStateFlow(false)
    val secure = MutableStateFlow(false)
    /** The last load was held back because Tor wasn't ready; it reloads when Tor is. */
    var waitingForTor: String? = null
}

/** A question a page asks (alert, confirm, prompt, choice); the UI answers it with [respond]. */
sealed class PagePrompt {
    abstract val tab: Tab
    data class Alert(override val tab: Tab, val title: String?, val message: String?, val respond: () -> Unit) : PagePrompt()
    data class Confirm(override val tab: Tab, val title: String?, val message: String?, val respond: (Boolean) -> Unit) : PagePrompt()
    data class Text(override val tab: Tab, val title: String?, val message: String?, val value: String?,
                    val respond: (String?) -> Unit) : PagePrompt()
    data class Choose(override val tab: Tab, val title: String?, val options: List<Pair<String, String>>,
                      val respond: (String?) -> Unit) : PagePrompt()
}

/** NEOX's tabs. Everything runs on the main thread, as GeckoView's delegates do. */
class Tabs(private val engine: Engine, private val downloads: Downloads) {
    private var nextId = 1L
    private val scope = MainScope()

    init {
        // private tabs opened while Tor was still connecting load once it is ready
        scope.launch {
            engine.torState.collect { t ->
                if (t.state != "on") return@collect
                for (tab in _tabs.value.filter { it.private && it.waitingForTor != null }) {
                    val url = tab.waitingForTor!!
                    tab.waitingForTor = null
                    load(tab, url)
                }
            }
        }
    }
    private val _tabs = MutableStateFlow<List<Tab>>(emptyList())
    val tabs: StateFlow<List<Tab>> = _tabs
    private val _current = MutableStateFlow<Tab?>(null)
    val current: StateFlow<Tab?> = _current
    private val _prompt = MutableStateFlow<PagePrompt?>(null)
    val prompt: StateFlow<PagePrompt?> = _prompt
    private val _message = MutableStateFlow<String?>(null)
    /** A short note for the user (for example "Saved to Downloads"); the UI clears it after showing. */
    val message: StateFlow<String?> = _message

    fun clearMessage() { _message.value = null }

    fun open(url: String?, private: Boolean = false, select: Boolean = true): Tab {
        val tab = Tab(nextId++, engine.newSession(private), private)
        attach(tab)
        _tabs.value = _tabs.value + tab
        if (select) _current.value = tab
        load(tab, url ?: engine.home.value ?: ABOUT_BLANK)
        return tab
    }

    fun load(tab: Tab, url: String) {
        tab.url.value = url
        tab.session.loadUri(url)
    }

    fun select(tab: Tab) { if (tab in _tabs.value) _current.value = tab }

    fun close(tab: Tab) {
        val list = _tabs.value
        val at = list.indexOf(tab)
        if (at < 0) return
        _tabs.value = list - tab
        if (_current.value == tab) _current.value = _tabs.value.getOrNull(at.coerceAtMost(_tabs.value.size - 1))
        if (_prompt.value?.tab == tab) _prompt.value = null
        tab.session.close()
        // Tor for private tabs stops once no private tab is left
        if (tab.private && _tabs.value.none { it.private }) engine.torTabsOff()
    }

    fun closeAllPrivate() { _tabs.value.filter { it.private }.forEach(::close) }

    private fun answer(p: PagePrompt) { if (_prompt.value == p) _prompt.value = null }

    private fun attach(tab: Tab) {
        val s = tab.session
        s.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(session: GeckoSession, url: String?,
                                          perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
                                          hasUserGesture: Boolean) {
                tab.url.value = url ?: ""
            }
            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) { tab.canGoBack.value = canGoBack }
            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) { tab.canGoForward.value = canGoForward }

            // window.open and target=_blank: a new tab of the same kind
            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession> {
                val t = Tab(nextId++, GeckoSession(session.settings), tab.private)
                attach(t)
                _tabs.value = _tabs.value + t
                _current.value = t
                return GeckoResult.fromValue(t.session)
            }

            // a page that couldn't load: NEOX's own short explanation instead of a blank tab
            override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String> {
                val torNotReady = tab.private && engine.torTabs.value && engine.torState.value.state != "on"
                if (torNotReady && uri != null) tab.waitingForTor = uri
                val why = when {
                    torNotReady -> "Tor is still connecting. This page opens by itself when Tor is ready."
                    error.category == WebRequestError.ERROR_CATEGORY_SECURITY ->
                        "The site's security certificate isn't valid, so NEOX didn't open it."
                    error.code == WebRequestError.ERROR_UNKNOWN_HOST -> "NEOX couldn't find this site. Check the address."
                    error.code == WebRequestError.ERROR_OFFLINE -> "This phone is offline."
                    error.category == WebRequestError.ERROR_CATEGORY_PROXY ->
                        "NEOX held this page back: the VPN or Tor isn't connected."
                    else -> "NEOX couldn't open this page (error ${error.code})."
                }
                return GeckoResult.fromValue(errorPage(uri ?: "", why))
            }

            override fun onLoadRequest(session: GeckoSession,
                                       request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny>? {
                // only web pages, NEOX's own pages and data are opened; other schemes are refused
                val scheme = request.uri.substringBefore(':').lowercase()
                return if (scheme in OPENABLE) null else GeckoResult.deny()
            }
        }
        s.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) { tab.progress.value = 5 }
            override fun onPageStop(session: GeckoSession, success: Boolean) { tab.progress.value = 100 }
            override fun onProgressChange(session: GeckoSession, progress: Int) { tab.progress.value = progress }
            override fun onSecurityChange(session: GeckoSession, info: GeckoSession.ProgressDelegate.SecurityInformation) {
                tab.secure.value = info.isSecure
            }
        }
        s.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) { tab.title.value = title ?: "" }
            override fun onCloseRequest(session: GeckoSession) { close(tab) }
            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                _message.value = downloads.save(response) { note -> _message.value = note }
            }
            override fun onCrash(session: GeckoSession) {
                _message.value = "This page crashed. Reloading."
                session.open(engine.runtime)
                session.reload()
            }
            override fun onKill(session: GeckoSession) {
                session.open(engine.runtime)
                session.reload()
            }
        }
        s.promptDelegate = object : GeckoSession.PromptDelegate {
            override fun onAlertPrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.AlertPrompt):
                GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val r = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                lateinit var p: PagePrompt
                p = PagePrompt.Alert(tab, prompt.title, prompt.message) { answer(p); r.complete(prompt.dismiss()) }
                _prompt.value = p
                return r
            }

            override fun onButtonPrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.ButtonPrompt):
                GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val r = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                lateinit var p: PagePrompt
                p = PagePrompt.Confirm(tab, prompt.title, prompt.message) { ok ->
                    answer(p)
                    r.complete(prompt.confirm(if (ok) GeckoSession.PromptDelegate.ButtonPrompt.Type.POSITIVE
                                              else GeckoSession.PromptDelegate.ButtonPrompt.Type.NEGATIVE))
                }
                _prompt.value = p
                return r
            }

            override fun onTextPrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.TextPrompt):
                GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val r = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                lateinit var p: PagePrompt
                p = PagePrompt.Text(tab, prompt.title, prompt.message, prompt.defaultValue) { text ->
                    answer(p)
                    r.complete(if (text == null) prompt.dismiss() else prompt.confirm(text))
                }
                _prompt.value = p
                return r
            }

            override fun onChoicePrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.ChoicePrompt):
                GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val r = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                val flat = prompt.choices.flatMap { c -> if (c.items != null) c.items!!.toList() else listOf(c) }
                    .filter { !it.separator && !it.disabled }
                lateinit var p: PagePrompt
                p = PagePrompt.Choose(tab, prompt.title, flat.map { it.id to it.label }) { id ->
                    answer(p)
                    val c = flat.firstOrNull { it.id == id }
                    r.complete(if (c == null) prompt.dismiss() else prompt.confirm(c))
                }
                _prompt.value = p
                return r
            }
        }
    }

    private fun errorPage(uri: String, why: String): String {
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        val html = """<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width">
            <title>Couldn't open this page</title>
            <body style="background:#0B0F1A;color:#E8ECF8;font:16px sans-serif;padding:32px">
            <h2>Couldn't open this page</h2><p>${esc(why)}</p>
            <p style="color:#9AA3BF;word-break:break-all">${esc(uri)}</p></body>""".trimIndent()
        return "data:text/html;base64," + Base64.encodeToString(html.toByteArray(), Base64.NO_WRAP)
    }

    companion object {
        const val ABOUT_BLANK = "about:blank"
        val OPENABLE = setOf("http", "https", "about", "data", "blob", "moz-extension", "resource", "view-source")
    }
}
