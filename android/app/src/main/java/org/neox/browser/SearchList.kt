package org.neox.browser

import android.content.Context
import org.json.JSONObject
import java.net.URLEncoder

/**
 * NEOX's search providers (shared/search.json, the same list the desktop uses) and the address box
 * rules. Keep resolve() in step with shared/addon/lib/search.js: the unit tests check both against
 * the same cases.
 */
class SearchList(val default: String, val engines: List<Engine>) {
    data class Engine(val id: String, val name: String, val search: String, val param: String,
                      val home: String, val about: String)

    fun byId(id: String?): Engine = engines.firstOrNull { it.id == id } ?: engines.first { it.id == default }

    // like URLSearchParams in the add-on: spaces become "+", everything else is percent-encoded
    fun searchUrl(engine: Engine, query: String): String =
        engine.search + (if ('?' in engine.search) "&" else "?") + engine.param + "=" +
            URLEncoder.encode(query.trim(), "UTF-8")

    /** What the address box opens for this text, with this engine. */
    fun resolve(engineId: String?, text: String): String =
        if (isAddress(text)) toAddress(text) else searchUrl(byId(engineId), text)

    companion object {
        private val ADDRESS = Regex(
            "^(https?://)?(localhost|\\d{1,3}(\\.\\d{1,3}){3}|[\\w-]+(\\.[\\w-]+)*\\.[a-z][\\w-]*)(:\\d+)?(/\\S*)?$",
            RegexOption.IGNORE_CASE)
        private val LOCAL = Regex("^(localhost|\\d{1,3}(\\.\\d{1,3}){3})([:/]|$)", RegexOption.IGNORE_CASE)

        fun isAddress(text: String): Boolean {
            val v = text.trim()
            return v.isNotEmpty() && !v.any { it.isWhitespace() } && ADDRESS.matches(v)
        }

        fun toAddress(text: String): String {
            val v = text.trim()
            if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(v)) return v
            return (if (LOCAL.containsMatchIn(v)) "http://" else "https://") + v
        }

        fun parse(json: String): SearchList {
            val o = JSONObject(json)
            val arr = o.getJSONArray("engines")
            val engines = (0 until arr.length()).map { i ->
                val e = arr.getJSONObject(i)
                Engine(e.getString("id"), e.getString("name"), e.getString("search"), e.getString("param"),
                    e.optString("home"), e.optString("about"))
            }
            return SearchList(o.getString("default"), engines)
        }

        fun fromAssets(context: Context): SearchList =
            parse(context.assets.open("extensions/neox/search.json").bufferedReader().use { it.readText() })
    }
}
