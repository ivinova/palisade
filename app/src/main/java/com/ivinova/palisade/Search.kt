package com.ivinova.palisade

import android.content.SharedPreferences
import java.net.URLEncoder

object Search {
    val engines = linkedMapOf(
        "DuckDuckGo" to "https://duckduckgo.com/?q=%s",
        "Google" to "https://www.google.com/search?q=%s",
        "Brave Search" to "https://search.brave.com/search?q=%s",
        "Startpage" to "https://www.startpage.com/do/search?query=%s",
        "Bing" to "https://www.bing.com/search?q=%s",
    )

    fun engine(p: SharedPreferences): String =
        p.getString("engine", null)?.takeIf { it in engines } ?: "DuckDuckGo"

    private val schemes = listOf("http://", "https://", "about:", "file:", "data:", "view-source:", "moz-extension:", "resource:")
    private val ipv4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
    private val hostChars = Regex("""^[\p{L}0-9.-]+$""")

    /** Turns address-bar input into a URL: either the address itself or a search with [engine]. */
    fun toUrl(p: SharedPreferences, input: String, engine: String = engine(p)): String {
        val t = input.trim()
        val lower = t.lowercase()
        if (schemes.any { lower.startsWith(it) }) return t
        if (!t.contains(' ')) {
            val host = t.substringBefore('/').substringBefore('?').substringBefore(':')
            if (host == "localhost" || ipv4.matches(host)) return "http://$t"
            if (host.contains('.') && !host.startsWith('.') && !host.endsWith('.') && hostChars.matches(host)) return "https://$t"
        }
        return search(engine, t)
    }

    fun isWeb(url: String) = url.substringBefore(':').lowercase() in setOf("http", "https")

    /** Like [toUrl] for text from another app: anything that isn't a web address becomes a search. */
    fun toWebUrl(p: SharedPreferences, input: String): String =
        toUrl(p, input).takeIf { isWeb(it) } ?: search(engine(p), input)

    /** Always a search, even if [query] looks like an address (the engine picker asked for this engine). */
    fun search(engine: String, query: String): String =
        (engines[engine] ?: engines.getValue("DuckDuckGo")).replace("%s", URLEncoder.encode(query.trim(), "UTF-8"))

    /** Pulls the first http(s) link out of shared text, if any. */
    fun extractUrl(text: String): String? = Regex("""https?://\S+""").find(text)?.value
}
