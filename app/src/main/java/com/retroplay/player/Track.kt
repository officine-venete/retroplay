package com.retroplay.player

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

data class Track(
    val uri: Uri,
    val name: String,
    val size: Long = -1,
    var durationMs: Long = -1,
    /** Bitrate dichiarato (solo per le web radio), -1 se sconosciuto. */
    val kbps: Int = -1,
) {
    /** true per le web radio e gli altri flussi in diretta da internet. */
    val isStream: Boolean get() = uri.scheme == "http" || uri.scheme == "https"
}

/** Salva la playlist nelle preferenze, così resta tra un avvio e l'altro. */
object PlaylistStore {
    private const val PREFS = "playlist"
    private const val KEY = "tracks"

    fun save(ctx: Context, list: List<Track>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().apply {
                put("u", it.uri.toString())
                put("n", it.name)
                put("s", it.size)
                put("d", it.durationMs)
                put("k", it.kbps)
            })
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    fun load(ctx: Context): MutableList<Track> {
        val out = mutableListOf<Track>()
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return out
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Track(Uri.parse(o.getString("u")), o.getString("n"), o.optLong("s", -1), o.optLong("d", -1), o.optInt("k", -1)))
            }
        } catch (_: Exception) {
        }
        return out
    }
}

fun formatTime(ms: Long): String {
    if (ms < 0) return "0:00"
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

/** Radio preferite (stella), salvate nelle preferenze. */
object FavoriteStore {
    private const val PREFS = "radio"
    private const val KEY = "favorites"

    fun load(ctx: Context): MutableList<Station> {
        val out = mutableListOf<Station>()
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return out
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Station(o.getString("n"), o.getString("u"), o.optString("c"), o.optString("k"), o.optInt("b", 0), o.optString("t")))
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun save(ctx: Context, list: List<Station>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().apply {
                put("n", it.name); put("u", it.url); put("c", it.country)
                put("k", it.codec); put("b", it.kbps); put("t", it.tags)
            })
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }
}
