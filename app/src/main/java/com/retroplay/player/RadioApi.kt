package com.retroplay.player

import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Una stazione trovata nel catalogo gratuito Radio Browser (radio-browser.info). */
data class Station(
    val name: String,
    val url: String,
    val country: String,
    val codec: String,
    val kbps: Int,
    val tags: String,
)

/**
 * Accesso alle web radio: ricerca nel catalogo Radio Browser e lettura dei link
 * .m3u / .pls. Tutte le funzioni fanno rete: vanno chiamate fuori dal thread principale.
 */
object RadioApi {
    private const val AGENT = "RetroPlay/1.6 (github.com/officine-venete/retroplay)"
    // "all" sceglie un server a caso tra quelli attivi; gli altri sono riserve
    private val SERVERS = listOf(
        "all.api.radio-browser.info",
        "de1.api.radio-browser.info",
        "fi1.api.radio-browser.info",
        "de2.api.radio-browser.info",
    )

    /** Testo vuoto = le radio italiane più ascoltate. */
    fun search(query: String): List<Station> {
        val q = query.trim()
        val params = buildString {
            append("limit=60&hidebroken=true&order=clickcount&reverse=true")
            if (q.isEmpty()) append("&countrycode=IT")
            else append("&name=").append(URLEncoder.encode(q, "UTF-8"))
        }
        var last: Exception? = null
        for (host in SERVERS) {
            try {
                val body = get("https://$host/json/stations/search?$params")
                return parse(body).ifEmpty {
                    // nessun nome corrisponde: prova come genere (es. "jazz", "rock")
                    if (q.isEmpty()) emptyList()
                    else parse(get("https://$host/json/stations/search?limit=60&hidebroken=true&order=clickcount&reverse=true&tag=" +
                        URLEncoder.encode(q.lowercase(), "UTF-8")))
                }
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: Exception("Catalogo radio non raggiungibile")
    }

    private fun parse(body: String): List<Station> {
        val arr = JSONArray(body)
        val out = ArrayList<Station>()
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val url = o.optString("url_resolved").ifBlank { o.optString("url") }
            val name = o.optString("name").trim()
            if (url.isBlank() || name.isBlank() || !seen.add(url)) continue
            out.add(Station(
                name = name,
                url = url,
                country = o.optString("countrycode"),
                codec = o.optString("codec"),
                kbps = o.optInt("bitrate", 0),
                tags = o.optString("tags").split(',').take(3).joinToString(", ") { it.trim() },
            ))
        }
        return out
    }

    /**
     * Se il link è una playlist (.m3u, .m3u8 semplice, .pls) restituisce il primo flusso che contiene,
     * altrimenti il link stesso.
     */
    fun resolve(link: String): String {
        val url = link.trim()
        val path = url.substringBefore('?').lowercase()
        if (!(path.endsWith(".m3u") || path.endsWith(".pls"))) return url
        val body = get(url)
        for (raw in body.lines()) {
            val line = raw.trim()
            val candidate = when {
                line.startsWith("http", ignoreCase = true) -> line
                line.startsWith("File", ignoreCase = true) && line.contains('=') -> line.substringAfter('=').trim()
                else -> null
            }
            if (candidate != null && candidate.startsWith("http", ignoreCase = true)) return candidate
        }
        throw Exception("Nessun flusso audio nella playlist")
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 10000
            c.setRequestProperty("User-Agent", AGENT)
            c.instanceFollowRedirects = true
            if (c.responseCode !in 200..299) throw Exception("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText().take(2_000_000) }
        } finally {
            c.disconnect()
        }
    }
}
