package app.suri.assistant

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Internet answers with NO API key and NO other app:
 * DuckDuckGo instant answers → Wikipedia summaries; open-meteo weather.
 * Parsing is separated from fetching so it can be unit-tested.
 */
object Web {
    const val OFFLINE = "I can't reach the internet right now — check your connection and try again."

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "SURI-Assistant/1.0 (Android)")
        c.setRequestProperty("Accept", "application/json")
        try {
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    // ---- answers ------------------------------------------------------------
    fun answer(question: String, fetch: (String) -> String = { u -> get(u) }): String {
        val topic = Brain.topic(question)
        var failures = 0
        try {
            parseDdg(fetch("https://api.duckduckgo.com/?q=${enc(topic)}" +
                "&format=json&no_html=1&skip_disambig=1&t=suri"))?.let { return it }
        } catch (e: IOException) { failures++ }
        try {
            parseWiki(fetch("https://en.wikipedia.org/w/api.php?action=query" +
                "&generator=search&gsrsearch=${enc(topic)}&gsrlimit=3" +
                "&prop=extracts&exintro=1&explaintext=1&exsentences=3" +
                "&exlimit=max&format=json&utf8=1"))?.let { return it }
        } catch (e: IOException) { failures++ }
        if (failures >= 2) return OFFLINE
        return "I couldn't find a clear answer for \"$topic\". " +
            "Say \"google $topic\" and I'll open it in your browser."
    }

    fun parseDdg(json: String): String? {
        val o = JSONObject(json)
        val ans = o.opt("Answer")
        if (ans is String && ans.isNotBlank()) return ans.trim()
        val abs = o.optString("AbstractText").trim()
        if (abs.isNotEmpty()) {
            val src = o.optString("AbstractSource").trim()
            val url = o.optString("AbstractURL").trim()
            return shorten(abs) + if (src.isNotEmpty())
                "\n\nSource: $src" + (if (url.isNotEmpty()) " — $url" else "") else ""
        }
        val def = o.optString("Definition").trim()
        if (def.isNotEmpty()) return shorten(def)
        return null
    }

    fun parseWiki(json: String): String? {
        val pages = JSONObject(json).optJSONObject("query")
            ?.optJSONObject("pages") ?: return null
        var bestIdx = Int.MAX_VALUE
        var title = ""
        var extract = ""
        val keys = pages.keys()
        while (keys.hasNext()) {
            val p = pages.optJSONObject(keys.next()) ?: continue
            val ex = p.optString("extract").trim()
            if (ex.isEmpty()) continue
            val idx = p.optInt("index", Int.MAX_VALUE - 1)
            if (idx < bestIdx) { bestIdx = idx; title = p.optString("title"); extract = ex }
        }
        if (extract.isEmpty()) return null
        return shorten(extract) + "\n\nSource: Wikipedia — https://en.wikipedia.org/wiki/" +
            title.replace(' ', '_')
    }

    fun shorten(s: String, max: Int = 420): String {
        val t = s.replace(Regex("\\s+"), " ").trim()
        if (t.length <= max) return t
        val cut = t.lastIndexOf(". ", max)
        return if (cut > 120) t.substring(0, cut + 1) else t.substring(0, max).trimEnd() + "…"
    }

    // ---- weather ------------------------------------------------------------
    fun weather(place: String, fetch: (String) -> String = { u -> get(u) }): String {
        try {
            val g = parseGeocode(fetch("https://geocoding-api.open-meteo.com/v1/search" +
                "?name=${enc(place)}&count=1&language=en&format=json"))
                ?: return "I couldn't find a place called \"$place\"."
            val w = fetch("https://api.open-meteo.com/v1/forecast?latitude=${g.lat}" +
                "&longitude=${g.lon}&current=temperature_2m,apparent_temperature," +
                "relative_humidity_2m,weather_code,wind_speed_10m&timezone=auto")
            return parseWeather(w, g.label) ?: "I couldn't read the weather for ${g.label}."
        } catch (e: IOException) {
            return OFFLINE
        }
    }

    data class Place(val label: String, val lat: Double, val lon: Double)

    fun parseGeocode(json: String): Place? {
        val r = JSONObject(json).optJSONArray("results") ?: return null
        if (r.length() == 0) return null
        val o = r.getJSONObject(0)
        val label = listOf(o.optString("name"), o.optString("admin1"), o.optString("country"))
            .filter { it.isNotBlank() }.distinct().joinToString(", ")
        return Place(label, o.getDouble("latitude"), o.getDouble("longitude"))
    }

    fun parseWeather(json: String, label: String): String? {
        val o = JSONObject(json)
        val c = o.optJSONObject("current") ?: return null
        if (!c.has("temperature_2m")) return null
        val units = o.optJSONObject("current_units")
        val tu = units?.optString("temperature_2m") ?: "°C"
        val wu = units?.optString("wind_speed_10m") ?: "km/h"
        val t = Math.round(c.getDouble("temperature_2m"))
        val feels = Math.round(c.optDouble("apparent_temperature", c.getDouble("temperature_2m")))
        val hum = c.optInt("relative_humidity_2m", -1)
        val wind = Math.round(c.optDouble("wind_speed_10m", 0.0))
        return "$label: $t$tu (feels like $feels$tu), ${describe(c.optInt("weather_code", -1))}" +
            (if (hum >= 0) ", humidity $hum%" else "") + ", wind $wind $wu."
    }

    fun describe(code: Int): String = when (code) {
        0 -> "clear sky"
        1 -> "mainly clear"
        2 -> "partly cloudy"
        3 -> "overcast"
        45, 48 -> "foggy"
        in 51..57 -> "drizzle"
        in 61..67 -> "rain"
        in 71..77 -> "snow"
        in 80..82 -> "rain showers"
        85, 86 -> "snow showers"
        95 -> "thunderstorm"
        96, 99 -> "thunderstorm with hail"
        else -> "unknown conditions"
    }
}
