package app.suri.assistant

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Internet answers with NO API key and NO other app:
 * Plain web search (DuckDuckGo results page) and open-meteo weather.
 * Nothing here runs unless the user asked for it.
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

    // ---- web search (only when the user asks, or says yes to SURI's offer) -----
    data class Hit(val title: String, val snippet: String, val url: String)

    fun search(query: String, fetch: (String) -> String = { u -> get(u) }): String {
        val q = query.trim()
        val html = try {
            fetch("https://html.duckduckgo.com/html/?q=${enc(q)}&kl=in-en")
        } catch (e: IOException) {
            return OFFLINE
        }
        val hits = parseResults(html)
        if (hits.isEmpty()) {
            return "I couldn't get search results (the search site may be blocking apps). " +
                "Say \"google $q\" and I'll open them in your browser."
        }
        val sb = StringBuilder("Here's what I found for “$q”:")
        hits.take(3).forEachIndexed { i, h ->
            sb.append("\n\n${i + 1}. ${h.title}")
            if (h.snippet.isNotBlank()) sb.append("\n${shorten(h.snippet, 220)}")
            sb.append("\n${h.url}")
        }
        return sb.toString()
    }

    private fun clean(s: String): String =
        s.replace(Regex("<[^>]+>"), "")
            .replace("&amp;", "&").replace("&quot;", "\"").replace("&#x27;", "'")
            .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&nbsp;", " ").replace(Regex("\\s+"), " ").trim()

    private fun realUrl(href: String): String {
        var h = href.replace("&amp;", "&")
        if (h.startsWith("//")) h = "https:$h"
        val m = Regex("[?&]uddg=([^&]+)").find(h)
        return if (m != null) java.net.URLDecoder.decode(m.groupValues[1], "UTF-8") else h
    }

    fun parseResults(html: String): List<Hit> {
        val link = Regex("class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>",
            RegexOption.DOT_MATCHES_ALL)
        val matches = link.findAll(html).toList()
        val out = ArrayList<Hit>()
        for ((i, m) in matches.withIndex()) {
            val end = if (i + 1 < matches.size) matches[i + 1].range.first else html.length
            val chunk = html.substring(m.range.last, end)
            val snip = Regex("class=\"result__snippet\"[^>]*>(.*?)</a>",
                RegexOption.DOT_MATCHES_ALL).find(chunk)?.groupValues?.get(1) ?: ""
            val title = clean(m.groupValues[2])
            val url = realUrl(m.groupValues[1])
            if (title.isNotEmpty() && url.startsWith("http") && !url.contains("duckduckgo.com/y.js"))
                out.add(Hit(title, clean(snip), url))
        }
        return out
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
