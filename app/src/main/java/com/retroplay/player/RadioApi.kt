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
    private const val AGENT = "RetroPlay/1.8 (github.com/officine-venete/retroplay)"
    // "all" sceglie un server a caso tra quelli attivi; gli altri sono riserve
    private val SERVERS = listOf(
        "all.api.radio-browser.info",
        "de1.api.radio-browser.info",
        "fi1.api.radio-browser.info",
        "de2.api.radio-browser.info",
    )

    /** Generi proposti a tasti: etichetta italiana → tag del catalogo. */
    val GENRES = listOf(
        "Jazz" to "jazz", "Rock" to "rock", "Classica" to "classical", "Lounge" to "lounge",
        "Chillout" to "chillout", "Anni '80" to "80s", "Anni '70" to "70s", "Elettronica" to "electronic",
        "Ambient" to "ambient", "Blues" to "blues", "Soul" to "soul", "Funk" to "funk",
        "Reggae" to "reggae", "Metal" to "metal", "Folk" to "folk", "Country" to "country",
        "Latina" to "latin", "Hip hop" to "hiphop", "Indie" to "indie", "Oldies" to "oldies",
        "Piano" to "piano", "World" to "world music", "Dance" to "dance", "Soundtrack" to "soundtrack",
    )

    /** Paesi nel menu: etichetta → codice ISO (vuoto = tutto il mondo). */
    val COUNTRIES = listOf(
        "Mondo" to "", "Italia" to "IT", "Francia" to "FR", "Germania" to "DE", "Spagna" to "ES",
        "Regno Unito" to "GB", "Stati Uniti" to "US", "Brasile" to "BR", "Giappone" to "JP",
        "Grecia" to "GR", "Paesi Bassi" to "NL", "Svizzera" to "CH", "Austria" to "AT",
        "Belgio" to "BE", "Portogallo" to "PT", "Irlanda" to "IE", "Canada" to "CA",
        "Australia" to "AU", "Messico" to "MX", "Argentina" to "AR",
    )

    /** Ordinamenti: etichetta → campo del catalogo. */
    val ORDERS = listOf("Più votate" to "votes", "Più ascoltate" to "clickcount", "Qualità audio" to "bitrate")

    /**
     * Ricerca nel catalogo. [name] cerca nel nome, [tag] per genere, [country] filtra il paese,
     * [order] ordina (sempre dal più alto). Senza nome e genere: le più votate.
     */
    fun search(name: String = "", tag: String = "", country: String = "", order: String = "votes"): List<Station> {
        val params = buildString {
            append("limit=80&hidebroken=true&reverse=true&order=").append(order)
            if (name.isNotBlank()) append("&name=").append(URLEncoder.encode(name.trim(), "UTF-8"))
            if (tag.isNotBlank()) append("&tag=").append(URLEncoder.encode(tag, "UTF-8"))
            if (country.isNotBlank()) append("&countrycode=").append(country)
        }
        var last: Exception? = null
        for (host in SERVERS) {
            try {
                val found = parse(get("https://$host/json/stations/search?$params"))
                // un nome senza risultati: riprova come genere (es. "jazz", "rock")
                if (found.isEmpty() && name.isNotBlank() && tag.isBlank()) {
                    return parse(get("https://$host/json/stations/search?" +
                        params.replace(Regex("&name=[^&]*"), "") + "&tag=" + URLEncoder.encode(name.trim().lowercase(), "UTF-8")))
                }
                return found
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
